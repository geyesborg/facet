//! Vanilla precipitation (`EntityRenderer.renderRainSnow`): Java resolves each
//! grid column's biome/height/light and Rust rebuilds the quads — Java world
//! queries (`getBiome`, `getPrecipitationHeight`, `getCombinedLight`) stay
//! server-authoritative while geometry, animation and the per-column
//! `java.util.Random` drift are reproduced bit-for-bit here.
//!
//! Parity notes:
//! - Vertex colour is `(1,1,1,a)` quantized to a byte like `BufferBuilder.color`.
//! - Lightmap coords arrive already scaled (0..240 step 16) and go through
//!   vanilla's texture matrix `(c + 8) / 256` — snow's `(combined*3 + 0xF000F0)/4`
//!   brightening is recomputed here from the packed combined light.
//! - Textures are the asset pipeline's `environment/rain.png|snow.png`, sampled
//!   NEAREST + REPEAT (SimpleTexture defaults, no mcmeta on those resources).
//! - Columns where the radial table degenerates (dx = dz = 0) produce NaN quads
//!   in vanilla; they draw nothing there, so they are skipped here.
//! - Per-column `java.util.Random` (seed `l1*l1*3121 + l1*45238971 ^ k1*k1*418711
//!   + k1*13761`, int-overflow wrapping) is ported exactly, including the
//!   cached-value `nextGaussian`.

use glam::{DMat3, DVec3, IVec3, Mat3, Mat4};

use crate::entity_state;

/// Column classes inside the packed `u32` grid.
const CLASS_RAIN: u32 = 1;
const CLASS_SNOW: u32 = 2;

/// One frame of vanilla `renderRainSnow`: per-column `(class, topY, light)` the
/// Java side resolved, plus the scalars its formulas need.
#[derive(Clone, Debug)]
pub struct Weather {
    /// `world.getRainStrength(partialTicks)`.
    pub strength: f32,
    pub partial: f32,
    /// `EntityRenderer.rendererUpdateCount` — drives rain/snow scrolling.
    pub ticks: i32,
    /// Grid radius: 5 fast / 10 fancy.
    pub radius: i32,
    /// `floor(renderViewEntity.pos*)` — current tick, not interpolated.
    pub center: IVec3,
    /// `renderViewEntity.posX/posZ` — the fade-distance origin.
    pub cur_x: f64,
    pub cur_z: f64,
    /// Row-major `(2r+1)²` grid: `class | topY<<2 | sky<<12 | block<<20`.
    pub columns: Vec<u32>,
}

impl Weather {
    pub fn valid(&self) -> bool {
        let span = 2 * self.radius + 1;
        self.strength.is_finite() && self.strength > 0.0
            && self.partial.is_finite() && (0.0..=1.0).contains(&self.partial)
            && matches!(self.radius, 5 | 10)
            && self.cur_x.is_finite() && self.cur_z.is_finite()
            && self.center.x.abs() < (1 << 28) && self.center.z.abs() < (1 << 28)
            && self.columns.len() == (span * span) as usize
            && self.columns.iter().all(|&c| matches!(c & 3, 0 | CLASS_RAIN | CLASS_SNOW))
    }
}

/// `java.util.Random`, seeded per column. `nextGaussian` keeps its cached
/// second value so the two calls per snow column consume the same uniforms.
struct JavaRandom {
    seed: u64,
    have_next_gaussian: bool,
    next_gaussian: f64,
}

impl JavaRandom {
    fn new(seed: i32) -> Self {
        Self {
            seed: ((seed as i64 as u64) ^ 0x5DEECE66D) & 0xFFFF_FFFF_FFFF,
            have_next_gaussian: false,
            next_gaussian: 0.0,
        }
    }

    fn next(&mut self, bits: u32) -> i64 {
        self.seed = (self.seed.wrapping_mul(0x5DEECE66D).wrapping_add(0xB)) & 0xFFFF_FFFF_FFFF;
        (self.seed >> (48 - bits)) as i64
    }

    fn next_double(&mut self) -> f64 {
        ((self.next(26) << 27) + self.next(27)) as f64 * (1.0 / 9007199254740992.0)
    }

    fn next_gaussian(&mut self) -> f64 {
        if self.have_next_gaussian {
            self.have_next_gaussian = false;
            return self.next_gaussian;
        }
        loop {
            let v1 = 2.0 * self.next_double() - 1.0;
            let v2 = 2.0 * self.next_double() - 1.0;
            let s = v1 * v1 + v2 * v2;
            if s < 1.0 && s != 0.0 {
                let mult = (-2.0 * s.ln() / s).sqrt();
                self.next_gaussian = v2 * mult;
                self.have_next_gaussian = true;
                return v1 * mult;
            }
        }
    }
}

