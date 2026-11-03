//! Draws the game's captured entity rendering: compiled model-part display lists (`GlList`)
//! replayed with the GL state recorded per call (`ListCall`). Vertices are transformed by the
//! recorded modelview (world to eye, camera at the origin, the same frame our projection uses),
//! coloured by the recorded current colour, the lightmap at the recorded coordinates and
//! vanilla's `RenderHelper.enableStandardItemLighting` (two directional lights, ambient 0.4).
//! Textures are white until the GL-texture feed exists.

use std::collections::HashMap;

use glam::Mat4;

use crate::{GlList, ListCall};

const SLOT: u64 = 256;
const MAX_CALLS: usize = 1024;

const SHADER: &str = r#"
struct Draw {
    clip: mat4x4<f32>,
    // modelview, for normals (rotation part)
    eye: mat4x4<f32>,
    color: vec4<f32>,
    // xy = lightmap coords (0..240), z = textured
    lm: vec4<f32>,
}
@group(0) @binding(0) var<uniform> d: Draw;
@group(0) @binding(1) var lightmap: texture_2d<f32>;
@group(0) @binding(2) var lightmap_sampler: sampler;
@group(0) @binding(3) var tex: texture_2d<f32>;
@group(0) @binding(4) var tex_sampler: sampler;

struct VOut {
    @builtin(position) clip: vec4<f32>,
    @location(0) uv: vec2<f32>,
    @location(1) shade: f32,
}

@vertex
fn vs_main(@location(0) pos: vec3<f32>, @location(1) uv: vec2<f32>, @location(2) normal: vec3<f32>) -> VOut {
    var out: VOut;
    out.clip = d.clip * vec4<f32>(pos, 1.0);
    out.uv = uv;
    // RenderHelper.enableStandardItemLighting: lights along (0.2, 1, -0.7) and (-0.2, 1, 0.7)
    // (normalised), diffuse 0.6 each, ambient 0.4, in the camera's frame.
    let n = normalize((d.eye * vec4<f32>(normal, 0.0)).xyz);
    let l0 = normalize(vec3<f32>(0.2, 1.0, -0.7));
    let l1 = normalize(vec3<f32>(-0.2, 1.0, 0.7));
    out.shade = min(0.4 + 0.6 * max(dot(n, l0), 0.0) + 0.6 * max(dot(n, l1), 0.0), 1.0);
    return out;
}

@fragment
fn fs_main(in: VOut) -> @location(0) vec4<f32> {
    let lit = textureSample(lightmap, lightmap_sampler, (d.lm.xy + 8.0) / 256.0).rgb;
    var c = d.color;
    if d.lm.z > 0.5 {
        c = c * textureSample(tex, tex_sampler, in.uv);
    }
    if c.a <= 0.1 {
        discard;
    }
    return vec4<f32>(c.rgb * in.shade * lit, c.a);
}
"#;

#[repr(C)]
#[derive(Clone, Copy, bytemuck::Pod, bytemuck::Zeroable)]
struct Vertex {
    pos: [f32; 3],
    uv: [f32; 2],
    normal: [f32; 3],
}

#[repr(C)]
#[derive(Clone, Copy, bytemuck::Pod, bytemuck::Zeroable)]
struct DrawUniform {
    clip: [[f32; 4]; 4],
    eye: [[f32; 4]; 4],
    color: [f32; 4],
    lm: [f32; 4],
}

struct GpuList {
    vertices: wgpu::Buffer,
    indices: wgpu::Buffer,
    count: u32,
}

pub struct EntityRenderer {
    /// [0]: CCW front faces; [1]: CW, for modelviews with a negative determinant (vanilla
    /// mirrors living entities with scale(-1, -1, 1), which flips the winding).
    pipelines: [wgpu::RenderPipeline; 2],
    uniforms: wgpu::Buffer,
    bind_group: wgpu::BindGroup,
    lists: HashMap<u32, GpuList>,
    /// Calls prepared for this frame: (list id, uniform slot, mirrored).
    draws: Vec<(u32, u32, bool)>,
}

