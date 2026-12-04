//! Native main-menu panorama (`GuiMainMenu.renderSkybox`).
//!
//! Java cancels the vanilla skybox for the exact vanilla screen and sends
//! `TAG_GUI_PANORAMA` (the current GUI draw state + `panoramaTimer` + GUI size).
//! This module reproduces vanilla's algorithm on the GPU:
//! - `drawPanorama`: the six-face cube under `gluPerspective(120, 1, .05, 10)`,
//!   64 sub-pixel-jittered passes with alpha `255 / (j + 1)`, alpha written only
//!   on the first pass;
//! - `rotateAndBlurSkybox` x7: copy the 256² target into a texture, then blend
//!   three offset, rotated quads of it back over the target;
//! - the final full-screen GUI quad samples the copy taken by the seventh call
//!   (the seventh blur draw is never sampled by vanilla, so it is skipped).
//!
//! The target is stored in GL orientation (row 0 = GL's bottom row: clip y is
//! flipped while rendering into it), so every vanilla texture coordinate that
//! samples the copy can be used unchanged.

use glam::{Mat4, Vec3, Vec4};

use crate::atlas::Image;
use crate::entity_state;
use crate::gui::{Draw, TEXTURE_ENABLED, TextureStage};
use crate::gui_text::{ELEMENTS, vert};

/// Native-reserved texture handle the final GUI quad samples (the blurred copy).
pub const TEXTURE: u32 = 0x8000_0001;

/// `assets/<ns>/<path>` for a `ns:path` resource location (default `minecraft`).
pub fn resource_path(location: &str) -> String {
    match location.split_once(':') {
        Some((ns, path)) => format!("assets/{ns}/{path}"),
        None => format!("assets/minecraft/{location}"),
    }
}
const SIZE: u32 = 256;
const FORMAT: wgpu::TextureFormat = wgpu::TextureFormat::Rgba8Unorm;
const PASSES: usize = 64;
const CUBE_QUADS: usize = 6 * PASSES;
const BLUR_QUADS: usize = 3;
const QUADS: usize = CUBE_QUADS + BLUR_QUADS;
/// Sampler flags for the final quad: linear min/mag, repeat (vanilla sets
/// GL_LINEAR on the background texture in `rotateAndBlurSkybox`).
const LINEAR: u32 = 3;
/// Per-face cap on the 6-layer array (8x vanilla's 256): keeps a pathological
/// pack's array allocation bounded regardless of the decoder's generous limit.
const FACE_CAP: u32 = 2048;

/// `panoramaTimer` (already advanced by this frame's partial ticks) and the
/// scaled GUI size the final quad covers.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Params {
    pub timer: f32,
    pub width: f32,
    pub height: f32,
}

impl Params {
    pub fn valid(self) -> bool {
        self.timer.is_finite() && [self.width, self.height].iter().all(|v| v.is_finite() && *v > 0.0 && *v < 1.0e5)
    }
}

/// Static geometry, built once. Cube vertices hold the face-rotated corner
/// (`pos`, w = 1) and the pass's sub-pixel jitter (`offset.xyz`, `offset.w` 0);
/// the shader applies the per-frame rotation. Blur vertices are final clip
/// positions (`offset.w` 1).
#[repr(C)]
#[derive(Clone, Copy, Debug, bytemuck::Pod, bytemuck::Zeroable)]
struct Vertex {
    pos: [f32; 4],
    offset: [f32; 4],
    uv: [f32; 2],
    alpha: f32,
    /// Face index into the face array texture (cube only).
    layer: f32,
}

/// The only per-frame data: 128 bytes instead of re-uploading every vertex.
#[repr(C)]
#[derive(Clone, Copy, Debug, PartialEq, bytemuck::Pod, bytemuck::Zeroable)]
struct Uniforms {
    /// Target clip conversion * `gluPerspective(120, 1, .05, 10)` * the fixed base rotation.
    projection: [[f32; 4]; 4],
    /// `Rx(sin(timer / 400) * 25 + 20) * Ry(-timer * 0.1)`.
    rotation: [[f32; 4]; 4],
}

