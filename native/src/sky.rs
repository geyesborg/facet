//! Sky, sun, moon, stars and clouds: ports of 1.12 `RenderGlobal.renderSky`,
//! `renderClouds` (fast) and `renderCloudsFancy`, driven by the per-frame sky state Java
//! writes into the shared camera block (no FFI calls). Geometry is built in the same
//! coordinates vanilla uses: relative to the view entity's feet, i.e. `eye - (0, eye_height, 0)`.
//! Static geometry (stars, cloud cells) is built once; per-draw uniforms and the small
//! dynamic sunrise/void geometry are only regenerated when the sky inputs change.

use std::sync::Arc;

use glam::{Mat4, Vec3};

use crate::Camera;
use crate::atlas::Image;
use crate::noise::JavaRandom;

/// Per-frame geometry: the sunrise fan (48 vertices) and the void box (30).
const DYNAMIC_VERTICES: usize = 128;
const SLOT: u64 = 256;
// Upper sky, sunrise, sun, moon, stars, lower sky, void box.
const MAX_SKY_DRAWS: usize = 7;
// Bottom/top/sides in each of the depth and color cloud passes.
const MAX_CLOUD_DRAWS: usize = 6;
const SLOTS: usize = MAX_SKY_DRAWS + MAX_CLOUD_DRAWS;