impl EntityRenderer {
    pub fn new(
        device: &wgpu::Device,
        queue: &wgpu::Queue,
        color: wgpu::TextureFormat,
        depth: wgpu::TextureFormat,
        lightmap: &wgpu::TextureView,
        lightmap_sampler: &wgpu::Sampler,
    ) -> Self {
        let shader = device.create_shader_module(wgpu::ShaderModuleDescriptor {
            label: Some("entities"),
            source: wgpu::ShaderSource::Wgsl(SHADER.into()),
        });
        let texture = |binding: u32| wgpu::BindGroupLayoutEntry {
            binding,
            visibility: wgpu::ShaderStages::FRAGMENT,
            ty: wgpu::BindingType::Texture {
                sample_type: wgpu::TextureSampleType::Float { filterable: true },
                view_dimension: wgpu::TextureViewDimension::D2,
                multisampled: false,
            },
            count: None,
        };
        let sampler = |binding: u32| wgpu::BindGroupLayoutEntry {
            binding,
            visibility: wgpu::ShaderStages::FRAGMENT,
            ty: wgpu::BindingType::Sampler(wgpu::SamplerBindingType::Filtering),
            count: None,
        };
        let layout = device.create_bind_group_layout(&wgpu::BindGroupLayoutDescriptor {
            label: Some("entities"),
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
                texture(1),
                sampler(2),
                texture(3),
                sampler(4),
            ],
        });
        let pipeline_layout = device.create_pipeline_layout(&wgpu::PipelineLayoutDescriptor {
            label: Some("entities"),
            bind_group_layouts: &[Some(&layout)],
            immediate_size: 0,
        });
        let make = |front: wgpu::FrontFace| device.create_render_pipeline(&wgpu::RenderPipelineDescriptor {
            label: Some("entities"),
            layout: Some(&pipeline_layout),
            vertex: wgpu::VertexState {
                module: &shader,
                entry_point: Some("vs_main"),
                compilation_options: Default::default(),
                buffers: &[Some(wgpu::VertexBufferLayout {
                    array_stride: size_of::<Vertex>() as u64,
                    step_mode: wgpu::VertexStepMode::Vertex,
                    attributes: &wgpu::vertex_attr_array![0 => Float32x3, 1 => Float32x2, 2 => Float32x3],
                })],
            },
            // Entities render with GL_CULL_FACE on and CCW front faces, like terrain.
            primitive: wgpu::PrimitiveState { cull_mode: Some(wgpu::Face::Back), front_face: front, ..Default::default() },
            depth_stencil: Some(wgpu::DepthStencilState {
                format: depth,
                depth_write_enabled: Some(true),
                depth_compare: Some(wgpu::CompareFunction::GreaterEqual),
                stencil: Default::default(),
                bias: Default::default(),
            }),
            multisample: Default::default(),
            fragment: Some(wgpu::FragmentState {
                module: &shader,
                entry_point: Some("fs_main"),
                compilation_options: Default::default(),
                targets: &[Some(color.into())],
            }),
            multiview_mask: None,
            cache: None,
        });
        let pipelines = [make(wgpu::FrontFace::Ccw), make(wgpu::FrontFace::Cw)];
        let uniforms = device.create_buffer(&wgpu::BufferDescriptor {
            label: Some("entity draws"),
            size: SLOT * MAX_CALLS as u64,
            usage: wgpu::BufferUsages::UNIFORM | wgpu::BufferUsages::COPY_DST,
            mapped_at_creation: false,
        });
        let white_tex = device.create_texture(&wgpu::TextureDescriptor {
            label: Some("white"),
            size: wgpu::Extent3d { width: 1, height: 1, depth_or_array_layers: 1 },
            mip_level_count: 1,
            sample_count: 1,
            dimension: wgpu::TextureDimension::D2,
            format: wgpu::TextureFormat::Rgba8Unorm,
            usage: wgpu::TextureUsages::TEXTURE_BINDING | wgpu::TextureUsages::COPY_DST,
            view_formats: &[],
        });
        queue.write_texture(
            white_tex.as_image_copy(),
            &[255; 4],
            wgpu::TexelCopyBufferLayout { offset: 0, bytes_per_row: Some(4), rows_per_image: Some(1) },
            wgpu::Extent3d { width: 1, height: 1, depth_or_array_layers: 1 },
        );
        let white = white_tex.create_view(&Default::default());
        let tex_sampler = device.create_sampler(&wgpu::SamplerDescriptor { label: Some("entity texture"), ..Default::default() });
        let bind_group = bind_group(device, &layout, &uniforms, lightmap, lightmap_sampler, &white, &tex_sampler);
        Self { pipelines, uniforms, bind_group, lists: HashMap::new(), draws: Vec::new() }
    }

    /// Uploads newly seen lists and writes this frame's per-call uniforms.
    pub fn prepare(&mut self, device: &wgpu::Device, queue: &wgpu::Queue, lists: &HashMap<u32, GlList>, calls: &[ListCall], projection: Mat4) {
        for (id, list) in lists {
            if !self.lists.contains_key(id)
                && let Some(gpu) = upload_list(device, list)
            {
                self.lists.insert(*id, gpu);
            }
        }
        self.draws.clear();
        let mut uniforms = Vec::with_capacity(calls.len().min(MAX_CALLS) * SLOT as usize);
        for call in calls.iter().take(MAX_CALLS) {
            if !self.lists.contains_key(&call.list) {
                continue;
            }
            let modelview = Mat4::from_cols_array(&call.modelview);
            let u = DrawUniform {
                clip: (projection * modelview).to_cols_array_2d(),
                eye: modelview.to_cols_array_2d(),
                color: call.color,
                lm: [call.lightmap[0], call.lightmap[1], 0.0, 0.0],
            };
            let slot = (uniforms.len() / SLOT as usize) as u32;
            uniforms.extend_from_slice(bytemuck::bytes_of(&u));
            uniforms.resize((slot as usize + 1) * SLOT as usize, 0);
            let mirrored = glam::Mat3::from_mat4(modelview).determinant() < 0.0;
            self.draws.push((call.list, slot, mirrored));
        }
        if !uniforms.is_empty() {
            queue.write_buffer(&self.uniforms, 0, &uniforms);
        }
    }

    pub fn draw(&self, pass: &mut wgpu::RenderPass) {
        if self.draws.is_empty() {
            return;
        }
        for &(list, slot, mirrored) in &self.draws {
            let Some(gpu) = self.lists.get(&list) else {
                continue;
            };
            pass.set_pipeline(&self.pipelines[usize::from(mirrored)]);
            pass.set_bind_group(0, &self.bind_group, &[slot * SLOT as u32]);
            pass.set_vertex_buffer(0, gpu.vertices.slice(..));
            pass.set_index_buffer(gpu.indices.slice(..), wgpu::IndexFormat::Uint32);
            pass.draw_indexed(0..gpu.count, 0, 0..1);
        }
    }

}