fn uniforms(params: Params) -> Uniforms {
    let base = rotate(180.0, Vec3::X) * rotate(90.0, Vec3::Z);
    let pitch = (params.timer / 400.0).sin() * 25.0 + 20.0;
    let yaw = -params.timer * 0.1;
    Uniforms {
        projection: (target_clip() * glu_perspective(120.0, 1.0, 0.05, 10.0) * base).to_cols_array_2d(),
        rotation: (rotate(pitch, Vec3::X) * rotate(yaw, Vec3::Y)).to_cols_array_2d(),
    }
}

/// What the vertex shader computes — vanilla's
/// `P * base * T(jitter) * Rx * Ry * face` applied to the corner.
#[cfg(test)]
fn clip(v: &Vertex, u: &Uniforms) -> Vec4 {
    if v.offset[3] > 0.5 {
        return Vec4::from_array(v.pos);
    }
    let rotated = Mat4::from_cols_array_2d(&u.rotation) * Vec4::from_array(v.pos);
    let eye = rotated.truncate() + Vec3::new(v.offset[0], v.offset[1], v.offset[2]);
    Mat4::from_cols_array_2d(&u.projection) * eye.extend(1.0)
}

fn rotate(degrees: f32, axis: Vec3) -> Mat4 {
    Mat4::from_axis_angle(axis, degrees.to_radians())
}

/// `gluPerspective` (GL clip space, z in -w..w).
fn glu_perspective(fovy_degrees: f32, aspect: f32, near: f32, far: f32) -> Mat4 {
    let f = 1.0 / (fovy_degrees.to_radians() / 2.0).tan();
    Mat4::from_cols(
        Vec4::new(f / aspect, 0.0, 0.0, 0.0),
        Vec4::new(0.0, f, 0.0, 0.0),
        Vec4::new(0.0, 0.0, (far + near) / (near - far), -1.0),
        Vec4::new(0.0, 0.0, 2.0 * far * near / (near - far), 0.0),
    )
}

/// Clip-space y flip (GL-oriented target) after GL→wgpu depth conversion.
fn target_clip() -> Mat4 {
    let flip = Mat4::from_cols(Vec4::X, -Vec4::Y, Vec4::Z, Vec4::W);
    let depth = Mat4::from_cols(Vec4::X, Vec4::Y, Vec4::new(0.0, 0.0, 0.5, 0.0), Vec4::new(0.0, 0.0, 0.5, 1.0));
    flip * depth
}

/// All panorama geometry (static): the cube pass-major (`pass * 6 + face`, so
/// the alpha-writing first pass and the 63 colour-only passes are each one
/// contiguous range), then the three blur quads.
fn vertices() -> Vec<Vertex> {
    let mut out = Vec::with_capacity(QUADS * 4);
    let faces = [
        Mat4::IDENTITY,
        rotate(90.0, Vec3::Y),
        rotate(180.0, Vec3::Y),
        rotate(-90.0, Vec3::Y),
        rotate(90.0, Vec3::X),
        rotate(-90.0, Vec3::X),
    ];
    const CORNERS: [([f32; 3], [f32; 2]); 4] = [
        ([-1.0, -1.0, 1.0], [0.0, 0.0]),
        ([1.0, -1.0, 1.0], [1.0, 0.0]),
        ([1.0, 1.0, 1.0], [1.0, 1.0]),
        ([-1.0, 1.0, 1.0], [0.0, 1.0]),
    ];
    for j in 0..PASSES {
        let dx = ((j % 8) as f32 / 8.0 - 0.5) / 64.0;
        let dy = ((j / 8) as f32 / 8.0 - 0.5) / 64.0;
        let alpha = (255 / (j + 1)) as f32 / 255.0;
        for (k, face) in faces.iter().enumerate() {
            for (pos, uv) in CORNERS {
                let local = *face * Vec4::new(pos[0], pos[1], pos[2], 1.0);
                out.push(Vertex { pos: local.to_array(), offset: [dx, dy, 0.0, 0.0], uv, alpha, layer: k as f32 });
            }
        }
    }
    // rotateAndBlurSkybox: GUI corners (normalised, y down) → vanilla's rotated uvs.
    for j in 0..BLUR_QUADS {
        let alpha = 1.0 / (j + 1) as f32;
        let du = (j as f32 - 1.0) / 256.0;
        for ((sx, sy), uv) in [
            ((1.0f32, 1.0f32), [du, 1.0]),
            ((1.0, 0.0), [1.0 + du, 1.0]),
            ((0.0, 0.0), [1.0 + du, 0.0]),
            ((0.0, 1.0), [du, 0.0]),
        ] {
            // GUI ortho → NDC (y up), then the GL-orientation flip.
            let pos = [2.0 * sx - 1.0, -(1.0 - 2.0 * sy), 0.5, 1.0];
            out.push(Vertex { pos, offset: [0.0, 0.0, 0.0, 1.0], uv, alpha, layer: 0.0 });
        }
    }
    out
}

