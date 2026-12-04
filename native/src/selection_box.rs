//! Crosshair block selection outline: Java sends the block's expanded selection
//! AABB each frame (`RenderGlobal.drawSelectionBox`); the draw is a dedicated
//! pass rendering the unit wire cube with *fat* lines — each edge becomes a quad
//! extruded ±1 px perpendicular to its projected direction, reproducing vanilla's
//! `glLineWidth(2)` coverage (wgpu `LineList` would only ever give 1 px).
//!
//! State parity with `drawSelectionBox`: black 0.4 alpha, blend
//! SRC_ALPHA/ONE_MINUS_SRC_ALPHA (alpha ONE/ZERO), depth test on, depth write off.

use glam::{DVec3, Mat4, Quat, Vec3};

use crate::{FrameCamera, entity_state};

/// World-space `getSelectedBoundingBox(pos).grow(0.002)` bounds.
#[derive(Clone, Copy, Debug)]
pub struct SelectionBox {
    pub min: DVec3,
    pub max: DVec3,
}

impl SelectionBox {
    pub fn valid(self) -> bool {
        self.min.is_finite() && self.max.is_finite()
            && (self.max - self.min).as_vec3().cmpgt(Vec3::ZERO).all()
            && (self.max - self.min).max_element() < 1024.0
    }

    /// Same modelview convention as captured list calls: `view * model`.
    fn modelview(self, camera: FrameCamera) -> Option<Mat4> {
        if !self.valid() {
            return None;
        }
        let origin = (self.min - camera.eye).as_vec3();
        let size = (self.max - self.min).as_vec3();
        let matrix = camera.view * Mat4::from_scale_rotation_translation(size, Quat::IDENTITY, origin);
        matrix.is_finite().then_some(matrix)
    }
}

/// One endpoint of an edge quad: `other` is the edge's far endpoint so the vertex
/// stage can compute the screen-space direction and extrude `side` ±1 px across
/// the line (plus 1 px past the endpoint, so corner joins overlap).
#[repr(C)]
#[derive(Clone, Copy, bytemuck::Pod, bytemuck::Zeroable)]
struct FatVertex {
    pos: [f32; 3],
    other: [f32; 3],
    side: f32,
}

// Member order matters for the uniform layout: vec4 (16-aligned) before vec2,
// and the trailing pad rounds the struct to the WGSL size of 160.
#[repr(C)]
#[derive(Clone, Copy, bytemuck::Pod, bytemuck::Zeroable)]
struct Uniforms {
    modelview: [[f32; 4]; 4],
    projection: [[f32; 4]; 4],
    color: [f32; 4],
    viewport: [f32; 2],
    pad: [f32; 2],
}

const CORNERS: [[f32; 3]; 8] = [
    [0.0, 0.0, 0.0], [1.0, 0.0, 0.0], [0.0, 0.0, 1.0], [1.0, 0.0, 1.0],
    [0.0, 1.0, 0.0], [1.0, 1.0, 0.0], [0.0, 1.0, 1.0], [1.0, 1.0, 1.0],
];
const EDGES: [[usize; 2]; 12] = [
    [0, 1], [1, 3], [3, 2], [2, 0], // bottom loop
    [4, 5], [5, 7], [7, 6], [6, 4], // top loop
    [0, 4], [1, 5], [3, 7], [2, 6], // verticals
];

/// (vertices, indices): 4 verts + 2 triangles per edge, both triangles sharing
/// the edge's endpoints so every vertex knows the line direction.
fn build_mesh() -> (Vec<FatVertex>, Vec<u32>) {
    let mut vertices = Vec::with_capacity(EDGES.len() * 4);
    let mut indices = Vec::with_capacity(EDGES.len() * 6);
    for [a, b] in EDGES {
        let base = vertices.len() as u32;
        // The B-side vertices compute `unit` in the B→A direction, which flips
        // the perpendicular's sign — so their `side` values swap to keep both
        // pairs extruding the same way (otherwise the quad twists, not fills).
        for (pos, other, side) in [(a, b, 1.0), (a, b, -1.0), (b, a, -1.0), (b, a, 1.0)] {
            vertices.push(FatVertex { pos: CORNERS[pos], other: CORNERS[other], side });
        }
        indices.extend([base, base + 1, base + 2, base + 2, base + 1, base + 3]);
    }
    (vertices, indices)
}

/// The fat-line draw: one pipeline over the static cube mesh, uniform per box.
pub struct Renderer {
    pipeline: wgpu::RenderPipeline,
    vertices: wgpu::Buffer,
    indices: wgpu::Buffer,
    count: u32,
    uniforms: wgpu::Buffer,
    bind_group: wgpu::BindGroup,
}