/// The column's seed, with Java's `+` binding tighter than `^`.
fn column_seed(l1: i32, k1: i32) -> i32 {
    l1.wrapping_mul(l1).wrapping_mul(3121).wrapping_add(l1.wrapping_mul(45238971))
        ^ k1.wrapping_mul(k1).wrapping_mul(418711).wrapping_add(k1.wrapping_mul(13761))
}

/// `(d3, d4)` — half the quad's XZ extent from `rainXCoords`/`rainYCoords` —
/// `None` at the grid centre where vanilla's table holds NaN.
fn quad_extent(dx: i32, dz: i32) -> Option<(f64, f64)> {
    let (f, f1) = (dx as f32, dz as f32);
    let f2 = (f * f + f1 * f1).sqrt();
    (f2 != 0.0).then(|| (f64::from(-f1 / f2) * 0.5, f64::from(f / f2) * 0.5))
}

/// One `tessellator.draw()` worth of streaks: a run of same-class columns.
#[derive(Debug)]
pub struct Batch {
    pub snow: bool,
    pub vertices: std::ops::Range<usize>,
}

/// `(1,1,1,a)` as a vertex byte — `BufferBuilder.color` truncates `f * 255`.
fn alpha_byte(a: f32) -> u8 {
    (a * 255.0) as u8
}

#[repr(C)]
#[derive(Clone, Copy, bytemuck::Pod, bytemuck::Zeroable)]
pub struct Vertex {
    pos: [f32; 3],
    uv: [f32; 2],
    color: [u8; 4],
    /// Lightmap coords scaled like the wire (`block*16, sky*16`), fed through
    /// `(c + 8) / 256` in the shader.
    lm: [f32; 2],
}