/// The final full-screen quad (`renderSkybox`'s last draw) in GUI coordinates,
/// in the immediate-mode vertex format the GUI pipeline decodes.
pub fn final_quad(id: u32, params: Params) -> crate::GlList {
    let (w, h) = (params.width, params.height);
    let f = 120.0 / w.max(h);
    let (f1, f2) = (h * f / 256.0, w * f / 256.0);
    let white = [1.0; 4];
    let normal = [0.0, 0.0, 1.0];
    let mut bytes = Vec::with_capacity(4 * 48);
    vert(&mut bytes, 0.0, h, 0.5 - f1, 0.5 + f2, white, normal);
    vert(&mut bytes, w, h, 0.5 - f1, 0.5 - f2, white, normal);
    vert(&mut bytes, w, 0.0, 0.5 + f1, 0.5 - f2, white, normal);
    vert(&mut bytes, 0.0, 0.0, 0.5 + f1, 0.5 + f2, white, normal);
    crate::GlList { id, mode: 7, vertices: 4, stride: 48, elements: ELEMENTS.to_vec(), bytes }
}

/// State of the final quad as vanilla leaves it: depth test/write on (LEQUAL),
/// SRC_ALPHA blend, alpha test off, the blurred copy on unit 0 only.
pub fn final_state(draw: &mut Draw) {
    use entity_state::{BLEND, DEPTH_TEST, DEPTH_WRITE};
    draw.state.flags = DEPTH_TEST | DEPTH_WRITE | BLEND;
    draw.state.depth = 515;
    draw.state.blend = [770, 771, 1, 0, 32774, 32774];
    draw.color = [1.0; 4];
    draw.stages = [
        TextureStage { texture: TEXTURE, sampler: LINEAR, flags: TEXTURE_ENABLED, ..TextureStage::default() },
        TextureStage::default(),
        TextureStage::default(),
    ];
}

#[derive(Clone, Copy, PartialEq, Eq)]
enum Faces {
    Missing,
    Failed,
}

pub struct Renderer {
    target: wgpu::Texture,
    target_view: wgpu::TextureView,
    copy: wgpu::Texture,
    cube_first: wgpu::RenderPipeline,
    cube_rest: wgpu::RenderPipeline,
    blur: wgpu::RenderPipeline,
    face_layout: wgpu::BindGroupLayout,
    nearest: wgpu::Sampler,
    /// The six faces as one array texture, bound once for the whole cube.
    faces: Result<wgpu::BindGroup, Faces>,
    /// Resource locations `faces` was loaded (or failed) for.
    faces_for: Vec<String>,
    copy_group: wgpu::BindGroup,
    vertices: wgpu::Buffer,
    indices: wgpu::Buffer,
    uniforms: wgpu::Buffer,
    uniform_group: wgpu::BindGroup,
    /// Timer and faces of the last rendered panorama: an unchanged one keeps its texture.
    rendered: Option<f32>,
}