impl Renderer {
    pub fn new(device: &wgpu::Device, color: wgpu::TextureFormat, depth: wgpu::TextureFormat) -> Self {
        let shader = device.create_shader_module(wgpu::include_wgsl!("selection_box.wgsl"));
        let layout = device.create_bind_group_layout(&wgpu::BindGroupLayoutDescriptor {
            label: Some("selection box"),
            entries: &[wgpu::BindGroupLayoutEntry {
                binding: 0,
                visibility: wgpu::ShaderStages::VERTEX_FRAGMENT,
                ty: wgpu::BindingType::Buffer {
                    ty: wgpu::BufferBindingType::Uniform,
                    has_dynamic_offset: false,
                    min_binding_size: wgpu::BufferSize::new(size_of::<Uniforms>() as u64),
                },
                count: None,
            }],
        });
        let pipeline_layout = device.create_pipeline_layout(&wgpu::PipelineLayoutDescriptor {
            label: Some("selection box"),
            bind_group_layouts: &[Some(&layout)],
            ..Default::default()
        });
        let pipeline = device.create_render_pipeline(&wgpu::RenderPipelineDescriptor {
            label: Some("selection box"),
            layout: Some(&pipeline_layout),
            vertex: wgpu::VertexState {
                module: &shader,
                entry_point: Some("vs_main"),
                compilation_options: Default::default(),
                buffers: &[Some(wgpu::VertexBufferLayout {
                    array_stride: size_of::<FatVertex>() as u64,
                    step_mode: wgpu::VertexStepMode::Vertex,
                    attributes: &wgpu::vertex_attr_array![0 => Float32x3, 1 => Float32x3, 2 => Float32],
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
        let (vertices, indices) = build_mesh();
        let make = |label: &str, bytes: &[u8], usage| {
            wgpu::util::DeviceExt::create_buffer_init(device, &wgpu::util::BufferInitDescriptor {
                label: Some(label), contents: bytes, usage,
            })
        };
        let vertices = make("selection box vertices", bytemuck::cast_slice(&vertices), wgpu::BufferUsages::VERTEX);
        let count = indices.len() as u32;
        let indices = make("selection box indices", bytemuck::cast_slice(&indices), wgpu::BufferUsages::INDEX);
        let uniforms = make("selection box uniforms", &vec![0; size_of::<Uniforms>()], wgpu::BufferUsages::UNIFORM | wgpu::BufferUsages::COPY_DST);
        let bind_group = device.create_bind_group(&wgpu::BindGroupDescriptor {
            label: Some("selection box"),
            layout: &layout,
            entries: &[wgpu::BindGroupEntry { binding: 0, resource: uniforms.as_entire_binding() }],
        });
        Self { pipeline, vertices, indices, count, uniforms, bind_group }
    }

    /// Draws the box inside the entity pass (after entities, before translucency —
    /// `drawSelectionBox` runs between renderEntities and the translucent layer).
    /// `projection` must be the same `projection * rebase` the entity pass uses.
    pub fn draw(&self, pass: &mut wgpu::RenderPass, queue: &wgpu::Queue, selection: SelectionBox,
            camera: FrameCamera, projection: Mat4, viewport: [u32; 2]) {
        let Some(modelview) = selection.modelview(camera) else { return };
        let uniforms = Uniforms {
            modelview: modelview.to_cols_array_2d(),
            projection: projection.to_cols_array_2d(),
            color: [0.0, 0.0, 0.0, 0.4],
            viewport: [viewport[0] as f32, viewport[1] as f32],
            pad: [0.0; 2],
        };
        queue.write_buffer(&self.uniforms, 0, bytemuck::bytes_of(&uniforms));
        pass.set_pipeline(&self.pipeline);
        pass.set_bind_group(0, &self.bind_group, &[]);
        pass.set_vertex_buffer(0, self.vertices.slice(..));
        pass.set_index_buffer(self.indices.slice(..), wgpu::IndexFormat::Uint32);
        pass.draw_indexed(0..self.count, 0, 0..1);
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn mesh_covers_all_twelve_edges_as_quads() {
        let (vertices, indices) = build_mesh();
        assert_eq!(vertices.len(), 48);
        assert_eq!(indices.len(), 72);
        // Every vertex pair (pos, other) is one cube edge, every index a quad tri.
        assert!(vertices.iter().all(|v| v.side.abs() == 1.0));
        assert!(indices.iter().all(|&i| (i as usize) < vertices.len()));
    }

    #[test]
    fn modelview_places_the_box() {
        let selection = SelectionBox {
            min: DVec3::new(30_000_000.25, 65.5, -30_000_000.75),
            max: DVec3::new(30_000_001.25, 66.5, -30_000_000.75 + 1.0),
        };
        let camera = FrameCamera::from_angles(selection.min, 180.0, 0.0);
        let matrix = selection.modelview(camera).unwrap();
        assert!(matrix.transform_point3(Vec3::ZERO).length() < 1e-5);
        assert!((matrix.transform_point3(Vec3::ONE) - Vec3::new(1.0, 1.0, 1.0)).length() < 1e-5);
    }
}