fn bind_group(
    device: &wgpu::Device,
    layout: &wgpu::BindGroupLayout,
    uniforms: &wgpu::Buffer,
    lightmap: &wgpu::TextureView,
    lightmap_sampler: &wgpu::Sampler,
    texture: &wgpu::TextureView,
    sampler: &wgpu::Sampler,
) -> wgpu::BindGroup {
    device.create_bind_group(&wgpu::BindGroupDescriptor {
        label: Some("entities"),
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
            wgpu::BindGroupEntry { binding: 1, resource: wgpu::BindingResource::TextureView(lightmap) },
            wgpu::BindGroupEntry { binding: 2, resource: wgpu::BindingResource::Sampler(lightmap_sampler) },
            wgpu::BindGroupEntry { binding: 3, resource: wgpu::BindingResource::TextureView(texture) },
            wgpu::BindGroupEntry { binding: 4, resource: wgpu::BindingResource::Sampler(sampler) },
        ],
    })
}

/// Reads a captured list's vertices (position, first UV set, normal) and builds a triangle
/// list from its GL draw mode (quads or triangles).
fn decode_list(list: &GlList) -> Option<(Vec<Vertex>, Vec<u32>)> {
    let read_f32 = |b: &[u8]| f32::from_le_bytes([b[0], b[1], b[2], b[3]]);
    let find = |usage: u32, index: usize| list.elements.iter().filter(|e| e.usage == usage).nth(index).copied();
    let pos = find(0, 0)?;
    let uv = find(3, 0);
    let normal = find(1, 0);
    let stride = list.stride as usize;
    if stride == 0 || list.bytes.len() < list.vertices as usize * stride {
        return None;
    }
    let vertices: Vec<Vertex> = (0..list.vertices as usize)
        .map(|v| {
            let at = |e: crate::GlElement| &list.bytes[v * stride + e.offset as usize..];
            let p = at(pos);
            let (px, py, pz) = (read_f32(p), read_f32(&p[4..]), read_f32(&p[8..]));
            let uv = uv.map_or([0.0; 2], |e| {
                let b = at(e);
                match e.ty {
                    0 => [read_f32(b), read_f32(&b[4..])],
                    _ => [0.0; 2],
                }
            });
            let normal = normal.map_or([0.0, 1.0, 0.0], |e| {
                let b = at(e);
                match e.ty {
                    0 => [read_f32(b), read_f32(&b[4..]), read_f32(&b[8..])],
                    // BYTE normals (ModelRenderer): signed bytes / 127.
                    _ => [b[0] as i8 as f32 / 127.0, b[1] as i8 as f32 / 127.0, b[2] as i8 as f32 / 127.0],
                }
            });
            Vertex { pos: [px, py, pz], uv, normal }
        })
        .collect();
    let indices: Vec<u32> = match list.mode {
        // GL_QUADS
        7 => (0..vertices.len() as u32 / 4).flat_map(|q| [q * 4, q * 4 + 1, q * 4 + 2, q * 4, q * 4 + 2, q * 4 + 3]).collect(),
        // GL_TRIANGLES
        4 => (0..vertices.len() as u32).collect(),
        _ => return None,
    };
    Some((vertices, indices))
}