impl Renderer {
    pub fn new(device: &wgpu::Device) -> Self {
        let shader = device.create_shader_module(wgpu::include_wgsl!("panorama.wgsl"));
        let layout = device.create_bind_group_layout(&wgpu::BindGroupLayoutDescriptor {
            label: Some("panorama"),
            entries: &[
                wgpu::BindGroupLayoutEntry {
                    binding: 0,
                    visibility: wgpu::ShaderStages::FRAGMENT,
                    ty: wgpu::BindingType::Texture {
                        sample_type: wgpu::TextureSampleType::Float { filterable: true },
                        view_dimension: wgpu::TextureViewDimension::D2,
                        multisampled: false,
                    },
                    count: None,
                },
                wgpu::BindGroupLayoutEntry {
                    binding: 1,
                    visibility: wgpu::ShaderStages::FRAGMENT,
                    ty: wgpu::BindingType::Sampler(wgpu::SamplerBindingType::Filtering),
                    count: None,
                },
            ],
        });
        let uniform_layout = device.create_bind_group_layout(&wgpu::BindGroupLayoutDescriptor {
            label: Some("panorama uniforms"),
            entries: &[wgpu::BindGroupLayoutEntry {
                binding: 0,
                visibility: wgpu::ShaderStages::VERTEX,
                ty: wgpu::BindingType::Buffer {
                    ty: wgpu::BufferBindingType::Uniform,
                    has_dynamic_offset: false,
                    min_binding_size: wgpu::BufferSize::new(size_of::<Uniforms>() as u64),
                },
                count: None,
            }],
        });
        let face_layout = device.create_bind_group_layout(&wgpu::BindGroupLayoutDescriptor {
            label: Some("panorama faces"),
            entries: &[
                wgpu::BindGroupLayoutEntry {
                    binding: 2,
                    visibility: wgpu::ShaderStages::FRAGMENT,
                    ty: wgpu::BindingType::Texture {
                        sample_type: wgpu::TextureSampleType::Float { filterable: true },
                        view_dimension: wgpu::TextureViewDimension::D2Array,
                        multisampled: false,
                    },
                    count: None,
                },
                wgpu::BindGroupLayoutEntry {
                    binding: 3,
                    visibility: wgpu::ShaderStages::FRAGMENT,
                    ty: wgpu::BindingType::Sampler(wgpu::SamplerBindingType::Filtering),
                    count: None,
                },
            ],
        });
        let blur_layout = device.create_pipeline_layout(&wgpu::PipelineLayoutDescriptor {
            label: Some("panorama blur"),
            bind_group_layouts: &[Some(&layout), Some(&uniform_layout)],
            ..Default::default()
        });
        let cube_layout = device.create_pipeline_layout(&wgpu::PipelineLayoutDescriptor {
            label: Some("panorama cube"),
            bind_group_layouts: &[Some(&face_layout), Some(&uniform_layout)],
            ..Default::default()
        });
        // SRC_ALPHA, ONE_MINUS_SRC_ALPHA for colour; ONE, ZERO for alpha
        // (`tryBlendFuncSeparate` in both vanilla passes).
        let blend = wgpu::BlendState {
            color: wgpu::BlendComponent {
                src_factor: wgpu::BlendFactor::SrcAlpha,
                dst_factor: wgpu::BlendFactor::OneMinusSrcAlpha,
                operation: wgpu::BlendOperation::Add,
            },
            alpha: wgpu::BlendComponent {
                src_factor: wgpu::BlendFactor::One,
                dst_factor: wgpu::BlendFactor::Zero,
                operation: wgpu::BlendOperation::Add,
            },
        };
        let pipeline = |label, write_mask, layout: &wgpu::PipelineLayout, fragment| device.create_render_pipeline(&wgpu::RenderPipelineDescriptor {
            label: Some(label),
            layout: Some(layout),
            vertex: wgpu::VertexState {
                module: &shader,
                entry_point: Some("vs_main"),
                compilation_options: Default::default(),
                buffers: &[Some(wgpu::VertexBufferLayout {
                    array_stride: size_of::<Vertex>() as u64,
                    step_mode: wgpu::VertexStepMode::Vertex,
                    attributes: &wgpu::vertex_attr_array![0 => Float32x4, 1 => Float32x4, 2 => Float32x2, 3 => Float32, 4 => Float32],
                })],
            },
            fragment: Some(wgpu::FragmentState {
                module: &shader,
                entry_point: Some(fragment),
                compilation_options: Default::default(),
                targets: &[Some(wgpu::ColorTargetState { format: FORMAT, blend: Some(blend), write_mask })],
            }),
            primitive: wgpu::PrimitiveState { cull_mode: None, ..Default::default() },
            depth_stencil: None,
            multisample: Default::default(),
            multiview_mask: None,
            cache: None,
        });
        let cube_first = pipeline("panorama cube (first pass)", wgpu::ColorWrites::ALL, &cube_layout, "fs_cube");
        let cube_rest = pipeline("panorama cube", wgpu::ColorWrites::COLOR, &cube_layout, "fs_cube");
        let blur = pipeline("panorama blur", wgpu::ColorWrites::COLOR, &blur_layout, "fs_blur");
        let texture = |label, usage| device.create_texture(&wgpu::TextureDescriptor {
            label: Some(label),
            size: wgpu::Extent3d { width: SIZE, height: SIZE, depth_or_array_layers: 1 },
            mip_level_count: 1,
            sample_count: 1,
            dimension: wgpu::TextureDimension::D2,
            format: FORMAT,
            usage,
            view_formats: &[],
        });
        let target = texture("panorama target", wgpu::TextureUsages::RENDER_ATTACHMENT | wgpu::TextureUsages::COPY_SRC);
        let copy = texture("panorama copy", wgpu::TextureUsages::TEXTURE_BINDING | wgpu::TextureUsages::COPY_DST);
        let target_view = target.create_view(&Default::default());
        let nearest = device.create_sampler(&wgpu::SamplerDescriptor {
            label: Some("panorama faces"),
            address_mode_u: wgpu::AddressMode::Repeat,
            address_mode_v: wgpu::AddressMode::Repeat,
            ..Default::default()
        });
        let linear = device.create_sampler(&wgpu::SamplerDescriptor {
            label: Some("panorama blur"),
            address_mode_u: wgpu::AddressMode::Repeat,
            address_mode_v: wgpu::AddressMode::Repeat,
            mag_filter: wgpu::FilterMode::Linear,
            min_filter: wgpu::FilterMode::Linear,
            ..Default::default()
        });
        let copy_group = bind_group(device, &layout, &copy.create_view(&Default::default()), &linear);
        let vertices = wgpu::util::DeviceExt::create_buffer_init(device, &wgpu::util::BufferInitDescriptor {
            label: Some("panorama vertices"),
            contents: bytemuck::cast_slice(&vertices()),
            usage: wgpu::BufferUsages::VERTEX,
        });
        let uniforms = device.create_buffer(&wgpu::BufferDescriptor {
            label: Some("panorama uniforms"),
            size: size_of::<Uniforms>() as u64,
            usage: wgpu::BufferUsages::UNIFORM | wgpu::BufferUsages::COPY_DST,
            mapped_at_creation: false,
        });
        let uniform_group = device.create_bind_group(&wgpu::BindGroupDescriptor {
            label: Some("panorama uniforms"),
            layout: &uniform_layout,
            entries: &[wgpu::BindGroupEntry { binding: 0, resource: uniforms.as_entire_binding() }],
        });
        let quad_indices: Vec<u32> = (0..QUADS as u32).flat_map(|q| {
            let b = q * 4;
            [b, b + 1, b + 2, b, b + 2, b + 3]
        }).collect();
        let indices = wgpu::util::DeviceExt::create_buffer_init(device, &wgpu::util::BufferInitDescriptor {
            label: Some("panorama indices"),
            contents: bytemuck::cast_slice(&quad_indices),
            usage: wgpu::BufferUsages::INDEX,
        });
        Self {
            target, target_view, copy, cube_first, cube_rest, blur, face_layout, nearest,
            faces: Err(Faces::Missing), faces_for: Vec::new(), copy_group, vertices, indices,
            uniforms, uniform_group, rendered: None,
        }
    }