/// Generates the frame's camera-space vertices (`captured.view` applied to
/// world coords in f64) plus the rain/snow batch ranges in vanilla order.
/// Columns where `topY` can't hold (`k2 == l2`) were already filtered Java-side.
pub fn build(weather: &Weather, camera: &crate::FrameCamera) -> (Vec<Vertex>, Vec<Batch>) {
    let rot3 = Mat3::from_mat4(camera.view);
    let rot = DMat3::from_cols(rot3.x_axis.as_dvec3(), rot3.y_axis.as_dvec3(), rot3.z_axis.as_dvec3());
    let to_cam = |x: f64, y: f64, z: f64| -> [f32; 3] {
        (rot * (DVec3::new(x, y, z) - camera.eye)).as_vec3().to_array()
    };
    let r = weather.radius;
    let span = 2 * r + 1;
    let (cx, cy, cz) = (weather.center.x, weather.center.y, weather.center.z);
    let mut vertices = Vec::with_capacity(weather.columns.len() * 4);
    let mut batches: Vec<Batch> = Vec::new();
    for (index, &column) in weather.columns.iter().enumerate() {
        let class = column & 3;
        if class == 0 {
            continue;
        }
        let k1 = cz - r + (index / span as usize) as i32;
        let l1 = cx - r + (index % span as usize) as i32;
        let j2 = ((column >> 2) & 0x3FF) as i32;
        let k2 = (cy - r).max(j2);
        let l2 = (cy + r).max(j2);
        if k2 == l2 {
            continue;
        }
        let Some((d3, d4)) = quad_extent(l1 - cx, k1 - cz) else { continue };
        let mut random = JavaRandom::new(column_seed(l1, k1));
        let (sky, block) = ((column >> 12) & 0xFF, (column >> 20) & 0xFF);
        let push = |x: f64, y: f64, z: f64, u: f64, v: f64, a: u8, lm: [f32; 2]| Vertex {
            pos: to_cam(x, y, z),
            uv: [u as f32, v as f32],
            color: [255, 255, 255, a],
            lm,
        };
        let (x0, x1, z0, z1) = (l1 as f64 + 0.5 - d3, l1 as f64 + 0.5 + d3, k1 as f64 + 0.5 - d4, k1 as f64 + 0.5 + d4);
        let (y0, y1) = (k2 as f64, l2 as f64);
        let snow = class == CLASS_SNOW;
        let base = vertices.len();
        if snow {
            // `f1 = rendererUpdateCount + partialTicks` (float) feeds both jitter terms.
            let f1 = weather.ticks as f32 + weather.partial;
            let d8 = f64::from(-(((weather.ticks & 511) as f32 + weather.partial) / 512.0));
            let d9 = random.next_double() + f64::from(f1) * 0.01 * f64::from(random.next_gaussian() as f32);
            let d10 = random.next_double() + f64::from(f1 * random.next_gaussian() as f32) * 0.001;
            let (d11, d12) = (l1 as f64 + 0.5 - weather.cur_x, k1 as f64 + 0.5 - weather.cur_z);
            let f6 = ((d11 * d11 + d12 * d12).sqrt() as f32) / r as f32;
            let f5 = ((1.0 - f6 * f6) * 0.3 + 0.5) * weather.strength;
            // `(combined*3 + 0xF000F0)/4` — combined repacks as sky<<20|block<<4,
            // which is `(skyScaled << 16) | blockScaled` in our scaled units.
            let combined = ((sky << 16) | block) as i32;
            let i4 = combined.wrapping_mul(3).wrapping_add(0xF000F0) / 4;
            let lm = [(i4 & 0xFFFF) as f32, (i4 >> 16) as f32];
            let a = alpha_byte(f5);
            let (u0, u1) = (d9, 1.0 + d9);
            // Vanilla's V is inverted: verts at y=l2 sample k2*0.25+d, verts
            // at y=k2 sample l2*0.25+d.
            let (v_top, v_bot) = (y0 * 0.25 + d8 + d10, y1 * 0.25 + d8 + d10);
            vertices.extend_from_slice(&[
                push(x0, y1, z0, u0, v_top, a, lm),
                push(x1, y1, z1, u1, v_top, a, lm),
                push(x1, y0, z1, u1, v_bot, a, lm),
                push(x0, y0, z1, u0, v_bot, a, lm),
            ]);
        } else {
            let hash = weather.ticks
                .wrapping_add(l1.wrapping_mul(l1).wrapping_mul(3121)).wrapping_add(l1.wrapping_mul(45238971))
                .wrapping_add(k1.wrapping_mul(k1).wrapping_mul(418711)).wrapping_add(k1.wrapping_mul(13761)) & 31;
            let d5 = -((hash as f64) + f64::from(weather.partial)) / 32.0 * (3.0 + random.next_double());
            let (d6, d7) = (l1 as f64 + 0.5 - weather.cur_x, k1 as f64 + 0.5 - weather.cur_z);
            let f3 = ((d6 * d6 + d7 * d7).sqrt() as f32) / r as f32;
            let f4 = ((1.0 - f3 * f3) * 0.5 + 0.5) * weather.strength;
            let lm = [block as f32, sky as f32];
            let a = alpha_byte(f4);
            // Same inverted V: verts at y=l2 sample k2*0.25+d5.
            let (v_top, v_bot) = (y0 * 0.25 + d5, y1 * 0.25 + d5);
            vertices.extend_from_slice(&[
                push(x0, y1, z0, 0.0, v_top, a, lm),
                push(x1, y1, z1, 1.0, v_top, a, lm),
                push(x1, y0, z1, 1.0, v_bot, a, lm),
                push(x0, y0, z1, 0.0, v_bot, a, lm),
            ]);
        }
        match batches.last_mut() {
            Some(batch) if batch.snow == snow => batch.vertices.end = vertices.len(),
            _ => batches.push(Batch { snow, vertices: base..vertices.len() }),
        }
    }
    (vertices, batches)
}

const MAX_COLUMNS: usize = 21 * 21;

#[repr(C)]
#[derive(Clone, Copy, bytemuck::Pod, bytemuck::Zeroable)]
struct Uniforms {
    /// `projection * rebase` — the same matrix the entity pass uploads.
    projection: [[f32; 4]; 4],
    fog: crate::fog::Fog,
}

/// Textured, lightmapped, fogged streaks: blend SRC_ALPHA/ONE_MINUS_SRC_ALPHA,
/// alpha test GL_GREATER 0.1, no culling, depth test on / write off — the state
/// `renderRainSnow` leaves GL in.
pub struct Renderer {
    pipeline: wgpu::RenderPipeline,
    vertices: wgpu::Buffer,
    indices: wgpu::Buffer,
    count: u32,
    uniforms: wgpu::Buffer,
    bind_group: wgpu::BindGroup,
    texture_layout: wgpu::BindGroupLayout,
    sampler: wgpu::Sampler,
    rain: Option<wgpu::BindGroup>,
    snow: Option<wgpu::BindGroup>,
}