const SHADER: &str = concat!(include_str!("fog.wgsl"), r#"
// One shader for every sky/cloud draw, emulating the GL state each vanilla draw uses:
// current colour x vertex colour [x texture], optional alpha test, optional fog.
struct Draw {
    view_proj: mat4x4<f32>,
    model: mat4x4<f32>,
    view: mat4x4<f32>,
    color: vec4<f32>,
    fog: FogState,
    // x = textured (> 0.5), yz = UV offset (moon phase, cloud scroll), w = alpha test ref (< 0: off)
    misc: vec4<f32>,
}
@group(0) @binding(0) var<uniform> d: Draw;
@group(0) @binding(1) var tex: texture_2d<f32>;
@group(0) @binding(2) var samp: sampler;

struct VOut {
    @builtin(position) @invariant clip: vec4<f32>,
    @location(0) uv: vec2<f32>,
    @location(1) color: vec4<f32>,
    @location(2) dist: f32,
}

@vertex
fn vs_main(@location(0) pos: vec3<f32>, @location(1) uv: vec2<f32>, @location(2) color: vec4<f32>) -> VOut {
    let eye = d.model * vec4<f32>(pos, 1.0);
    var out: VOut;
    out.clip = d.view_proj * eye;
    out.uv = uv + d.misc.yz;
    out.color = color;
    out.dist = fog_distance(d.fog, (d.view * eye).xyz);
    return out;
}

@fragment
fn fs_main(in: VOut) -> @location(0) vec4<f32> {
    var c = in.color * d.color;
    if d.misc.x > 0.5 {
        c = c * textureSample(tex, samp, in.uv);
    }
    if d.misc.w >= 0.0 && c.a <= d.misc.w {
        discard;
    }
    return apply_fog(d.fog, c, in.dist);
}
"#);

#[repr(C)]
#[derive(Clone, Copy, bytemuck::Pod, bytemuck::Zeroable)]
struct Vertex {
    pos: [f32; 3],
    uv: [f32; 2],
    color: [f32; 4],
}

#[repr(C)]
#[derive(Clone, Copy, bytemuck::Pod, bytemuck::Zeroable)]
struct DrawUniform {
    view_proj: [[f32; 4]; 4],
    model: [[f32; 4]; 4],
    view: [[f32; 4]; 4],
    color: [f32; 4],
    fog: crate::fog::Fog,
    misc: [f32; 4],
}
const _: () = assert!(size_of::<DrawUniform>() <= SLOT as usize);

#[derive(Clone, Copy)]
enum Pipe {
    Opaque,
    Alpha,
    Additive,
    CloudDepth,
    CloudColor,
}

#[derive(Clone, Copy)]
enum Tex {
    White,
    Sun,
    Moon,
    Clouds,
}

struct DrawCall {
    pipe: Pipe,
    tex: Tex,
    slot: u32,
    /// From the per-frame buffer (sunrise fan, void box) or the static one.
    dynamic: bool,
    vertices: std::ops::Range<u32>,
}

/// Where each piece of static geometry lives in the static vertex buffer. Everything that
/// moves (sun angle, cloud scroll and height, moon phase) moves through the draw's model
/// matrix and UV offset, so nothing is rebuilt per frame.
struct StaticRanges {
    sky_upper: std::ops::Range<u32>,
    sky_lower: std::ops::Range<u32>,
    sun: std::ops::Range<u32>,
    moon: std::ops::Range<u32>,
    stars: std::ops::Range<u32>,
    cloud_bottoms: std::ops::Range<u32>,
    cloud_tops: std::ops::Range<u32>,
    cloud_sides: std::ops::Range<u32>,
    fast_clouds: std::ops::Range<u32>,
}

/// What `prepare` produced for this frame.
#[derive(Default)]
pub struct Frame {
    sky: Vec<DrawCall>,
    clouds: Vec<DrawCall>,
}

/// Everything `prepare` reads: an identical key means the produced draws are identical.
#[derive(Clone, Copy, Debug, PartialEq)]
struct PrepareKey {
    view_proj: Mat4,
    eye: glam::DVec3,
    offset: Vec3,
    fog: [f32; 3],
    view_distance: f32,
    sky: [f32; 19],
    view: Mat4,
    world_fog: Option<crate::fog::Fog>,
    sky_fog: Option<crate::fog::Fog>,
}
impl PrepareKey {
    fn new(camera: &Camera, view_proj: Mat4) -> Self {
        Self {
            view_proj, eye: camera.pos, offset: camera.offset, fog: camera.fog,
            view_distance: camera.view_distance, sky: camera.sky.0,
            view: camera.view, world_fog: camera.world_fog, sky_fog: camera.sky_fog,
        }
    }
}

pub struct SkyRenderer {
    pipelines: [wgpu::RenderPipeline; 5],
    layout: wgpu::BindGroupLayout,
    uniforms: wgpu::Buffer,
    static_vertices: wgpu::Buffer,
    dynamic_vertices: wgpu::Buffer,
    ranges: StaticRanges,
    sampler: wgpu::Sampler,
    bind_groups: [wgpu::BindGroup; 4],
    prepared: Option<(PrepareKey, Frame)>,
    /// Retained staging for a missed `prepare`, reused instead of reallocating.
    dynamic_scratch: Vec<Vertex>,
    uniform_scratch: Vec<u8>,
}

impl SkyRenderer {
    pub fn new(device: &wgpu::Device, queue: &wgpu::Queue, color: wgpu::TextureFormat, depth: wgpu::TextureFormat) -> Self {
        let shader = device.create_shader_module(wgpu::ShaderModuleDescriptor {
            label: Some("sky"),
            source: wgpu::ShaderSource::Wgsl(SHADER.into()),
        });
        let layout = device.create_bind_group_layout(&wgpu::BindGroupLayoutDescriptor {
            label: Some("sky"),
            entries: &[
                wgpu::BindGroupLayoutEntry {
                    binding: 0,
                    visibility: wgpu::ShaderStages::VERTEX_FRAGMENT,
                    ty: wgpu::BindingType::Buffer {
                        ty: wgpu::BufferBindingType::Uniform,
                        has_dynamic_offset: true,
                        min_binding_size: wgpu::BufferSize::new(size_of::<DrawUniform>() as u64),
                    },
                    count: None,
                },
                wgpu::BindGroupLayoutEntry {
                    binding: 1,
                    visibility: wgpu::ShaderStages::FRAGMENT,
                    ty: wgpu::BindingType::Texture {
                        sample_type: wgpu::TextureSampleType::Float { filterable: true },
                        view_dimension: wgpu::TextureViewDimension::D2,
                        multisampled: false,
                    },
                    count: None,
                },
                wgpu::BindGroupLayoutEntry {
                    binding: 2,
                    visibility: wgpu::ShaderStages::FRAGMENT,
                    ty: wgpu::BindingType::Sampler(wgpu::SamplerBindingType::Filtering),
                    count: None,
                },
            ],
        });
        let pipeline_layout = device.create_pipeline_layout(&wgpu::PipelineLayoutDescriptor {
            label: Some("sky"),
            bind_group_layouts: &[Some(&layout)],
            immediate_size: 0,
        });
        let blend = |src: wgpu::BlendFactor, dst: wgpu::BlendFactor| wgpu::BlendState {
            // tryBlendFuncSeparate(src, dst, ONE, ZERO)
            color: wgpu::BlendComponent { src_factor: src, dst_factor: dst, operation: wgpu::BlendOperation::Add },
            alpha: wgpu::BlendComponent { src_factor: wgpu::BlendFactor::One, dst_factor: wgpu::BlendFactor::Zero, operation: wgpu::BlendOperation::Add },
        };
        let alpha = blend(wgpu::BlendFactor::SrcAlpha, wgpu::BlendFactor::OneMinusSrcAlpha);
        let additive = blend(wgpu::BlendFactor::SrcAlpha, wgpu::BlendFactor::One);
        let make = |label: &str, blend: Option<wgpu::BlendState>, writes: wgpu::ColorWrites, depth_write: bool, compare: wgpu::CompareFunction| {
            device.create_render_pipeline(&wgpu::RenderPipelineDescriptor {
                label: Some(label),
                layout: Some(&pipeline_layout),
                vertex: wgpu::VertexState {
                    module: &shader,
                    entry_point: Some("vs_main"),
                    compilation_options: Default::default(),
                    buffers: &[Some(wgpu::VertexBufferLayout {
                        array_stride: size_of::<Vertex>() as u64,
                        step_mode: wgpu::VertexStepMode::Vertex,
                        attributes: &wgpu::vertex_attr_array![0 => Float32x3, 1 => Float32x2, 2 => Float32x4],
                    })],
                },
                // GL_CULL_FACE is off for the sky (planes seen from either side) and the clouds.
                primitive: wgpu::PrimitiveState::default(),
                depth_stencil: Some(wgpu::DepthStencilState {
                    format: depth,
                    depth_write_enabled: Some(depth_write),
                    depth_compare: Some(compare),
                    stencil: Default::default(),
                    bias: Default::default(),
                }),
                multisample: Default::default(),
                fragment: Some(wgpu::FragmentState {
                    module: &shader,
                    entry_point: Some("fs_main"),
                    compilation_options: Default::default(),
                    targets: &[Some(wgpu::ColorTargetState { format: color, blend, write_mask: writes })],
                }),
                multiview_mask: None,
                cache: None,
            })
        };
        let all = wgpu::ColorWrites::ALL;
        // The sky draws with depthMask(false) over a cleared depth buffer: always passes.
        let pipelines = [
            make("sky opaque", None, all, false, wgpu::CompareFunction::Always),
            make("sky alpha", Some(alpha), all, false, wgpu::CompareFunction::Always),
            make("sky additive", Some(additive), all, false, wgpu::CompareFunction::Always),
            // Fancy clouds: a depth-only pass, then colour where the depth matches (GL_LEQUAL).
            make("clouds depth", None, wgpu::ColorWrites::empty(), true, wgpu::CompareFunction::GreaterEqual),
            make("clouds color", Some(alpha), all, true, wgpu::CompareFunction::GreaterEqual),
        ];
        let uniforms = device.create_buffer(&wgpu::BufferDescriptor {
            label: Some("sky draws"),
            size: SLOT * SLOTS as u64,
            usage: wgpu::BufferUsages::UNIFORM | wgpu::BufferUsages::COPY_DST,
            mapped_at_creation: false,
        });
        let dynamic_vertices = device.create_buffer(&wgpu::BufferDescriptor {
            label: Some("sky dynamic vertices"),
            size: (DYNAMIC_VERTICES * size_of::<Vertex>()) as u64,
            usage: wgpu::BufferUsages::VERTEX | wgpu::BufferUsages::COPY_DST,
            mapped_at_creation: false,
        });
        let (geometry, ranges) = static_geometry();
        let static_vertices = wgpu::util::DeviceExt::create_buffer_init(
            device,
            &wgpu::util::BufferInitDescriptor {
                label: Some("sky static vertices"),
                contents: bytemuck::cast_slice(&geometry),
                usage: wgpu::BufferUsages::VERTEX,
            },
        );
        // Vanilla textures: GL_NEAREST, GL_REPEAT (clouds rely on the wrap).
        let sampler = device.create_sampler(&wgpu::SamplerDescriptor {
            label: Some("sky"),
            address_mode_u: wgpu::AddressMode::Repeat,
            address_mode_v: wgpu::AddressMode::Repeat,
            ..Default::default()
        });
        let white = Image { width: 1, height: 1, rgba: vec![255; 4] };
        let group = |image: &Image| bind_group(device, queue, &layout, &uniforms, &sampler, image);
        let bind_groups = [group(&white), group(&white), group(&white), group(&white)];
        Self {
            pipelines, layout, uniforms, static_vertices, dynamic_vertices, ranges, sampler, bind_groups, prepared: None,
            dynamic_scratch: Vec::new(), uniform_scratch: vec![0; SLOT as usize * SLOTS],
        }
    }

    /// Sun, moon phases, clouds (missing ones stay white).
    pub fn set_textures(&mut self, device: &wgpu::Device, queue: &wgpu::Queue, env: &[Option<Arc<Image>>; 3]) {
        self.prepared = None;
        for (i, image) in env.iter().enumerate() {
            if let Some(image) = image {
                self.bind_groups[i + 1] = bind_group(device, queue, &self.layout, &self.uniforms, &self.sampler, image);
            }
        }
    }

    /// Rebuild/upload only when sky inputs changed. Returns whether preparation ran.
    /// The previous frame's lists and the scratch vectors keep their capacity.
    pub fn prepare(&mut self, queue: &wgpu::Queue, camera: &Camera, view_proj: Mat4) -> bool {
        let key = PrepareKey::new(camera, view_proj);
        if self.prepared.as_ref().is_some_and(|(previous, _)| *previous == key) {
            return false;
        }
        let frame = self.prepared.take().map_or_else(Frame::default, |(_, frame)| frame);
        let frame = self.prepare_uncached(queue, camera, view_proj, frame);
        self.prepared = Some((key, frame));
        true
    }

    pub fn draw_sky(&self, pass: &mut wgpu::RenderPass) {
        if let Some((_, frame)) = &self.prepared { self.draw(pass, &frame.sky); }
    }

    pub fn draw_clouds(&self, pass: &mut wgpu::RenderPass) {
        if let Some((_, frame)) = &self.prepared { self.draw(pass, &frame.clouds); }
    }

    /// This frame's sky and cloud draws: per-draw uniforms (a few hundred bytes) plus the
    /// small dynamic geometry; the rest is static. Reuses `frame`'s lists and the
    /// retained scratch vectors, preserving their capacity across cache misses.
    fn prepare_uncached(&mut self, queue: &wgpu::Queue, camera: &Camera, view_proj: Mat4, mut frame: Frame) -> Frame {
        let sky = &camera.sky;
        let r = &self.ranges;
        frame.sky.clear();
        frame.clouds.clear();
        self.dynamic_scratch.clear();
        let dynamic = &mut self.dynamic_scratch;
        let uniforms = &mut self.uniform_scratch;
        let mut slot = 0u32;
        let feet = Mat4::from_translation(-camera.offset);
        let mut push = |list: &mut Vec<DrawCall>, source: Source, pipe: Pipe, tex: Tex, model: Mat4, color: [f32; 4], fog: crate::fog::Fog, alpha_ref: f32, uv: [f32; 2]| {
            let (dyn_, vertices) = match source {
                Source::Static(range) => (false, range),
                Source::Dynamic(geometry) => {
                    if dynamic.len() + geometry.len() > DYNAMIC_VERTICES {
                        return;
                    }
                    let start = dynamic.len() as u32;
                    dynamic.extend(geometry);
                    (true, start..dynamic.len() as u32)
                }
            };
            if vertices.is_empty() || slot as usize >= SLOTS {
                return;
            }
            let u = DrawUniform {
                view_proj: view_proj.to_cols_array_2d(),
                model: model.to_cols_array_2d(),
                view: camera.view.to_cols_array_2d(),
                color,
                fog,
                misc: [if matches!(tex, Tex::White) { 0.0 } else { 1.0 }, uv[0], uv[1], alpha_ref],
            };
            let at = slot as usize * SLOT as usize;
            uniforms[at..at + size_of::<DrawUniform>()].copy_from_slice(bytemuck::bytes_of(&u));
            list.push(DrawCall { pipe, tex, slot, dynamic: dyn_, vertices });
            slot += 1;
        };
        let sky_fog = camera.sky_fog_state();
        let terrain_fog = camera.terrain_fog();
        let disabled = crate::fog::Fog::disabled();
        let none = [0.0; 2];

        if sky.flags() & 1 != 0 {
            let [cr, cg, cb] = sky.sky_color();
            // The upper sky plane in the sky colour, fogged towards the horizon.
            push(&mut frame.sky, Source::Static(r.sky_upper.clone()), Pipe::Opaque, Tex::White, feet, [cr, cg, cb, 1.0], sky_fog, -1.0, none);
            let angle = sky.celestial_angle();
            if let Some(rise) = sky.sunrise() {
                let flip = if (angle * std::f32::consts::TAU).sin() < 0.0 { 180f32 } else { 0.0 };
                let model = feet
                    * Mat4::from_rotation_x(90f32.to_radians())
                    * Mat4::from_rotation_z(flip.to_radians())
                    * Mat4::from_rotation_z(90f32.to_radians());
                push(&mut frame.sky, Source::Dynamic(sunrise_fan(rise)), Pipe::Alpha, Tex::White, model, [1.0; 4], disabled, -1.0, none);
            }
            let fade = 1.0 - sky.rain();
            let celestial = feet * Mat4::from_rotation_y((-90f32).to_radians()) * Mat4::from_rotation_x((angle * 360.0).to_radians());
            push(&mut frame.sky, Source::Static(r.sun.clone()), Pipe::Additive, Tex::Sun, celestial, [1.0, 1.0, 1.0, fade], disabled, -1.0, none);
            let phase = sky.moon_phase();
            let moon_uv = [(phase % 4) as f32 / 4.0, (phase / 4 % 2) as f32 / 2.0];
            push(&mut frame.sky, Source::Static(r.moon.clone()), Pipe::Additive, Tex::Moon, celestial, [1.0, 1.0, 1.0, fade], disabled, -1.0, moon_uv);
            let stars = sky.star_brightness() * fade;
            if stars > 0.0 {
                push(&mut frame.sky, Source::Static(r.stars.clone()), Pipe::Additive, Tex::White, celestial, [stars; 4], disabled, -1.0, none);
            }
            let below = sky.above_horizon();
            if below < 0.0 {
                // The dark lower plane and the black box around the view below the horizon.
                let model = feet * Mat4::from_translation(Vec3::new(0.0, 12.0, 0.0));
                push(&mut frame.sky, Source::Static(r.sky_lower.clone()), Pipe::Opaque, Tex::White, model, [0.0, 0.0, 0.0, 1.0], sky_fog, -1.0, none);
                push(&mut frame.sky, Source::Dynamic(void_box(-((below + 65.0) as f32))), Pipe::Opaque, Tex::White, feet, [1.0; 4], sky_fog, -1.0, none);
            }
            // (Vanilla's final glSkyList2 draw is a no-op with VBOs enabled, the default.)
        }

        if sky.flags() & 2 != 0 {
            // setupFog(0): the world fog state, alphaFunc(GREATER, 0.1).
            let feet_pos = camera.pos - camera.offset.as_dvec3();
            let [cr, cg, cb] = sky.cloud_color();
            let ticks = sky.cloud_time();
            let height = sky.cloud_height() - feet_pos.y as f32 + 0.33;
            if sky.flags() & 4 != 0 {
                // renderCloudsFancy's per-frame values, applied to the static cell geometry.
                let mut d1 = (feet_pos.x + ticks * f64::from(0.03f32)) / 12.0;
                let mut d2 = feet_pos.z / 12.0 + f64::from(0.33f32);
                d1 -= (d1 / 2048.0).floor() * 2048.0;
                d2 -= (d2 / 2048.0).floor() * 2048.0;
                let t = 0.00390625f32;
                let uv = [d1.floor() as f32 * t, d2.floor() as f32 * t];
                let (fx, fz) = ((d1 - d1.floor()) as f32, (d2 - d2.floor()) as f32);
                let model = feet * Mat4::from_scale(Vec3::new(12.0, 1.0, 12.0)) * Mat4::from_translation(Vec3::new(-fx, height, -fz));
                let color = [cr, cg, cb, 1.0];
                for pipe in [Pipe::CloudDepth, Pipe::CloudColor] {
                    if height > -5.0 {
                        push(&mut frame.clouds, Source::Static(r.cloud_bottoms.clone()), pipe, Tex::Clouds, model, color, terrain_fog, 0.1, uv);
                    }
                    if height <= 5.0 {
                        push(&mut frame.clouds, Source::Static(r.cloud_tops.clone()), pipe, Tex::Clouds, model, color, terrain_fog, 0.1, uv);
                    }
                    push(&mut frame.clouds, Source::Static(r.cloud_sides.clone()), pipe, Tex::Clouds, model, color, terrain_fog, 0.1, uv);
                }
            } else {
                let s = 4.8828125e-4f32;
                let mut d0 = feet_pos.x + ticks * f64::from(0.03f32);
                let mut d1 = feet_pos.z;
                d0 -= (d0 / 2048.0).floor() * 2048.0;
                d1 -= (d1 / 2048.0).floor() * 2048.0;
                let uv = [(d0 * f64::from(s)) as f32, (d1 * f64::from(s)) as f32];
                let model = feet * Mat4::from_translation(Vec3::new(0.0, height, 0.0));
                push(&mut frame.clouds, Source::Static(r.fast_clouds.clone()), Pipe::CloudColor, Tex::Clouds, model, [cr, cg, cb, 1.0], terrain_fog, 0.1, uv);
            }
        }

        queue.write_buffer(&self.uniforms, 0, &uniforms[..(slot as usize).max(1) * SLOT as usize]);
        if !dynamic.is_empty() {
            queue.write_buffer(&self.dynamic_vertices, 0, bytemuck::cast_slice(dynamic));
        }
        frame
    }

    fn draw(&self, pass: &mut wgpu::RenderPass, calls: &[DrawCall]) {
        if calls.is_empty() {
            return;
        }
        for call in calls {
            let buffer = if call.dynamic { &self.dynamic_vertices } else { &self.static_vertices };
            pass.set_vertex_buffer(0, buffer.slice(..));
            pass.set_pipeline(&self.pipelines[call.pipe as usize]);
            pass.set_bind_group(0, &self.bind_groups[call.tex as usize], &[call.slot * SLOT as u32]);
            pass.draw(call.vertices.clone(), 0..1);
        }
    }
}

fn bind_group(
    device: &wgpu::Device,
    queue: &wgpu::Queue,
    layout: &wgpu::BindGroupLayout,
    uniforms: &wgpu::Buffer,
    sampler: &wgpu::Sampler,
    image: &Image,
) -> wgpu::BindGroup {
    // Bound the upload: the decoder permits far bigger images than any real
    // sun/moon/clouds texture (vanilla ships <= 256; 4x HD packs fit under this).
    let (width, height) = image.fit_dims(4096);
    let extent = wgpu::Extent3d { width, height, depth_or_array_layers: 1 };
    let texture = device.create_texture(&wgpu::TextureDescriptor {
        label: Some("sky texture"),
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
        wgpu::TexelCopyBufferLayout { offset: 0, bytes_per_row: Some(4 * width), rows_per_image: Some(height) },
        extent,
    );
    let view = texture.create_view(&Default::default());
    device.create_bind_group(&wgpu::BindGroupDescriptor {
        label: Some("sky"),
        layout,
        entries: &[
            wgpu::BindGroupEntry {
                binding: 0,
                resource: wgpu::BindingResource::Buffer(wgpu::BufferBinding {
                    buffer: uniforms,
                    offset: 0,
                    size: wgpu::BufferSize::new(size_of::<DrawUniform>() as u64),
                }),
            },
            wgpu::BindGroupEntry { binding: 1, resource: wgpu::BindingResource::TextureView(&view) },
            wgpu::BindGroupEntry { binding: 2, resource: wgpu::BindingResource::Sampler(sampler) },
        ],
    })
}

/// A GL quad as two triangles (0, 1, 2) (0, 2, 3).
fn quad(pos: [[f32; 3]; 4], uv: [[f32; 2]; 4], color: [f32; 4]) -> Vec<Vertex> {
    quad_v(pos.map(Vec3::from), uv, color).to_vec()
}

fn quad_v(pos: [Vec3; 4], uv: [[f32; 2]; 4], color: [f32; 4]) -> [Vertex; 6] {
    let v = |i: usize| Vertex { pos: pos[i].to_array(), uv: uv[i], color };
    [v(0), v(1), v(2), v(0), v(2), v(3)]
}

/// `RenderGlobal.renderSky(BufferBuilder, posY, reverseX)`: a 13x13 grid of 64-block quads.
fn sky_plane(y: f32, reverse_x: bool) -> Vec<Vertex> {
    let mut out = Vec::new();
    for k in (-384..=384).step_by(64) {
        for l in (-384..=384).step_by(64) {
            let (mut f, mut f1) = (k as f32, (k + 64) as f32);
            if reverse_x {
                (f, f1) = (f1, f);
            }
            let (l0, l1) = (l as f32, (l + 64) as f32);
            out.extend(quad([[f, y, l0], [f1, y, l0], [f1, y, l1], [f, y, l1]], [[0.0; 2]; 4], [1.0; 4]));
        }
    }
    out
}

/// The sunrise/sunset triangle fan, as a triangle list.
fn sunrise_fan(rise: [f32; 4]) -> Vec<Vertex> {
    let center = Vertex { pos: [0.0, 100.0, 0.0], uv: [0.0; 2], color: rise };
    let rim: Vec<Vertex> = (0..=16)
        .map(|l| {
            let a = l as f32 * std::f32::consts::TAU / 16.0;
            let (s, c) = (mc_sin(a), mc_cos(a));
            Vertex { pos: [s * 120.0, c * 120.0, -c * 40.0 * rise[3]], uv: [0.0; 2], color: [rise[0], rise[1], rise[2], 0.0] }
        })
        .collect();
    rim.windows(2).flat_map(|w| [center, w[0], w[1]]).collect()
}

/// The black box vanilla draws around the camera when it is below the horizon.
fn void_box(top: f32) -> Vec<Vertex> {
    let k = [0.0, 0.0, 0.0, 1.0];
    let q = |p: [[f32; 3]; 4]| quad(p, [[0.0; 2]; 4], k);
    [
        q([[-1.0, top, 1.0], [1.0, top, 1.0], [1.0, -1.0, 1.0], [-1.0, -1.0, 1.0]]),
        q([[-1.0, -1.0, -1.0], [1.0, -1.0, -1.0], [1.0, top, -1.0], [-1.0, top, -1.0]]),
        q([[1.0, -1.0, -1.0], [1.0, -1.0, 1.0], [1.0, top, 1.0], [1.0, top, -1.0]]),
        q([[-1.0, top, -1.0], [-1.0, top, 1.0], [-1.0, -1.0, 1.0], [-1.0, -1.0, -1.0]]),
        q([[-1.0, -1.0, -1.0], [-1.0, -1.0, 1.0], [1.0, -1.0, 1.0], [1.0, -1.0, -1.0]]),
    ]
    .concat()
}

/// `MathHelper.sin` / `cos`: a 65536-entry table indexed by `(int)(a * 10430.378)`.
pub(crate) fn mc_sin(a: f32) -> f32 {
    let i = ((a * 10430.378) as i32 & 0xFFFF) as f64;
    (i * std::f64::consts::TAU / 65536.0).sin() as f32
}

pub(crate) fn mc_cos(a: f32) -> f32 {
    let i = ((a * 10430.378 + 16384.0) as i32 & 0xFFFF) as f64;
    (i * std::f64::consts::TAU / 65536.0).sin() as f32
}

/// `RenderGlobal.renderStars`: 1500 tries from `Random(10842)`, one quad per accepted star.
fn stars() -> Vec<[Vec3; 4]> {
    let mut r = JavaRandom::new(10842);
    let mut out = Vec::new();
    for _ in 0..1500 {
        let mut d0 = f64::from(r.next_float() * 2.0 - 1.0);
        let mut d1 = f64::from(r.next_float() * 2.0 - 1.0);
        let mut d2 = f64::from(r.next_float() * 2.0 - 1.0);
        let d3 = f64::from(0.15f32 + r.next_float() * 0.1);
        let mut d4 = d0 * d0 + d1 * d1 + d2 * d2;
        if !(d4 < 1.0 && d4 > 0.01) {
            continue;
        }
        d4 = 1.0 / d4.sqrt();
        d0 *= d4;
        d1 *= d4;
        d2 *= d4;
        let (d5, d6, d7) = (d0 * 100.0, d1 * 100.0, d2 * 100.0);
        let d8 = d0.atan2(d2);
        let (d9, d10) = (d8.sin(), d8.cos());
        let d11 = (d0 * d0 + d2 * d2).sqrt().atan2(d1);
        let (d12, d13) = (d11.sin(), d11.cos());
        let d14 = r.next_double() * std::f64::consts::PI * 2.0;
        let (d15, d16) = (d14.sin(), d14.cos());
        out.push(std::array::from_fn(|j| {
            let j = j as i32;
            let d18 = f64::from((j & 2) - 1) * d3;
            let d19 = f64::from(((j + 1) & 2) - 1) * d3;
            let d21 = d18 * d16 - d19 * d15;
            let d23 = d19 * d16 + d18 * d15;
            let d24 = d21 * d12;
            let d25 = -d21 * d13;
            let d26 = d25 * d9 - d23 * d10;
            let d28 = d23 * d9 + d25 * d10;
            Vec3::new((d5 + d26) as f32, (d6 + d24) as f32, (d7 + d28) as f32)
        }));
    }
    out
}

enum Source {
    Static(std::ops::Range<u32>),
    Dynamic(Vec<Vertex>),
}

/// Everything that never changes shape, built once.
fn static_geometry() -> (Vec<Vertex>, StaticRanges) {
    let mut v: Vec<Vertex> = Vec::new();
    let mut add = |g: Vec<Vertex>| {
        let start = v.len() as u32;
        v.extend(g);
        start..v.len() as u32
    };
    let sky_upper = add(sky_plane(16.0, false));
    let sky_lower = add(sky_plane(-16.0, true));
    let s = 30.0;
    let sun = add(quad([[-s, 100.0, -s], [s, 100.0, -s], [s, 100.0, s], [-s, 100.0, s]], [[0.0, 0.0], [1.0, 0.0], [1.0, 1.0], [0.0, 1.0]], [1.0; 4]));
    // Phase 0's cell of moon_phases.png; the phase moves it through the UV offset.
    let m = 20.0;
    let moon = add(quad([[-m, -100.0, m], [m, -100.0, m], [m, -100.0, -m], [-m, -100.0, -m]], [[0.25, 0.5], [0.0, 0.5], [0.0, 0.0], [0.25, 0.0]], [1.0; 4]));
    let stars = add(stars().iter().flat_map(|q| quad_v(*q, [[0.0; 2]; 4], [1.0; 4])).collect());
    let (bottoms, tops, sides) = fancy_cloud_cells();
    let cloud_bottoms = add(bottoms);
    let cloud_tops = add(tops);
    let cloud_sides = add(sides);
    let fast_clouds = add(fast_cloud_plane());
    (v, StaticRanges { sky_upper, sky_lower, sun, moon, stars, cloud_bottoms, cloud_tops, cloud_sides, fast_clouds })
}

/// `renderClouds` with fast graphics: one flat layer, at height 0 with no scroll (the draw
/// translates it to the cloud height and offsets its UVs).
fn fast_cloud_plane() -> Vec<Vertex> {
    let s = 4.8828125e-4f32;
    let c = [1.0, 1.0, 1.0, 0.8];
    let mut out = Vec::new();
    for i in (-256..256).step_by(32) {
        for j in (-256..256).step_by(32) {
            let (x0, x1, z0, z1) = (i as f32, (i + 32) as f32, j as f32, (j + 32) as f32);
            let uv = |x: f32, z: f32| [x * s, z * s];
            out.extend(quad([[x0, 0.0, z1], [x1, 0.0, z1], [x1, 0.0, z0], [x0, 0.0, z0]], [uv(x0, z1), uv(x1, z1), uv(x1, z0), uv(x0, z0)], c));
        }
    }
    out
}

/// `renderCloudsFancy`'s 8x8 grid of 8x8-texel cells with no scroll, fraction or height:
/// bottoms, tops and the layered side planes that make the texels read as boxes. The draw
/// applies `scale(12, 1, 12) * translate(-frac_x, height, -frac_z)` and the UV offset; the
/// vertex colours are vanilla's per-face factors (the cloud colour is the draw colour).
fn fancy_cloud_cells() -> (Vec<Vertex>, Vec<Vertex>, Vec<Vertex>) {
    let t = 0.00390625f32;
    let e = 9.765625e-4f32;
    let (bottom_c, top_c, side_x, side_z) = ([0.7, 0.7, 0.7, 0.8], [1.0, 1.0, 1.0, 0.8], [0.9, 0.9, 0.9, 0.8], [0.8, 0.8, 0.8, 0.8]);
    let (mut bottoms, mut tops, mut sides) = (Vec::new(), Vec::new(), Vec::new());
    let uv = |u: f32, v: f32| [u * t, v * t];
    for j1 in -3..=4 {
        for k1 in -3..=4 {
            let x0 = (j1 * 8) as f32;
            let z0 = (k1 * 8) as f32;
            let corners = [uv(x0, z0 + 8.0), uv(x0 + 8.0, z0 + 8.0), uv(x0 + 8.0, z0), uv(x0, z0)];
            bottoms.extend(quad([[x0, 0.0, z0 + 8.0], [x0 + 8.0, 0.0, z0 + 8.0], [x0 + 8.0, 0.0, z0], [x0, 0.0, z0]], corners, bottom_c));
            let y = 4.0 - e;
            tops.extend(quad([[x0, y, z0 + 8.0], [x0 + 8.0, y, z0 + 8.0], [x0 + 8.0, y, z0], [x0, y, z0]], corners, top_c));
            for l in 0..8 {
                let l = l as f32;
                let u = x0 + l + 0.5;
                let x_plane = |x: f32| {
                    quad([[x, 0.0, z0 + 8.0], [x, 4.0, z0 + 8.0], [x, 4.0, z0], [x, 0.0, z0]], [uv(u, z0 + 8.0), uv(u, z0 + 8.0), uv(u, z0), uv(u, z0)], side_x)
                };
                if j1 > -1 {
                    sides.extend(x_plane(x0 + l));
                }
                if j1 <= 1 {
                    sides.extend(x_plane(x0 + l + 1.0 - e));
                }
                let v = z0 + l + 0.5;
                let z_plane = |z: f32| {
                    quad([[x0, 4.0, z], [x0 + 8.0, 4.0, z], [x0 + 8.0, 0.0, z], [x0, 0.0, z]], [uv(x0, v), uv(x0 + 8.0, v), uv(x0 + 8.0, v), uv(x0, v)], side_z)
                };
                if k1 > -1 {
                    sides.extend(z_plane(z0 + l));
                }
                if k1 <= 1 {
                    sides.extend(z_plane(z0 + l + 1.0 - e));
                }
            }
        }
    }
    (bottoms, tops, sides)
}
#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn stars_are_on_the_100_block_sphere_and_deterministic() {
        let a = stars();
        assert!(a.len() > 400 && a.len() < 1500, "{} accepted", a.len());
        for q in &a {
            let c = (q[0] + q[1] + q[2] + q[3]) / 4.0;
            assert!((c.length() - 100.0).abs() < 0.5);
        }
        assert_eq!(a[0], stars()[0]);
    }

    #[test]
    fn mc_trig_matches_the_lookup_table() {
        assert_eq!(mc_sin(0.0), 0.0);
        assert!((mc_cos(0.0) - 1.0).abs() < 1e-6);
        assert!((mc_sin(std::f32::consts::FRAC_PI_2) - 1.0).abs() < 1e-4);
    }

    #[test]
    fn static_geometry_has_every_piece() {
        let (v, r) = static_geometry();
        for range in [&r.sky_upper, &r.sky_lower, &r.sun, &r.moon, &r.stars, &r.cloud_bottoms, &r.cloud_tops, &r.cloud_sides, &r.fast_clouds] {
            assert!(!range.is_empty() && range.end as usize <= v.len());
        }
        // 64 cells: one bottom and one top quad each.
        assert_eq!(r.cloud_bottoms.len(), 64 * 6);
        assert!(sunrise_fan([1.0; 4]).len() + void_box(-70.0).len() <= DYNAMIC_VERTICES);
    }

    fn base_camera() -> Camera {
        Camera {
            pos: glam::DVec3::new(8.0, 130.0, 8.0), yaw: 0.0, pitch: 0.0, fov: 70.0,
            view_distance: 192.0, fog: [0.2, 0.3, 0.4], lightmap_params: crate::lightmap::default_params(),
            sky: crate::camera::Sky([0.25, 0.3, 0.5, 0.8, 1.0, 0.4, 0.1, 0.6, 0.2, 0.0, 0.0, 0.8, 0.8, 0.8, 10.0, 128.0, 64.0, 7.0, 1.62]),
            view: Mat4::IDENTITY, offset: Vec3::new(0.0, 1.62, 0.0), world_fog: None, sky_fog: None,
        }
    }

    #[test]
    fn prepare_key_covers_every_sky_input() {
        let camera = base_camera();
        let base = PrepareKey::new(&camera, Mat4::IDENTITY);
        for i in 0..19 {
            let mut c = camera;
            c.sky.0[i] += 0.25;
            assert_ne!(PrepareKey::new(&c, Mat4::IDENTITY), base, "sky[{i}] must invalidate");
        }
        for (name, changed) in [
            ("eye", { let mut c = camera; c.pos.x += 1e-9; c }),
            ("offset", { let mut c = camera; c.offset.z += 0.1; c }),
            ("fog", { let mut c = camera; c.fog[1] += 0.1; c }),
            ("view_distance", { let mut c = camera; c.view_distance += 1.0; c }),
            ("view", { let mut c = camera; c.view = Mat4::from_rotation_y(0.1); c }),
            ("world_fog", { let mut c = camera; c.world_fog = Some(crate::fog::Fog::linear(0.0, 64.0, [0.1; 3])); c }),
            ("sky_fog", { let mut c = camera; c.sky_fog = Some(crate::fog::Fog::linear(0.0, 96.0, [0.2; 3])); c }),
        ] {
            assert_ne!(PrepareKey::new(&changed, Mat4::IDENTITY), base, "{name} must invalidate");
        }
        assert_ne!(PrepareKey::new(&camera, Mat4::from_translation(Vec3::X)), base, "view_proj must invalidate");
        let mut far = camera;
        far.pos.x = 30_000_000.0;
        let far_base = PrepareKey::new(&far, Mat4::IDENTITY);
        let mut far2 = far;
        far2.pos.x += 0.125;
        assert_ne!(PrepareKey::new(&far2, Mat4::IDENTITY), far_base, "far sub-block move must invalidate");
        let mut same = camera;
        same.lightmap_params[7] = 0.0;
        assert_eq!(PrepareKey::new(&same, Mat4::IDENTITY), base, "lightmap is not a sky input");
        let mut nan = camera;
        nan.sky.0[1] = f32::NAN;
        let nan_key = PrepareKey::new(&nan, Mat4::IDENTITY);
        assert_ne!(nan_key, nan_key, "NaN never hits the cache");
    }

    #[test]
    #[ignore = "requires a GPU adapter"]
    fn gpu_cached_sky_matches_rebuilt_frames() {
        let instance = wgpu::Instance::new(wgpu::InstanceDescriptor {
            backends: crate::test_backends(), ..wgpu::InstanceDescriptor::new_without_display_handle()
        });
        let adapter = pollster::block_on(instance.request_adapter(&Default::default())).unwrap();
        let timing = crate::gpu_timing::requested_features(adapter.features(), true);
        let (device, queue) = pollster::block_on(adapter.request_device(&wgpu::DeviceDescriptor {
            required_features: timing, ..Default::default()
        })).unwrap();
        assert!(!device.features().contains(wgpu::Features::TIMESTAMP_QUERY)
            && !device.features().contains(wgpu::Features::TIMESTAMP_QUERY_INSIDE_ENCODERS));
        assert!(crate::gpu_timing::GpuTiming::new(&device, &queue).is_none());
        let format = wgpu::TextureFormat::Rgba8Unorm;
        let mut cached = SkyRenderer::new(&device, &queue, format, wgpu::TextureFormat::Depth32Float);
        let mut reference = SkyRenderer::new(&device, &queue, format, wgpu::TextureFormat::Depth32Float);
        let target = |label: &str| {
            device.create_texture(&wgpu::TextureDescriptor {
                label: Some(label), size: wgpu::Extent3d { width: 128, height: 128, depth_or_array_layers: 1 },
                mip_level_count: 1, sample_count: 1, dimension: wgpu::TextureDimension::D2,
                format, usage: wgpu::TextureUsages::RENDER_ATTACHMENT | wgpu::TextureUsages::COPY_SRC,
                view_formats: &[],
            })
        };
        let make = |label: &str| {
            let color = target(label);
            let depth = device.create_texture(&wgpu::TextureDescriptor {
                label: None, size: wgpu::Extent3d { width: 128, height: 128, depth_or_array_layers: 1 },
                mip_level_count: 1, sample_count: 1, dimension: wgpu::TextureDimension::D2,
                format: wgpu::TextureFormat::Depth32Float, usage: wgpu::TextureUsages::RENDER_ATTACHMENT, view_formats: &[],
            });
            let color_view = color.create_view(&Default::default());
            let depth_view = depth.create_view(&Default::default());
            (color, color_view, depth_view)
        };
        let (cached_tex, cached_color, cached_depth) = make("cached");
        let (reference_tex, reference_color, reference_depth) = make("reference");
        let extent = wgpu::Extent3d { width: 128, height: 128, depth_or_array_layers: 1 };
        let phase_image = |sky: &SkyRenderer, color: &wgpu::TextureView, depth: &wgpu::TextureView, tex: &wgpu::Texture| {
            let mut encoder = device.create_command_encoder(&Default::default());
            {
                let mut pass = encoder.begin_render_pass(&wgpu::RenderPassDescriptor {
                    label: None,
                    color_attachments: &[Some(wgpu::RenderPassColorAttachment {
                        view: color, resolve_target: None, depth_slice: None,
                        ops: wgpu::Operations {
                            load: wgpu::LoadOp::Clear(wgpu::Color { r: 0.05, g: 0.1, b: 0.15, a: 1.0 }),
                            store: wgpu::StoreOp::Store,
                        },
                    })],
                    depth_stencil_attachment: Some(wgpu::RenderPassDepthStencilAttachment {
                        view: depth,
                        depth_ops: Some(wgpu::Operations { load: wgpu::LoadOp::Clear(0.0), store: wgpu::StoreOp::Store }),
                        stencil_ops: None,
                    }),
                    ..Default::default()
                });
                sky.draw_sky(&mut pass);
                sky.draw_clouds(&mut pass);
            }
            let buffer = device.create_buffer(&wgpu::BufferDescriptor {
                label: None, size: 128 * 128 * 4, usage: wgpu::BufferUsages::COPY_DST | wgpu::BufferUsages::MAP_READ,
                mapped_at_creation: false,
            });
            encoder.copy_texture_to_buffer(
                tex.as_image_copy(),
                wgpu::TexelCopyBufferInfo { buffer: &buffer, layout: wgpu::TexelCopyBufferLayout { offset: 0, bytes_per_row: Some(128 * 4), rows_per_image: None } },
                extent,
            );
            (encoder, buffer)
        };
        let mut readbacks: Vec<(String, wgpu::Buffer, wgpu::Buffer)> = Vec::new();
        let mut camera = base_camera();
        let mut run = |cached: &mut SkyRenderer, reference: &mut SkyRenderer, camera: &Camera, label: &str, expect: bool| {
            // Submit each phase before the next phase's uniform writes; no CPU wait yet.
            let view_proj = glam::camera::rh::proj::directx::perspective_infinite_reverse(camera.fov.to_radians(), 4.0 / 3.0, 0.05) * camera.view;
            reference.prepared = None;
            let ran = cached.prepare(&queue, camera, view_proj);
            assert_eq!(ran, expect, "{label} cache expectation");
            assert!(reference.prepare(&queue, camera, view_proj), "{label} reference must always prepare");
            // Independent draw-count assertions: cached/reference pixel equality alone
            // cannot catch draws silently dropped by an undersized SLOTS buffer.
            if label == "initial" || label == "maximum draws" {
                let frame = &cached.prepared.as_ref().unwrap().1;
                let expected_sky = if label == "initial" { 5 } else { 7 };
                assert_eq!(frame.sky.len(), expected_sky, "{label}: sky draw count");
                assert_eq!(frame.clouds.len(), 6, "{label}: fancy cloud draws in both passes");
                assert_eq!(frame.clouds.iter().filter(|c| matches!(c.pipe, Pipe::CloudDepth)).count(), 3, "{label}: three depth passes");
                assert_eq!(frame.clouds.iter().filter(|c| matches!(c.pipe, Pipe::CloudColor)).count(), 3, "{label}: three color passes");
                let mut slots: Vec<u32> = frame.sky.iter().chain(&frame.clouds).map(|c| c.slot).collect();
                slots.sort_unstable();
                assert_eq!(slots, (0u32..(expected_sky + 6) as u32).collect::<Vec<u32>>(), "{label}: contiguous unique uniform slots");
            }
            let (a, ab) = phase_image(cached, &cached_color, &cached_depth, &cached_tex);
            let (b, bb) = phase_image(reference, &reference_color, &reference_depth, &reference_tex);
            queue.submit([a.finish(), b.finish()]);
            readbacks.push((label.into(), ab, bb));
        };
        run(&mut cached, &mut reference, &camera, "initial", true);
        run(&mut cached, &mut reference, &camera, "repeat", false);
        camera.sky.0[17] = 1.0;
        camera.sky.0[7] = 0.0;
        run(&mut cached, &mut reference, &camera, "sky only", true);
        camera.sky.0[1] += 0.05;
        run(&mut cached, &mut reference, &camera, "sky colour", true);
        camera.sky.0[17] = 7.0;
        camera.sky.0[14] += 1.0;
        run(&mut cached, &mut reference, &camera, "cloud time", true);
        camera.sky.0[7] = 0.4;
        run(&mut cached, &mut reference, &camera, "sunrise", true);
        camera.sky.0[10] = 3.0;
        run(&mut cached, &mut reference, &camera, "moon phase", true);
        camera.sky.0[17] = 3.0;
        run(&mut cached, &mut reference, &camera, "cloud mode flag", true);
        run(&mut cached, &mut reference, &camera, "repeat2", false);
        // A forced miss must reuse the frame lists and scratch, not reallocate.
        let ptr = |r: &SkyRenderer| {
            let f = &r.prepared.as_ref().unwrap().1;
            (f.sky.as_ptr(), f.clouds.as_ptr(), r.dynamic_scratch.as_ptr(), r.uniform_scratch.as_ptr())
        };
        let before = ptr(&cached);
        camera.fov = 95.0;
        run(&mut cached, &mut reference, &camera, "fov", true);
        assert_eq!(ptr(&cached), before, "missed prepare reuses frame lists and scratch");
        camera.pos.x = 30_000_000.0;
        run(&mut cached, &mut reference, &camera, "far base", true);
        camera.pos.x += 0.125;
        run(&mut cached, &mut reference, &camera, "far move", true);
        camera.offset = Vec3::new(0.5, 1.62, 0.0);
        run(&mut cached, &mut reference, &camera, "offset", true);
        camera.fog[0] = 0.9;
        run(&mut cached, &mut reference, &camera, "fog", true);
        camera.view_distance = 64.0;
        run(&mut cached, &mut reference, &camera, "view distance", true);
        camera.sky.0[17] = 0.0;
        camera.sky.0[16] = -1.0;
        run(&mut cached, &mut reference, &camera, "sky disabled", true);
        camera.sky.0[17] = 7.0;
        camera.sky.0[16] = 64.0;
        run(&mut cached, &mut reference, &camera, "sky restored", true);
        let tinted = Arc::new(Image { width: 1, height: 1, rgba: vec![32, 192, 64, 255] });
        let env = [Some(tinted.clone()), Some(tinted.clone()), Some(tinted)];
        cached.set_textures(&device, &queue, &env);
        reference.set_textures(&device, &queue, &env);
        run(&mut cached, &mut reference, &camera, "after texture reload", true);
        run(&mut cached, &mut reference, &camera, "repeat after reload", false);
        // Maximum draw count: sky flags 7 + below-horizon lower sky/void + fancy clouds.
        camera = base_camera();
        camera.sky.0[16] = -1.0;
        run(&mut cached, &mut reference, &camera, "maximum draws", true);
        run(&mut cached, &mut reference, &camera, "repeat maximum draws", false);
        let flat = |bytes: &[u8]| bytes.as_chunks::<4>().0.iter().all(|p| *p == bytes[..4]);
        let read = |buffer: &wgpu::Buffer| {
            let (tx, rx) = std::sync::mpsc::channel();
            buffer.map_async(wgpu::MapMode::Read, .., move |r| tx.send(r).unwrap());
            device.poll(wgpu::PollType::wait_indefinitely()).unwrap();
            rx.recv().unwrap().unwrap();
            buffer.get_mapped_range(..).unwrap().to_vec()
        };
        let mut images: std::collections::HashMap<String, Vec<u8>> = std::collections::HashMap::new();
        for (label, ab, bb) in &readbacks {
            let c = read(ab);
            let r = read(bb);
            assert_eq!(c, r, "{label}: cached and rebuilt frames must produce identical pixels");
            images.insert(label.clone(), c);
        }
        assert!(!flat(&images["initial"]), "baseline frame must draw more than the clear colour");
        assert_ne!(images["sky colour"], images["sky only"], "sky colour change must alter pixels");
        assert!(flat(&images["sky disabled"]), "disabled sky should render only the clear colour");
        assert_ne!(images["sky restored"], images["sky disabled"], "restored state must differ from disabled");
        assert_ne!(images["after texture reload"], images["sky restored"], "texture reload must alter pixels");
    }
}