    /// The texture the final GUI quad samples (bound under [`TEXTURE`]).
    pub fn output(&self) -> &wgpu::Texture {
        &self.copy
    }

    /// Face textures need (re)loading: a different face set than the one loaded,
    /// or none loaded yet and no failed attempt since the last asset change.
    pub fn wants_faces(&self, faces: &[String]) -> bool {
        self.faces_for != faces || matches!(self.faces, Err(Faces::Missing))
    }

    /// Asset roots changed (resource packs): reload the faces on next use.
    pub fn clear_faces(&mut self) {
        self.faces = Err(Faces::Missing);
    }

    /// Uploads the six faces, or records the failure so the next attempt waits for new assets.
    pub fn set_faces(&mut self, device: &wgpu::Device, queue: &wgpu::Queue, locations: &[String],
        faces: Option<Vec<Image>>) {
        self.faces_for = locations.to_vec();
        let Some(faces) = faces.filter(|f| f.len() == 6) else {
            log::warn!(target: "rustvulkan", "panorama faces {locations:?} missing from the asset roots; menu background stays empty");
            self.faces = Err(Faces::Failed);
            return;
        };
        // One array texture needs one size: a resource pack mixing face sizes gets
        // the others resampled to the first face's (nearest, like the face sampler).
        // The dims also bound the 6-layer allocation, so oversized faces (the
        // decoder permits far bigger) resample under FACE_CAP — vanilla's are 256.
        let (width, height) = faces[0].fit_dims(FACE_CAP);
        let texture = device.create_texture(&wgpu::TextureDescriptor {
            label: Some("panorama faces"),
            size: wgpu::Extent3d { width, height, depth_or_array_layers: 6 },
            mip_level_count: 1,
            sample_count: 1,
            dimension: wgpu::TextureDimension::D2,
            format: FORMAT,
            usage: wgpu::TextureUsages::TEXTURE_BINDING | wgpu::TextureUsages::COPY_DST,
            view_formats: &[],
        });
        for (layer, image) in faces.iter().enumerate() {
            let rgba = image.fitted((width, height));
            queue.write_texture(
                wgpu::TexelCopyTextureInfo {
                    texture: &texture,
                    mip_level: 0,
                    origin: wgpu::Origin3d { x: 0, y: 0, z: layer as u32 },
                    aspect: wgpu::TextureAspect::All,
                },
                &rgba,
                wgpu::TexelCopyBufferLayout { offset: 0, bytes_per_row: Some(width * 4), rows_per_image: Some(height) },
                wgpu::Extent3d { width, height, depth_or_array_layers: 1 },
            );
        }
        let view = texture.create_view(&wgpu::TextureViewDescriptor {
            dimension: Some(wgpu::TextureViewDimension::D2Array),
            ..Default::default()
        });
        self.faces = Ok(device.create_bind_group(&wgpu::BindGroupDescriptor {
            label: Some("panorama faces"),
            layout: &self.face_layout,
            entries: &[
                wgpu::BindGroupEntry { binding: 2, resource: wgpu::BindingResource::TextureView(&view) },
                wgpu::BindGroupEntry { binding: 3, resource: wgpu::BindingResource::Sampler(&self.nearest) },
            ],
        }));
        self.rendered = None;
        log::info!(target: "rustvulkan", "panorama faces loaded: {locations:?}");
    }