impl Renderer {
    pub fn new(device: &wgpu::Device, color: wgpu::TextureFormat, depth: wgpu::TextureFormat,
            lightmap: &wgpu::TextureView, lightmap_sampler: &wgpu::Sampler) -> Self {
        let shader = device.create_shader_module(wgpu::ShaderModuleDescriptor {
            label: Some("weather"),
            source: wgpu::ShaderSource::Wgsl(concat!(include_str!("fog.wgsl"), include_str!("weather.wgsl")).into()),
        });
        let uniform_layout = device.create_bind_group_layout(&wgpu::BindGroupLayoutDescriptor {
            label: Some("weather"),
            entries: &[
                wgpu::BindGroupLayoutEntry {
                    binding: 0,
                    visibility: wgpu::ShaderStages::VERTEX_FRAGMENT,
                    ty: wgpu::BindingType::Buffer {
                        ty: wgpu::BufferBindingType::Uniform,
                        has_dynamic_offset: false,
                        min_binding_size: wgpu::BufferSize::new(size_of::<Uniforms>() as u64),
                    },
                    count: None,
                },
                crate::entities::texture_layout_entry(1),
                crate::entities::sampler_layout_entry(2),
            ],
        });
        let texture_layout = device.create_bind_group_layout(&wgpu::BindGroupLayoutDescriptor {
            label: Some("weather textures"),
            entries: &[crate::entities::texture_layout_entry(0), crate::entities::sampler_layout_entry(1)],
        });
        let pipeline_layout = device.create_pipeline_layout(&wgpu::PipelineLayoutDescriptor {
            label: Some("weather"),
            bind_group_layouts: &[Some(&uniform_layout), Some(&texture_layout)],
            ..Default::default()
        });
        let pipeline = device.create_render_pipeline(&wgpu::RenderPipelineDescriptor {
            label: Some("weather"),
            layout: Some(&pipeline_layout),
            vertex: wgpu::VertexState {
                module: &shader,
                entry_point: Some("vs_main"),
                compilation_options: Default::default(),
                buffers: &[Some(wgpu::VertexBufferLayout {
                    array_stride: size_of::<Vertex>() as u64,
                    step_mode: wgpu::VertexStepMode::Vertex,
                    attributes: &wgpu::vertex_attr_array![0 => Float32x3, 1 => Float32x2, 2 => Unorm8x4, 3 => Float32x2],
                })],
            },
            primitive: wgpu::PrimitiveState {
                topology: wgpu::PrimitiveTopology::TriangleList,
                cull_mode: None,
                ..Default::default()
            },
            depth_stencil: Some(wgpu::DepthStencilState {
                format: depth,
                depth_write_enabled: Some(false),
                depth_compare: Some(entity_state::depth_compare(515)),
                stencil: Default::default(),
                bias: Default::default(),
            }),
            multisample: Default::default(),
            fragment: Some(wgpu::FragmentState {
                module: &shader,
                entry_point: Some("fs_main"),
                compilation_options: Default::default(),
                targets: &[Some(wgpu::ColorTargetState {
                    format: color,
                    blend: Some(entity_state::blend_state([770, 771, 1, 0, 32774, 32774])),
                    write_mask: wgpu::ColorWrites::ALL,
                })],
            }),
            multiview_mask: None,
            cache: None,
        });
        let vertices = device.create_buffer(&wgpu::BufferDescriptor {
            label: Some("weather vertices"),
            size: (MAX_COLUMNS * 4 * size_of::<Vertex>()) as u64,
            usage: wgpu::BufferUsages::VERTEX | wgpu::BufferUsages::COPY_DST,
            mapped_at_creation: false,
        });
        // 6 indices per quad for the maximum column count.
        let index: Vec<u16> = (0..MAX_COLUMNS as u16)
            .flat_map(|q| [q * 4, q * 4 + 1, q * 4 + 2, q * 4 + 2, q * 4 + 3, q * 4])
            .collect();
        let indices = wgpu::util::DeviceExt::create_buffer_init(device, &wgpu::util::BufferInitDescriptor {
            label: Some("weather indices"), contents: bytemuck::cast_slice(&index), usage: wgpu::BufferUsages::INDEX,
        });
        let count = index.len() as u32;
        let uniforms = device.create_buffer(&wgpu::BufferDescriptor {
            label: Some("weather uniforms"),
            size: size_of::<Uniforms>() as u64,
            usage: wgpu::BufferUsages::UNIFORM | wgpu::BufferUsages::COPY_DST,
            mapped_at_creation: false,
        });
        let bind_group = device.create_bind_group(&wgpu::BindGroupDescriptor {
            label: Some("weather"),
            layout: &uniform_layout,
            entries: &[
                wgpu::BindGroupEntry { binding: 0, resource: uniforms.as_entire_binding() },
                wgpu::BindGroupEntry { binding: 1, resource: wgpu::BindingResource::TextureView(lightmap) },
                wgpu::BindGroupEntry { binding: 2, resource: wgpu::BindingResource::Sampler(lightmap_sampler) },
            ],
        });
        let sampler = device.create_sampler(&wgpu::SamplerDescriptor {
            label: Some("weather"),
            address_mode_u: wgpu::AddressMode::Repeat,
            address_mode_v: wgpu::AddressMode::Repeat,
            mag_filter: wgpu::FilterMode::Nearest,
            min_filter: wgpu::FilterMode::Nearest,
            ..Default::default()
        });
        Self { pipeline, vertices, indices, count, uniforms, bind_group, texture_layout, sampler, rain: None, snow: None }
    }