fn upload_list(device: &wgpu::Device, list: &GlList) -> Option<GpuList> {
    let (vertices, indices) = decode_list(list)?;
    let make = |label: &str, bytes: &[u8], usage: wgpu::BufferUsages| {
        wgpu::util::DeviceExt::create_buffer_init(device, &wgpu::util::BufferInitDescriptor { label: Some(label), contents: bytes, usage })
    };
    Some(GpuList {
        vertices: make("entity list vertices", bytemuck::cast_slice(&vertices), wgpu::BufferUsages::VERTEX),
        indices: make("entity list indices", bytemuck::cast_slice(&indices), wgpu::BufferUsages::INDEX),
        count: indices.len() as u32,
    })
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::GlElement;

    #[test]
    fn decodes_a_position_tex_normal_quad_list() {
        // DefaultVertexFormats.POSITION_TEX_NORMAL: pos 3f @0, uv 2f @12, normal 3b @20, padding 1b.
        let elements = vec![
            GlElement { usage: 0, ty: 0, count: 3, offset: 0 },
            GlElement { usage: 3, ty: 0, count: 2, offset: 12 },
            GlElement { usage: 1, ty: 2, count: 3, offset: 20 },
            GlElement { usage: 6, ty: 2, count: 1, offset: 23 },
        ];
        let mut bytes = Vec::new();
        for i in 0..4 {
            bytes.extend((i as f32).to_le_bytes());
            bytes.extend(0f32.to_le_bytes());
            bytes.extend(1f32.to_le_bytes());
            bytes.extend(0.5f32.to_le_bytes());
            bytes.extend(0.25f32.to_le_bytes());
            bytes.extend([0i8 as u8, 127, 0, 0]);
        }
        let list = GlList { id: 1, mode: 7, vertices: 4, stride: 24, elements, bytes };
        let (v, i) = decode_list(&list).unwrap();
        assert_eq!(v.len(), 4);
        assert_eq!(v[2].pos, [2.0, 0.0, 1.0]);
        assert_eq!(v[2].uv, [0.5, 0.25]);
        assert!((v[2].normal[1] - 1.0).abs() < 1e-6);
        assert_eq!(i, vec![0, 1, 2, 0, 2, 3]);
    }
}