    /// Encodes the cube and blur passes for this frame. No-op without faces, or
    /// when the timer hasn't moved since the last render (the copy still holds it).
    pub fn render(&mut self, queue: &wgpu::Queue, encoder: &mut wgpu::CommandEncoder, params: Params) {
        let Ok(faces) = &self.faces else {
            return;
        };
        if self.rendered == Some(params.timer) {
            return;
        }
        self.rendered = Some(params.timer);
        queue.write_buffer(&self.uniforms, 0, bytemuck::bytes_of(&uniforms(params)));
        let quad = |q: usize| (q * 6) as u32;
        {
            let mut pass = self.pass(encoder, wgpu::LoadOp::Clear(wgpu::Color::BLACK), "panorama cube");
            pass.set_vertex_buffer(0, self.vertices.slice(..));
            pass.set_index_buffer(self.indices.slice(..), wgpu::IndexFormat::Uint32);
            pass.set_bind_group(0, faces, &[]);
            pass.set_bind_group(1, &self.uniform_group, &[]);
            // Pass-major geometry keeps vanilla's pass order: the first pass
            // (all six faces) writes alpha, the other 63 only colour.
            pass.set_pipeline(&self.cube_first);
            pass.draw_indexed(quad(0)..quad(6), 0, 0..1);
            pass.set_pipeline(&self.cube_rest);
            pass.draw_indexed(quad(6)..quad(CUBE_QUADS), 0, 0..1);
        }
        for i in 0..7 {
            encoder.copy_texture_to_texture(self.target.as_image_copy(), self.copy.as_image_copy(), self.copy.size());
            if i == 6 {
                break;
            }
            let mut pass = self.pass(encoder, wgpu::LoadOp::Load, "panorama blur");
            pass.set_vertex_buffer(0, self.vertices.slice(..));
            pass.set_index_buffer(self.indices.slice(..), wgpu::IndexFormat::Uint32);
            pass.set_pipeline(&self.blur);
            pass.set_bind_group(0, &self.copy_group, &[]);
            pass.set_bind_group(1, &self.uniform_group, &[]);
            pass.draw_indexed(quad(CUBE_QUADS)..quad(QUADS), 0, 0..1);
        }
    }