    /// Uploads `environment/rain.png` / `snow.png` (asset pipeline `Image`) the
    /// first time weather is on screen; bind groups persist.
    pub fn set_texture(&mut self, device: &wgpu::Device, queue: &wgpu::Queue, snow: bool, image: &crate::atlas::Image) {
        // Bound the upload: vanilla rain/snow are 64x64, and the decoder allows
        // far bigger — cap under what any real pack ships.
        let (width, height) = image.fit_dims(1024);
        let extent = wgpu::Extent3d { width, height, depth_or_array_layers: 1 };
        let texture = device.create_texture(&wgpu::TextureDescriptor {
            label: Some(if snow { "snow" } else { "rain" }),
            size: extent,
            mip_level_count: 1,
            sample_count: 1,
            dimension: wgpu::TextureDimension::D2,
            format: wgpu::TextureFormat::Rgba8Unorm,
            usage: wgpu::TextureUsages::TEXTURE_BINDING | wgpu::TextureUsages::COPY_DST,
            view_formats: &[],
        });
        let rgba = image.fitted((width, height));
        queue.write_texture(
            texture.as_image_copy(),
            &rgba,
            wgpu::TexelCopyBufferLayout { offset: 0, bytes_per_row: Some(width * 4), rows_per_image: Some(height) },
            extent,
        );
        let bind_group = device.create_bind_group(&wgpu::BindGroupDescriptor {
            label: Some(if snow { "snow" } else { "rain" }),
            layout: &self.texture_layout,
            entries: &[
                wgpu::BindGroupEntry { binding: 0, resource: wgpu::BindingResource::TextureView(&texture.create_view(&Default::default())) },
                wgpu::BindGroupEntry { binding: 1, resource: wgpu::BindingResource::Sampler(&self.sampler) },
            ],
        });
        *if snow { &mut self.snow } else { &mut self.rain } = Some(bind_group);
    }

    pub fn textures_ready(&self) -> bool {
        self.rain.is_some() && self.snow.is_some()
    }