    fn pass<'e>(&self, encoder: &'e mut wgpu::CommandEncoder, load: wgpu::LoadOp<wgpu::Color>, label: &str)
        -> wgpu::RenderPass<'e> {
        encoder.begin_render_pass(&wgpu::RenderPassDescriptor {
            label: Some(label),
            color_attachments: &[Some(wgpu::RenderPassColorAttachment {
                view: &self.target_view,
                depth_slice: None,
                resolve_target: None,
                ops: wgpu::Operations { load, store: wgpu::StoreOp::Store },
            })],
            ..Default::default()
        })
    }
}

fn bind_group(device: &wgpu::Device, layout: &wgpu::BindGroupLayout, view: &wgpu::TextureView, sampler: &wgpu::Sampler)
    -> wgpu::BindGroup {
    device.create_bind_group(&wgpu::BindGroupDescriptor {
        label: Some("panorama"),
        layout,
        entries: &[
            wgpu::BindGroupEntry { binding: 0, resource: wgpu::BindingResource::TextureView(view) },
            wgpu::BindGroupEntry { binding: 1, resource: wgpu::BindingResource::Sampler(sampler) },
        ],
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    const P: Params = Params { timer: 1234.5, width: 427.0, height: 240.0 };

    #[test]
    fn gpu_composition_matches_vanillas_matrix_chain() {
        // Vanilla: P * base * T(jitter) * Rx(pitch) * Ry(yaw) * face, applied per corner.
        let v = vertices();
        let u = uniforms(P);
        let projection = target_clip() * glu_perspective(120.0, 1.0, 0.05, 10.0);
        let base = rotate(180.0, Vec3::X) * rotate(90.0, Vec3::Z);
        let pitch = (P.timer / 400.0).sin() * 25.0 + 20.0;
        let yaw = -P.timer * 0.1;
        let face = rotate(90.0, Vec3::Y);
        for j in [0usize, 9, 63] {
            let dx = ((j % 8) as f32 / 8.0 - 0.5) / 64.0;
            let dy = ((j / 8) as f32 / 8.0 - 0.5) / 64.0;
            let matrix = projection * base * Mat4::from_translation(Vec3::new(dx, dy, 0.0))
                * rotate(pitch, Vec3::X) * rotate(yaw, Vec3::Y) * face;
            let vertex = &v[(j * 6 + 1) * 4 + 2]; // pass j, face 1, corner (1, 1, 1)
            assert_eq!(vertex.layer, 1.0);
            let expected = matrix * Vec4::new(1.0, 1.0, 1.0, 1.0);
            assert!((clip(vertex, &u) - expected).abs().max_element() < 1e-4, "pass {j}");
        }
    }

    #[test]
    fn geometry_counts_and_pass_alphas_match_vanilla() {
        let v = vertices();
        assert_eq!(v.len(), QUADS * 4);
        // Face 0, pass 0 is opaque; pass 1 alpha 127/255; pass 63 alpha 3/255.
        // Pass 0 (all six faces) is opaque; pass 1 alpha 127/255; pass 63 alpha 3/255.
        assert!(v[..6 * 4].iter().all(|v| v.alpha == 1.0));
        assert_eq!(v[6 * 4].alpha, 127.0 / 255.0);
        assert_eq!(v[63 * 6 * 4].alpha, 3.0 / 255.0);
        assert_eq!((0..6).map(|k| v[k * 4].layer).collect::<Vec<_>>(), [0.0, 1.0, 2.0, 3.0, 4.0, 5.0]);
        // Blur quads: alphas 1, 1/2, 1/3 with u offsets -1/256, 0, +1/256.
        let blur = &v[CUBE_QUADS * 4..];
        assert_eq!([blur[0].alpha, blur[4].alpha, blur[8].alpha], [1.0, 0.5, 1.0 / 3.0]);
        assert_eq!([blur[0].uv[0], blur[4].uv[0], blur[8].uv[0]], [-1.0 / 256.0, 0.0, 1.0 / 256.0]);
        let u = uniforms(P);
        assert!(v.iter().all(|v| clip(v, &u).is_finite()));
    }

    #[test]
    fn cube_faces_cover_the_view_in_front_of_the_camera() {
        // The camera sits inside the cube: across all faces of the first pass,
        // some vertices must project in front (w > 0) and in depth range.
        let v = vertices();
        let u = uniforms(P);
        let visible = v[..6 * 4].iter()
            .map(|v| clip(v, &u))
            .filter(|c| c.w > 0.0 && (0.0..=c.w).contains(&c.z))
            .count();
        assert!(visible > 0);
    }

    #[test]
    fn mismatched_faces_resample_to_the_first_faces_size() {
        // 2x1 red|blue scaled to 4x2: each source texel covers a 2x2 block.
        let image = Image { width: 2, height: 1, rgba: vec![255, 0, 0, 255, 0, 0, 255, 255] };
        let out = crate::atlas::resample_nearest(&image, 4, 2);
        assert_eq!(out.len(), 4 * 2 * 4);
        for row in out.chunks_exact(16) {
            assert_eq!(&row[..8], &[255, 0, 0, 255, 255, 0, 0, 255]);
            assert_eq!(&row[8..], &[0, 0, 255, 255, 0, 0, 255, 255]);
        }
    }

    #[test]
    fn face_locations_map_to_asset_paths() {
        assert_eq!(resource_path("minecraft:textures/gui/title/background/panorama_0.png"),
            "assets/minecraft/textures/gui/title/background/panorama_0.png");
        assert_eq!(resource_path("mymod:textures/menu/sky_3.png"), "assets/mymod/textures/menu/sky_3.png");
        assert_eq!(resource_path("textures/x.png"), "assets/minecraft/textures/x.png");
    }

    #[test]
    fn final_quad_uses_vanilla_crop_and_state_validates() {
        let list = final_quad(7, P);
        assert_eq!((list.mode, list.vertices, list.stride), (7, 4, 48));
        let f = |i: usize| f32::from_le_bytes(list.bytes[i * 4..i * 4 + 4].try_into().unwrap());
        let crop = 120.0 / 427.0;
        // First vertex (0, h) samples (0.5 - h*crop/256, 0.5 + w*crop/256).
        assert_eq!((f(0), f(1)), (0.0, 240.0));
        assert!((f(3) - (0.5 - 240.0 * crop / 256.0)).abs() < 1e-6);
        assert!((f(4) - (0.5 + 427.0 * crop / 256.0)).abs() < 1e-6);
        let mut draw = Draw { mesh: 7, framebuffer: [854, 480], viewport: [0, 0, 854, 480], ..Draw::default() };
        final_state(&mut draw);
        assert!(draw.valid(), "{draw:?}");
        assert!(!Params { width: 0.0, ..P }.valid());
    }
}