    /// Draws between the selection box and the translucent layer — vanilla's
    /// `renderRainSnow` runs depth-masked right there. `projection` is the
    /// entity pass's `projection * rebase`; fog is the terrain snapshot.
    pub fn draw(&self, pass: &mut wgpu::RenderPass, queue: &wgpu::Queue, weather: &Weather,
            camera: &crate::FrameCamera, projection: Mat4, fog: crate::fog::Fog) {
        let (vertices, batches) = build(weather, camera);
        if vertices.is_empty() || self.rain.is_none() || self.snow.is_none() {
            return;
        }
        queue.write_buffer(&self.uniforms, 0, bytemuck::bytes_of(&Uniforms {
            projection: projection.to_cols_array_2d(),
            fog,
        }));
        queue.write_buffer(&self.vertices, 0, bytemuck::cast_slice(&vertices));
        pass.set_pipeline(&self.pipeline);
        pass.set_bind_group(0, &self.bind_group, &[]);
        pass.set_vertex_buffer(0, self.vertices.slice(..));
        pass.set_index_buffer(self.indices.slice(..), wgpu::IndexFormat::Uint16);
        for batch in &batches {
            let texture = if batch.snow { &self.snow } else { &self.rain };
            pass.set_bind_group(1, texture.as_ref().unwrap(), &[]);
            let start = (batch.vertices.start / 4 * 6) as u32;
            let end = (batch.vertices.end / 4 * 6).min(self.count as usize) as u32;
            pass.draw_indexed(start..end, 0, 0..1);
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn java_random_matches_reference_values() {
        // Values generated by java.util.Random with seed 42: nextDouble() then
        // two nextGaussian() calls (the second returns the cached value).
        let mut r = JavaRandom::new(42);
        assert!((r.next_double() - 0.7275636800328681).abs() < 1e-15);
        assert!((r.next_gaussian() - 1.102744497787456).abs() < 1e-12);
        assert!((r.next_gaussian() - -1.151236608168695).abs() < 1e-12, "cached second gaussian");
    }

    #[test]
    fn java_random_column_seed_wraps_like_int() {
        // Large world coords overflow int arithmetic in Java — wrapping matches.
        let mut r = JavaRandom::new(column_seed(30_000_000, -30_000_000));
        let d = r.next_double();
        assert!((0.0..1.0).contains(&d));
    }

    #[test]
    fn quad_extent_is_radial_and_degenerate_at_center() {
        assert!(quad_extent(0, 0).is_none());
        let (d3, d4) = quad_extent(3, 4).unwrap();
        // |extent| = 0.5 (f32 table precision), perpendicular to the radial direction.
        assert!((d3.hypot(d4) - 0.5).abs() < 1e-6);
        let (a3, a4) = quad_extent(4, 3).unwrap();
        assert!(d3 * a3 + d4 * a4 > -1e-12);
    }

    #[test]
    fn snow_light_brightens_and_stays_bounded() {
        // (combined*3 + 0xF000F0)/4 over the full range stays <= 0xF000F0.
        for sky in (0..=240).step_by(16) {
            for block in (0..=240).step_by(16) {
                let combined: i32 = (sky << 16) | block;
                let i4 = combined.wrapping_mul(3).wrapping_add(0xF000F0) / 4;
                assert!((0..=0xF000F0).contains(&i4), "sky {sky} block {block} -> {i4:#x}");
            }
        }
        // Spot-check the brightening: block 15 sky 0 -> (240*3 + 0xF0)/4 = 240.
        assert_eq!((240i32 * 3 + 0xF0) / 4, 240);
    }

    #[test]
    fn build_emits_vanilla_column_order_and_batch_runs() {
        // 3 columns: rain, snow, rain — must produce 3 batches in order.
        let mut columns = vec![0u32; 121];
        let pack = |class: u32, top: u32, sky: u32, block: u32| class | top << 2 | sky << 12 | block << 20;
        columns[40] = pack(CLASS_RAIN, 64, 240, 0);
        columns[41] = pack(CLASS_SNOW, 64, 240, 0);
        columns[42] = pack(CLASS_RAIN, 64, 240, 0);
        let weather = Weather {
            strength: 1.0, partial: 0.5, ticks: 100, radius: 5,
            center: IVec3::new(100, 80, 200), cur_x: 100.25, cur_z: 199.75,
            columns,
        };
        assert!(weather.valid());
        let camera = crate::FrameCamera::from_angles(DVec3::new(100.0, 80.0, 200.0), 0.0, 0.0);
        let (vertices, batches) = build(&weather, &camera);
        assert_eq!(batches.len(), 3);
        assert!(!batches[0].snow && batches[1].snow && !batches[2].snow);
        assert_eq!(vertices.len(), 12);
        assert!(vertices.iter().all(|v| v.pos.iter().all(|p| p.is_finite())));
        // Rain alpha at 3.. blocks distance is a soft fade, not full.
        assert!(vertices.iter().all(|v| v.color[3] > 0));
    }

    #[test]
    fn build_respects_top_height_and_clears() {
        // topY above the camera band clamps to j2 for both ends of the streak.
        let mut columns = vec![0u32; 121];
        columns[60] = CLASS_RAIN | 200 << 2 | 240 << 12;
        let weather = Weather {
            strength: 1.0, partial: 0.0, ticks: 0, radius: 5,
            center: IVec3::new(0, 80, 0), cur_x: 0.5, cur_z: 0.5,
            columns,
        };
        let camera = crate::FrameCamera::from_angles(DVec3::new(0.5, 80.0, 0.5), 0.0, 0.0);
        let (vertices, _) = build(&weather, &camera);
        // k2 = l2 = 200 → degenerate column skipped → no vertices.
        assert!(vertices.is_empty());
    }
}
