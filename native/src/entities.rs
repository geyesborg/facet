//! Draws the game's captured entity rendering: compiled model-part display lists (`GlList`)
//! replayed with the GL state recorded per call (`ListCall`). Vertices are transformed by the
//! recorded modelview (world to eye, camera at the origin, the same frame our projection uses),
//! coloured by the recorded current colour, the lightmap at the recorded coordinates and
//! vanilla's `RenderHelper.enableStandardItemLighting` (two directional lights, ambient 0.4).
//! Textures are white until the GL-texture feed exists.

use rustc_hash::{FxHashMap, FxHashSet};
use std::ops::Range;
use std::sync::{Arc, Mutex};

use glam::{IVec3, Mat4};

use crate::{GlList, ListCall};
use crate::entity_textures::{Texture, TextureCache};
use crate::entity_state::{self, PipelineKey};
use crate::terrain_batch::{Allocation, Command, Ranges};

/// Face neighbours for the ±1-section entity occlusion test: a draw is culled
/// only when its origin section *and* every section it could straddle are all
/// unreachable, so models poking across a boundary still draw.
const ENTITY_CULL_FACES: [IVec3; 6] = [IVec3::NEG_X, IVec3::X, IVec3::NEG_Y, IVec3::Y, IVec3::NEG_Z, IVec3::Z];

/// Whether a world-anchored call's draw is occlusion-hidden: its model-origin
/// section is unreachable AND no neighbour is reachable open space the model
/// could straddle into (a drawn occluder wall doesn't save it — nothing shows
/// through). Everything fails safe: non-finite origins, inactive queries,
/// missing metadata and hand calls (camera-space modelview) all stay visible.
fn call_hidden(cam2world: Mat4, modelview: Mat4, flags: u32, occlusion: &crate::occlusion::Cache) -> bool {
    if flags & entity_state::HAND != 0 {
        return false;
    }
    let origin = cam2world * modelview.w_axis;
    let p = origin.truncate() / origin.w;
    if !p.is_finite() {
        return false;
    }
    let section = (p / 16.0).floor().as_ivec3();
    !occlusion.visible(section)
        && ENTITY_CULL_FACES.iter().all(|d| {
            let n = section + *d;
            !(occlusion.visible(n) && occlusion.open(n))
        })
}

/// GL stencil compare → wgpu (0x0200..0x0207 NEVER..ALWAYS).
fn stencil_cmp(v: u32) -> wgpu::CompareFunction {
    match v {
        0x0200 => wgpu::CompareFunction::Never, 0x0201 => wgpu::CompareFunction::Less,
        0x0202 => wgpu::CompareFunction::Equal, 0x0203 => wgpu::CompareFunction::LessEqual,
        0x0204 => wgpu::CompareFunction::Greater, 0x0205 => wgpu::CompareFunction::NotEqual,
        0x0206 => wgpu::CompareFunction::GreaterEqual, _ => wgpu::CompareFunction::Always,
    }
}

/// GL stencil op → wgpu (KEEP=0x1E00, ZERO=0, REPLACE=0x1E01, INCR/DECR,
/// INVERT=0x150A, INCR_WRAP=0x8507, DECR_WRAP=0x8508).
fn stencil_op(v: u32) -> wgpu::StencilOperation {
    match v {
        0x1E01 => wgpu::StencilOperation::Replace, 0x1E02 => wgpu::StencilOperation::IncrementClamp,
        0x1E03 => wgpu::StencilOperation::DecrementClamp, 0x150A => wgpu::StencilOperation::Invert,
        0x8507 => wgpu::StencilOperation::IncrementWrap, 0x8508 => wgpu::StencilOperation::DecrementWrap,
        0 => wgpu::StencilOperation::Zero, _ => wgpu::StencilOperation::Keep,
    }
}

const SHADER: &str = concat!(include_str!("fog.wgsl"), r#"
struct Draw {
    // GL modelview: clip = env.projection * modelview * pos; normals use its
    // inverse-transpose, computed per-vertex for lit draws only.
    modelview: mat4x4<f32>,
    // GL_TEXTURE matrix on the draw's unit (identity unless tag 41 — glint etc.)
    tex_mat: mat4x4<f32>,
    color: vec4<f32>,
    // xy = lightmap coords (0..240), z = textured
    lm: vec4<f32>,
    material: vec4<f32>,
    overlay: vec4<f32>,
    light0: vec4<f32>,
    light1: vec4<f32>,
    // glPolygonOffset factor, units (fs_main_offset only)
    polygon: vec4<f32>,
}
struct Environment {
    // This frame's projection inverse: recovers eye space from fresh clip
    // coordinates, independent of the pose cache's re-based modelviews.
    inverse_projection: mat4x4<f32>,
    // This frame's projection: clip = projection * rebase * modelview * pos.
    projection: mat4x4<f32>,
    // Captured camera -> this frame's camera; positions only, normals and
    // lights stay in the captured eye space.
    rebase: mat4x4<f32>,
    fog: FogState,
}
struct Draws { items: array<Draw> }
@group(0) @binding(0) var<storage, read> draws: Draws;
@group(0) @binding(1) var lightmap: texture_2d<f32>;
@group(0) @binding(2) var lightmap_sampler: sampler;
@group(0) @binding(3) var<uniform> env: Environment;
@group(1) @binding(0) var tex: texture_2d<f32>;
@group(1) @binding(1) var tex_sampler: sampler;

struct VOut {
    @builtin(position) @invariant clip: vec4<f32>,
    @location(0) uv: vec2<f32>,
    @location(2) color: vec4<f32>,
    @location(3) @interpolate(flat) lightmap: vec3<f32>,
    @location(4) fog_distance: f32,
    @location(5) @interpolate(flat) instance: u32,
}

@vertex
fn vs_main(@builtin(instance_index) instance: u32, @location(0) pos: vec3<f32>, @location(1) uv: vec2<f32>, @location(2) normal: vec3<f32>,
    @location(3) color: vec4<f32>, @location(4) has_color: f32, @location(5) vlm: vec2<f32>, @location(6) has_lm: f32) -> VOut {
    let d = draws.items[instance];
    var out: VOut;
    out.instance = instance;
    out.clip = env.projection * env.rebase * d.modelview * vec4<f32>(pos, 1.0);
    out.uv = (d.tex_mat * vec4<f32>(uv, 0.0, 1.0)).xy;
    out.color = select(d.color, color, has_color > 0.5);
    let lm = select(d.lm.xy, vlm, has_lm > 0.5);
    out.lightmap = textureSampleLevel(lightmap, lightmap_sampler, (lm + 8.0) / 256.0, 0.0).rgb;
    // RenderHelper.enableStandardItemLighting: lights along (0.2, 1, -0.7) and (-0.2, 1, 0.7)
    // (normalised), diffuse 0.6 each, ambient 0.4, in the camera's frame.
    // GL COLOR_MATERIAL: ambient+diffuse multiply the vertex/current colour and the
    // resulting primary RGB is clamped per-vertex BEFORE the texture modulates —
    // so clamp(colour * shade), never clamp(shade) then multiply.
    var shade = 1.0;
    if d.material.x >= 0.5 {
        // Inverse-transpose of the modelview's rotation: cofactor columns / det.
        let m = mat3x3<f32>(d.modelview[0].xyz, d.modelview[1].xyz, d.modelview[2].xyz);
        let c0 = cross(m[1], m[2]);
        let c1 = cross(m[2], m[0]);
        let c2 = cross(m[0], m[1]);
        let nm = mat3x3<f32>(c0 / dot(m[0], c0), c1 / dot(m[0], c0), c2 / dot(m[0], c0));
        let n = normalize(nm * normal);
        let l0 = d.light0.xyz;
        let l1 = d.light1.xyz;
        shade = 0.4 + 0.6 * max(dot(n, l0), 0.0) + 0.6 * max(dot(n, l1), 0.0);
    }
    out.color = vec4<f32>(clamp(out.color.rgb * shade, vec3<f32>(0.0), vec3<f32>(1.0)), clamp(out.color.a, 0.0, 1.0));
    out.fog_distance = 0.0;
    if d.material.w > 0.5 && env.fog.params.x > 0.0 {
        let eye = env.inverse_projection * out.clip;
        out.fog_distance = fog_distance(env.fog, eye.xyz / eye.w);
    }
    return out;
}

fn shade(in: VOut) -> vec4<f32> {
    let d = draws.items[in.instance];
    // Overlay draws (hurt/death/team tint) use GL's INTERPOLATE env combine on
    // the lightmap unit, replacing its own texture reference — but vanilla's
    // unit 2 then MODULATEs the result by the texture bound on the lightmap
    // unit, so the lightmap still applies.
    let lit = in.lightmap;
    var c = in.color;
    if d.lm.z > 0.5 {
        c = c * textureSample(tex, tex_sampler, in.uv);
    }
    var keep = true;
    switch u32(d.material.y) {
        case 0u: { keep = false; }
        case 1u: { keep = c.a < d.material.z; }
        case 2u: { keep = c.a == d.material.z; }
        case 3u: { keep = c.a <= d.material.z; }
        case 4u: { keep = c.a > d.material.z; }
        case 5u: { keep = c.a != d.material.z; }
        case 6u: { keep = c.a >= d.material.z; }
        default: {}
    }
    if !keep {
        discard;
    }
    let shaded = mix(c.rgb, d.overlay.rgb, d.overlay.a);
    var out = vec4<f32>(shaded * lit, c.a);
    if d.material.w > 0.5 {
        out = apply_fog(env.fog, out, in.fog_distance);
    }
    return out;
}

struct FOut { @location(0) color: vec4<f32> }
struct FOutDepth { @location(0) color: vec4<f32>, @builtin(frag_depth) depth: f32 }

@fragment
fn fs_main(in: VOut) -> FOut {
    return FOut(shade(in));
}

// glPolygonOffset: offset = factor * maxDepthSlope + units * r. Positive GL
// offsets push fragments away; our depth is reversed (larger = closer), so the
// captured offset is subtracted. r is larger than GL's 2^-24 step because our
// captured vertices take a different float path than the baked chunk, so the
// coplanar gap is wider — the captured factor/units stay proportional.
@fragment
fn fs_main_offset(in: VOut) -> FOutDepth {
    let d = draws.items[in.instance];
    let offset = d.polygon.x * fwidth(in.clip.z) + d.polygon.y * 3e-5;
    return FOutDepth(shade(in), in.clip.z - offset);
}
"#);

#[repr(C)]
#[derive(Clone, Copy, bytemuck::Pod, bytemuck::Zeroable)]
pub(crate) struct Vertex {
    pos: [f32; 3],
    uv: [f32; 2],
    normal: [f32; 3],
    color: [f32; 4],
    has_color: f32,
    // uv index 1 (wire usage 259) — the per-vertex lightmap FastTESR batches and
    // modded buffers carry; 0/0 + has_lm=0 falls back to the call's uniform lm.
    lm: [f32; 2],
    has_lm: f32,
}

#[repr(C)]
#[derive(Clone, Copy, PartialEq, bytemuck::Pod, bytemuck::Zeroable)]
struct Environment {
    inverse_projection: [[f32; 4]; 4],
    projection: [[f32; 4]; 4],
    rebase: [[f32; 4]; 4],
    fog: crate::fog::Fog,
}

impl Default for Environment {
    fn default() -> Self {
        Self {
            inverse_projection: Mat4::IDENTITY.to_cols_array_2d(),
            projection: Mat4::IDENTITY.to_cols_array_2d(),
            rebase: Mat4::IDENTITY.to_cols_array_2d(),
            fog: crate::fog::Fog::disabled(),
        }
    }
}

#[repr(C)]
#[derive(Clone, Copy, bytemuck::Pod, bytemuck::Zeroable)]
struct DrawUniform {
    modelview: [[f32; 4]; 4],
    tex_mat: [[f32; 4]; 4],
    color: [f32; 4],
    lm: [f32; 4],
    material: [f32; 4],
    overlay: [f32; 4],
    light0: [f32; 4],
    light1: [f32; 4],
    /// glPolygonOffset(factor, units); only used by the fs_main_offset entry.
    polygon: [f32; 4],
}

struct GpuList {
    /// Vertex range start in the shared arena: the draw's base_vertex.
    base_vertex: i32,
    /// One (topology, absolute index range in the shared index buffer) run per
    /// topology in draw order.
    segments: Vec<(u8, Range<u32>)>,
    /// Arena leases keeping this list's ranges alive; taken for in-place updates.
    vertex_lease: Option<Allocation>,
    index_lease: Option<Allocation>,
}

/// Shared vertex/index arenas for all retained meshes: buffers bind once per
/// pass and each draw addresses its own range, instead of every mesh carrying
/// (and rebinding) a pair of dedicated buffers. `vertex_stride` covers the
/// mesh's vertex format (entities and GUI differ).
pub(crate) struct MeshArena {
    pub(crate) vertices: wgpu::Buffer,
    pub(crate) indices: wgpu::Buffer,
    vertex_space: Arc<Mutex<Ranges>>,
    index_space: Arc<Mutex<Ranges>>,
    vertex_limit: u32,
    index_limit: u32,
    pub(crate) vertex_stride: u64,
    pub(crate) growths: u64,
}

const INITIAL_ARENA_VERTICES: u32 = 8192;
const INITIAL_ARENA_INDICES: u32 = 32768;
const MAX_ARENA_BUFFER_BYTES: u64 = 256 * 1024 * 1024;
pub(crate) const MAX_INDIRECT_COMMANDS: usize = 65_536;

/// One maximal run of consecutive same-state segments: replayed as a single
/// multi_draw_indexed_indirect. State is stored resolved so replay does no
/// lookups; runs split wherever any of it changes.
struct IndirectRun {
    commands: Range<u32>,
    pipeline: wgpu::RenderPipeline,
    texture: wgpu::BindGroup,
    scissor: Option<[i32; 4]>,
    blend: wgpu::Color,
    stencil_ref: Option<u32>,
}

/// Per-mode indirect command list and its runs, rebuilt in `prepare`: the draw
/// passes replay runs (one API call per run) instead of one per segment.
#[derive(Default)]
struct Indirect {
    buffer: Option<wgpu::Buffer>,
    capacity: usize,
    normal: Vec<IndirectRun>,
    outline: Vec<IndirectRun>,
    hand: Vec<IndirectRun>,
    /// False when unsupported or the command list overflows the cap: draw falls
    /// back to per-segment draw_indexed calls.
    ready: bool,
    uploads: u64,
}

impl MeshArena {
    pub(crate) fn new(device: &wgpu::Device, vertex_stride: u64) -> Self {
        let limits = device.limits();
        Self {
            vertices: arena_buffer(device, "mesh vertex arena",
                u64::from(INITIAL_ARENA_VERTICES) * vertex_stride, wgpu::BufferUsages::VERTEX),
            indices: arena_buffer(device, "mesh index arena",
                u64::from(INITIAL_ARENA_INDICES) * 4, wgpu::BufferUsages::INDEX),
            vertex_space: Arc::new(Mutex::new(Ranges::default())),
            index_space: Arc::new(Mutex::new(Ranges::default())),
            vertex_limit: (limits.max_buffer_size.min(MAX_ARENA_BUFFER_BYTES) / vertex_stride) as u32,
            index_limit: (limits.max_buffer_size.min(MAX_ARENA_BUFFER_BYTES) / 4) as u32,
            vertex_stride,
            growths: 0,
        }
    }

    pub(crate) fn lease_vertices(&mut self, device: &wgpu::Device, queue: &wgpu::Queue, count: u32, previous: Option<Allocation>) -> Option<Allocation> {
        let lease = Allocation::reserve(&self.vertex_space, count, self.vertex_limit, previous)?;
        self.growths += u64::from(arena_grow(device, queue, &mut self.vertices,
            u64::from(crate::lock(&self.vertex_space).end()) * self.vertex_stride,
            u64::from(self.vertex_limit) * self.vertex_stride));
        Some(lease)
    }

    pub(crate) fn lease_indices(&mut self, device: &wgpu::Device, queue: &wgpu::Queue, count: u32, previous: Option<Allocation>) -> Option<Allocation> {
        let lease = Allocation::reserve(&self.index_space, count, self.index_limit, previous)?;
        self.growths += u64::from(arena_grow(device, queue, &mut self.indices,
            u64::from(crate::lock(&self.index_space).end()) * 4, u64::from(self.index_limit) * 4));
        Some(lease)
    }
}

fn arena_buffer(device: &wgpu::Device, label: &str, size: u64, usage: wgpu::BufferUsages) -> wgpu::Buffer {
    device.create_buffer(&wgpu::BufferDescriptor {
        label: Some(label), size,
        usage: usage | wgpu::BufferUsages::COPY_DST | wgpu::BufferUsages::COPY_SRC,
        mapped_at_creation: false,
    })
}

/// Striped multiplicative hash input. A single FNV chain serializes every
/// multiply; four lanes let the CPU overlap them while the final fold still
/// depends on every value and the input length.
struct KeyMixer {
    lanes: [u64; 4],
    count: usize,
}

impl KeyMixer {
    fn new() -> Self {
        Self { lanes: [0xcbf29ce484222325, 0x9e3779b97f4a7c15, 0xbf58476d1ce4e5b9, 0x94d049bb133111eb], count: 0 }
    }

    fn mix(&mut self, value: u64) {
        let lane = &mut self.lanes[self.count & 3];
        *lane = (*lane ^ value).wrapping_mul(0x100000001b3);
        self.count += 1;
    }

    fn finish(self) -> u64 {
        let mut key = 0xcbf29ce484222325u64;
        for lane in self.lanes {
            key = (key ^ lane.rotate_left(17)).wrapping_mul(0x100000001b3);
        }
        key ^ self.count as u64
    }
}

/// Grows `current` past `needed` bytes, preserving live data through a copy
/// submitted before any subsequent queue writes. Returns whether it replaced.
fn arena_grow(device: &wgpu::Device, queue: &wgpu::Queue, current: &mut wgpu::Buffer, needed: u64, limit: u64) -> bool {
    if needed <= current.size() {
        return false;
    }
    let rounded = needed.checked_next_power_of_two().unwrap_or(limit).min(limit);
    let capacity = if rounded >= limit - limit / 4 { limit } else { rounded };
    let replacement = device.create_buffer(&wgpu::BufferDescriptor {
        label: Some("entity arena"), size: capacity, usage: current.usage(), mapped_at_creation: false,
    });
    let mut encoder = device.create_command_encoder(&wgpu::CommandEncoderDescriptor { label: Some("entity arena growth") });
    encoder.copy_buffer_to_buffer(current, 0, &replacement, 0, current.size());
    queue.submit([encoder.finish()]);
    *current = replacement;
    true
}

#[derive(Clone, Copy, PartialEq, Default)]
pub struct FrameKey {
    pub snapshot: Option<u64>,
    pub projection: Mat4,
    /// Captured camera to this frame's camera (identity when they agree).
    pub rebase: Mat4,
    /// Framebuffer size — needed to flip GL's bottom-left scissor origin.
    pub viewport: [u32; 2],
}

pub struct EntityRenderer {
    lighting_view: Mat4,
    /// GL keeps CCW faces after the whole modelview (vanilla's scale(-1, -1, 1) on living
    /// entities is a 180-degree turn, determinant +1, not a mirror). [0]: CCW front for
    /// modelviews with a positive determinant, [1]: CW front for true mirrors (negative).
    /// (DrawState key, topology class: 0 triangles, 1 lines, 2 points).
    pipelines: FxHashMap<(PipelineKey, u8), wgpu::RenderPipeline>,
    /// Off-thread compiles for unseen (key, topo) variants.
    pipe_jobs: crate::pipe_cache::PipeCompiler<(PipelineKey, u8)>,
    stencil_jobs: crate::pipe_cache::PipeCompiler<(PipelineKey, [u32; 14])>,
    shader: wgpu::ShaderModule,
    pipeline_layout: wgpu::PipelineLayout,
    color_format: wgpu::TextureFormat,
    depth_format: wgpu::TextureFormat,
    uniforms: wgpu::Buffer,
    uniform_bytes: Vec<u8>,
    prepared: Option<(FrameKey, Mat4, u64)>,
    preparations: u64,
    preparation_reuses: u64,
    occlusion_culled: u64,
    uniform_upload_bytes: u64,
    stride: u64,
    uniform_layout: wgpu::BindGroupLayout,
    lightmap: wgpu::TextureView,
    lightmap_sampler: wgpu::Sampler,
    bind_group: wgpu::BindGroup,
    /// Frame-level fog/projection shared by all entity draws (binding 3).
    environment: wgpu::Buffer,
    uploaded_environment: Environment,
    /// First-person hand pass: its own projection, no rebase or fog.
    hand_environment: wgpu::Buffer,
    uploaded_hand_environment: Environment,
    hand_bind_group: wgpu::BindGroup,
    texture_layout: wgpu::BindGroupLayout,
    white: wgpu::BindGroup,
    block_atlas: Option<wgpu::BindGroup>,
    textures: FxHashMap<u32, GpuTexture>,
    /// GPU-produced textures under native-reserved handles (the panorama's
    /// blurred copy): sampled like any texture, never part of the CPU cache.
    external: FxHashMap<u32, wgpu::TextureView>,
    texture_groups: FxHashMap<(u32, u32), wgpu::BindGroup>,
    draw_textures: Vec<(u32, u32)>,
    draw_states: Vec<PipelineKey>,
    blend_colors: Vec<wgpu::Color>,
    lists: FxHashMap<u32, GpuList>,
    /// Lists whose geometry was reset since the last prepare (dynamic meshes).
    dirty_lists: FxHashSet<u32>,
    /// Calls prepared for this frame: (list id, uniform slot, mirrored).
    /// (list, uniform slot, mirrored winding, outline-mask draw).
    /// Mode: 0 world, 1 outline mask, 2 first-person hand.
    draws: Vec<(u32, u32, bool, u8)>,
    /// GL scissor box per call (bottom-left origin), None when GL_SCISSOR_TEST
    /// was off — parallel to `draws`.
    scissors: Vec<Option<[i32; 4]>>,
    /// GL stencil state per call (front/back func+ops packed), parallel to `draws`.
    stencils: Vec<Option<[u32; 14]>>,
    /// Pipelines for stencil calls: DrawState key + the stencil block.
    stencil_pipelines: FxHashMap<(PipelineKey, [u32; 14]), wgpu::RenderPipeline>,
    /// Framebuffer size for the frame currently being prepared.
    frame_viewport: [u32; 2],
    /// Shared vertex/index buffers for every list: bound once per pass.
    arena: MeshArena,
    /// Same-state draw runs over an indirect command buffer, when the adapter
    /// allows multi-draw (the renderer only requests FEATURES when it does).
    indirect_supported: bool,
    indirect: Indirect,
    /// Content key of the inputs `build_indirect` last saw: identical draws,
    /// list ranges and texture bindings skip the rebuild and the upload.
    indirect_key: Option<u64>,
    /// Bumped whenever a texture bind group is created, dropped or replaced.
    texture_version: u64,
    /// Bumped whenever `textures` gains or loses an entry — the atlas handle's
    /// view identity can then differ from the terrain pass's last bind.
    upload_version: u64,
}

/// Shared texture/sampler bind-group-layout entries (also used by weather).
pub(crate) fn texture_layout_entry(binding: u32) -> wgpu::BindGroupLayoutEntry {
    wgpu::BindGroupLayoutEntry {
        binding,
        visibility: wgpu::ShaderStages::VERTEX_FRAGMENT,
        ty: wgpu::BindingType::Texture {
            sample_type: wgpu::TextureSampleType::Float { filterable: true },
            view_dimension: wgpu::TextureViewDimension::D2,
            multisampled: false,
        },
        count: None,
    }
}

pub(crate) fn sampler_layout_entry(binding: u32) -> wgpu::BindGroupLayoutEntry {
    wgpu::BindGroupLayoutEntry {
        binding,
        visibility: wgpu::ShaderStages::VERTEX_FRAGMENT,
        ty: wgpu::BindingType::Sampler(wgpu::SamplerBindingType::Filtering),
        count: None,
    }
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
        let texture = texture_layout_entry;
        let sampler = sampler_layout_entry;
        let layout = device.create_bind_group_layout(&wgpu::BindGroupLayoutDescriptor {
            label: Some("entities"),
            entries: &[
                wgpu::BindGroupLayoutEntry {
                    binding: 0,
                    visibility: wgpu::ShaderStages::VERTEX_FRAGMENT,
                    ty: wgpu::BindingType::Buffer {
                        ty: wgpu::BufferBindingType::Storage { read_only: true },
                        has_dynamic_offset: false,
                        min_binding_size: None,
                    },
                    count: None,
                },
                texture(1),
                sampler(2),
                wgpu::BindGroupLayoutEntry {
                    binding: 3,
                    visibility: wgpu::ShaderStages::VERTEX_FRAGMENT,
                    ty: wgpu::BindingType::Buffer {
                        ty: wgpu::BufferBindingType::Uniform,
                        has_dynamic_offset: false,
                        min_binding_size: wgpu::BufferSize::new(size_of::<Environment>() as u64),
                    },
                    count: None,
                },
            ],
        });
        let texture_layout = device.create_bind_group_layout(&wgpu::BindGroupLayoutDescriptor {
            label: Some("entity textures"),
            entries: &[texture(0), sampler(1)],
        });
        let pipeline_layout = device.create_pipeline_layout(&wgpu::PipelineLayoutDescriptor {
            label: Some("entities"),
            bind_group_layouts: &[Some(&layout), Some(&texture_layout)],
            immediate_size: 0,
        });
        let stride = size_of::<DrawUniform>() as u64;
        let uniforms = device.create_buffer(&wgpu::BufferDescriptor {
            label: Some("entity draws"),
            size: stride * 1024,
            usage: wgpu::BufferUsages::STORAGE | wgpu::BufferUsages::COPY_DST,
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
        let tex_sampler = device.create_sampler(&crate::entity_textures::sampler(0));
        let white = texture_bind_group(device, &texture_layout, &white, &tex_sampler);
        let environment = device.create_buffer(&wgpu::BufferDescriptor {
            label: Some("entity environment"),
            size: size_of::<Environment>() as u64,
            usage: wgpu::BufferUsages::UNIFORM | wgpu::BufferUsages::COPY_DST,
            mapped_at_creation: false,
        });
        queue.write_buffer(&environment, 0, bytemuck::bytes_of(&Environment::default()));
        let bind_group = bind_group(device, &layout, &uniforms, lightmap, lightmap_sampler, &environment);
        let hand_environment = device.create_buffer(&wgpu::BufferDescriptor {
            label: Some("entity hand environment"),
            size: size_of::<Environment>() as u64,
            usage: wgpu::BufferUsages::UNIFORM | wgpu::BufferUsages::COPY_DST,
            mapped_at_creation: false,
        });
        queue.write_buffer(&hand_environment, 0, bytemuck::bytes_of(&Environment::default()));
        let hand_bind_group = self::bind_group(device, &layout, &uniforms, lightmap, lightmap_sampler, &hand_environment);
        let arena = MeshArena::new(device, size_of::<Vertex>() as u64);
        let lists = FxHashMap::default();
        Self {
            lighting_view: Mat4::IDENTITY,
            pipelines: FxHashMap::default(), pipe_jobs: crate::pipe_cache::PipeCompiler::new(device, "rv-entity-pipes"),
            stencil_jobs: crate::pipe_cache::PipeCompiler::new(device, "rv-entity-stencil"),
            shader, pipeline_layout, color_format: color, depth_format: depth,
            uniforms, uniform_bytes: Vec::new(),
            prepared: None, preparations: 0, preparation_reuses: 0, occlusion_culled: 0,
            uniform_upload_bytes: 0,
            stride, uniform_layout: layout,
            lightmap: lightmap.clone(), lightmap_sampler: lightmap_sampler.clone(),
            bind_group, environment, uploaded_environment: Environment::default(),
            hand_environment, uploaded_hand_environment: Environment::default(), hand_bind_group,
            texture_layout, white, block_atlas: None, texture_groups: FxHashMap::default(),
            textures: FxHashMap::default(), draw_textures: Vec::new(), draw_states: Vec::new(), blend_colors: Vec::new(),
            // The generated lightmap answers the reserved stage handle from Java
            // (GUI draws on the lightmap unit); the view stays valid across uploads.
            external: FxHashMap::from_iter([(crate::lightmap::TEXTURE_ID, lightmap.clone())]),
            lists, dirty_lists: FxHashSet::default(), draws: Vec::new(),
            scissors: Vec::new(), stencils: Vec::new(),
            stencil_pipelines: FxHashMap::default(), frame_viewport: [0, 0], arena,
            indirect_supported: device.features().contains(crate::terrain_batch::FEATURES),
            indirect: Indirect::default(), indirect_key: None, texture_version: 0, upload_version: 0,
        }
    }

    /// Frame-level fog state: writes only on change, so identical fog never
    /// touches the GPU or the pose cache.
    pub fn set_fog(&mut self, queue: &wgpu::Queue, projection: Mat4, fog: crate::fog::Fog) {
        let det = projection.determinant();
        let inverse = if projection.is_finite() && det.is_finite() && det.abs() > 1e-12 {
            projection.inverse()
        } else {
            Mat4::NAN
        };
        let (inverse_projection, fog) = if inverse.is_finite() {
            (inverse, fog)
        } else {
            (Mat4::IDENTITY, crate::fog::Fog::disabled())
        };
        self.write_environment(queue, Environment {
            inverse_projection: inverse_projection.to_cols_array_2d(),
            projection: projection.to_cols_array_2d(),
            fog,
            ..self.uploaded_environment
        });
    }

    fn write_environment(&mut self, queue: &wgpu::Queue, env: Environment) {
        if self.uploaded_environment != env {
            queue.write_buffer(&self.environment, 0, bytemuck::bytes_of(&env));
            self.uploaded_environment = env;
        }
    }

    pub fn set_lighting_view(&mut self, view: Mat4) {
        self.lighting_view = view;
    }

    /// Static: the worker thread calls it with cloned handles.
    fn make_pipeline(device: &wgpu::Device, layout: &wgpu::PipelineLayout, shader: &wgpu::ShaderModule,
            color_format: wgpu::TextureFormat, depth_format: wgpu::TextureFormat, key: PipelineKey,
            stencil: Option<wgpu::StencilState>, topology: wgpu::PrimitiveTopology) -> wgpu::RenderPipeline {
        device.create_render_pipeline(&wgpu::RenderPipelineDescriptor {
            label: Some("entities"),
            layout: Some(layout),
            vertex: wgpu::VertexState {
                module: shader,
                entry_point: Some("vs_main"),
                compilation_options: Default::default(),
                buffers: &[Some(wgpu::VertexBufferLayout {
                    array_stride: size_of::<Vertex>() as u64,
                    step_mode: wgpu::VertexStepMode::Vertex,
                    attributes: &wgpu::vertex_attr_array![0 => Float32x3, 1 => Float32x2, 2 => Float32x3, 3 => Float32x4, 4 => Float32, 5 => Float32x2, 6 => Float32],
                })],
            },
            // Entities render with GL_CULL_FACE on and CCW front faces, like terrain.
            primitive: wgpu::PrimitiveState {
                topology,
                cull_mode: if key.flags & entity_state::CULL == 0 { None } else if key.flags & entity_state::CULL_FRONT != 0 { Some(wgpu::Face::Front) } else { Some(wgpu::Face::Back) },
                front_face: if key.flags & entity_state::FRONT_CW != 0 { wgpu::FrontFace::Cw } else { wgpu::FrontFace::Ccw },
                ..Default::default()
            },
            depth_stencil: Some(wgpu::DepthStencilState {
                format: depth_format,
                depth_write_enabled: Some(key.flags & (entity_state::DEPTH_TEST | entity_state::DEPTH_WRITE) == (entity_state::DEPTH_TEST | entity_state::DEPTH_WRITE)),
                depth_compare: Some(entity_state::depth_compare(key.depth)),
                stencil: stencil.unwrap_or_default(), bias: Default::default(),
            }),
            multisample: Default::default(),
            fragment: Some(wgpu::FragmentState {
                module: shader,
                entry_point: Some(if key.flags & entity_state::POLYGON_OFFSET_ANY != 0 {
                    "fs_main_offset"
                } else {
                    "fs_main"
                }),
                compilation_options: Default::default(),
                targets: &[Some(wgpu::ColorTargetState {
                    format: color_format,
                    blend: (key.flags & entity_state::BLEND != 0).then(|| entity_state::blend_state(key.blend)),
                    write_mask: wgpu::ColorWrites::from_bits_truncate((!key.flags >> 9) & 15),
                })],
            }),
            multiview_mask: None,
            cache: None,
        })
    }

    /// Uploads newly seen lists and writes this frame's per-call uniforms.
    pub fn prepare(&mut self, device: &wgpu::Device, queue: &wgpu::Queue, lists: &FxHashMap<u32, Vec<GlList>>, calls: &[std::rc::Rc<ListCall>], outline: &[std::rc::Rc<ListCall>], projection: Mat4, textures: &TextureCache, occlude: Option<(Mat4, &crate::occlusion::Cache)>) {
        self.prepared = None;
        self.preparations += 1;
        self.pipe_jobs.drain(&mut self.pipelines);
        self.stencil_jobs.drain(&mut self.stencil_pipelines);
        let [light0, light1] = entity_state::standard_lights(self.lighting_view);
        let removed = self.textures.len();
        self.textures.retain(|id, _| textures.ready.contains_key(id));
        self.upload_version += u64::from(self.textures.len() != removed);
        for (id, texture) in &textures.ready {
            if !self.textures.contains_key(id)
                && let Some(bind_group) = upload_texture(device, queue, texture)
            {
                self.textures.insert(*id, bind_group);
                self.upload_version += 1;
            }
        }
        self.lists.retain(|id, _| lists.contains_key(id) || crate::entity_fire::is_mesh(*id));
        let external = &self.external;
        let groups_before = self.texture_groups.len();
        self.texture_groups.retain(|(id, _), _| textures.ready.contains_key(id) || external.contains_key(id));
        self.texture_version += u64::from(self.texture_groups.len() != groups_before);
        // GUI-only geometry has its own vertex format/cache. Keep unreferenced
        // world meshes and their dirty markers until a world call needs them.
        self.dirty_lists.retain(|id| lists.contains_key(id));
        self.draws.clear();
        self.draw_textures.clear();
        self.draw_states.clear();
        self.blend_colors.clear();
        self.scissors.clear();
        self.stencils.clear();
        self.uniform_bytes.clear();
        let Some(capacity) = entity_state::draw_capacity(calls.len() + outline.len(), self.stride, device.limits().max_buffer_size) else {
            log::error!(target: "rustvulkan", "entity draw storage exceeds device limits: {} calls", calls.len());
            return;
        };
        if self.uniforms.size() < capacity {
            self.uniforms = device.create_buffer(&wgpu::BufferDescriptor {
                label: Some("entity draws"), size: capacity,
                usage: wgpu::BufferUsages::STORAGE | wgpu::BufferUsages::COPY_DST, mapped_at_creation: false,
            });
            self.bind_group = bind_group(device, &self.uniform_layout, &self.uniforms, &self.lightmap, &self.lightmap_sampler, &self.environment);
            self.hand_bind_group = bind_group(device, &self.uniform_layout, &self.uniforms, &self.lightmap, &self.lightmap_sampler, &self.hand_environment);
        }
        for call in calls.iter().chain(outline.iter()) {
            if let Some(list) = lists.get(&call.list) {
                if self.dirty_lists.remove(&call.list)
                    && let Some(gpu) = self.lists.get_mut(&call.list)
                    && update_list(device, queue, &mut self.arena, gpu, list).is_none()
                {
                    self.lists.remove(&call.list);
                    continue;
                }
                if !self.lists.contains_key(&call.list)
                    && let Some(gpu) = upload_list(device, queue, &mut self.arena, list)
                {
                    self.lists.insert(call.list, gpu);
                }
            }
            if !self.lists.contains_key(&call.list) {
                continue;
            }
            let modelview = Mat4::from_cols_array(&call.modelview);
            if !modelview.is_finite() || !projection.is_finite() {
                continue;
            }
            let determinant = glam::Mat3::from_mat4(modelview).determinant();
            // Lit draws need an invertible modelview rotation — the shader computes
            // the inverse-transpose; a singular matrix would produce NaN normals.
            if call.state.flags & entity_state::LIGHTING != 0 && (!determinant.is_finite() || determinant == 0.0) {
                continue;
            }
            if call.state.flags & (entity_state::CULL | entity_state::CULL_BOTH) == (entity_state::CULL | entity_state::CULL_BOTH) {
                continue;
            }
            // Draws rooted in sections the camera can't reach (entities, pose
            // parts, TESRs, and the shadow/leash/nameplate calls — all carry a
            // world-anchored modelview) skip the uniform slot, the pipeline and
            // texture ensures, and the GPU draw.
            if let Some((cam2world, occlusion)) = occlude
                && call_hidden(cam2world, modelview, call.state.flags, occlusion)
            {
                self.occlusion_culled += 1;
                continue;
            }
            let key = call.state.key();
            // Pipeline presence is the hot path. Scan the mesh's segments without
            // allocating; only a genuinely new (state, topology) pair collects the
            // missing work and mutates the pipeline compiler.
            let missing_topos = if let Some(gpu) = self.lists.get(&call.list) {
                if gpu.segments.iter().all(|segment| self.pipelines.contains_key(&(key, segment.0))) {
                    Vec::new()
                } else {
                    gpu.segments.iter().map(|segment| segment.0)
                        .filter(|topo| !self.pipelines.contains_key(&(key, *topo))).collect()
                }
            } else if self.pipelines.contains_key(&(key, 0)) { Vec::new() } else { vec![0] };
            for topo in missing_topos {
                let (layout, shader, cf, df) = (self.pipeline_layout.clone(), self.shader.clone(),
                    self.color_format, self.depth_format);
                self.pipe_jobs.ensure(&mut self.pipelines, (key, topo),
                    move |dev| Self::make_pipeline(dev, &layout, &shader, cf, df, key, None, Self::gl_topology(topo)));
            }
            if let Some(s) = call.stencil
                && !self.stencil_pipelines.contains_key(&(key, s))
            {
                let (layout, shader, cf, df) = (self.pipeline_layout.clone(), self.shader.clone(),
                    self.color_format, self.depth_format);
                self.stencil_jobs.ensure(&mut self.stencil_pipelines, (key, s),
                    move |dev| Self::make_pipeline(dev, &layout, &shader, cf, df, key,
                        Some(Self::stencil_state(&s)), wgpu::PrimitiveTopology::TriangleList));
            }
            if let Some(gpu_texture) = self.textures.get(&call.texture)
                && !self.texture_groups.contains_key(&(call.texture, call.sampler))
            {
                let sampler = device.create_sampler(&crate::entity_textures::sampler(call.sampler));
                self.texture_groups.insert((call.texture, call.sampler),
                    texture_bind_group(device, &self.texture_layout, &gpu_texture.view, &sampler));
                self.texture_version += 1;
            }
            // Outline-mask draws render as flat silhouettes: fullbright lightmap
            // in the uniform, the white texture bound at draw time.
            let is_outline = call.state.flags & entity_state::OUTLINE != 0;
            let u = DrawUniform {
                modelview: modelview.to_cols_array_2d(),
                tex_mat: call.tex_matrix.to_cols_array_2d(),
                color: call.color,
                lm: [if is_outline { 240.0 } else { call.lightmap[0] },
                    if is_outline { 240.0 } else { call.lightmap[1] }, if call.texture != 0
                    && (self.textures.contains_key(&call.texture) || call.texture == crate::entity_fire::ATLAS_TEXTURE && self.block_atlas.is_some())
                    { 1.0 } else { 0.0 }, 0.0],
                material: call.state.material(),
                overlay: call.overlay,
                light0,
                light1,
                polygon: [call.state.polygon_offset[0], call.state.polygon_offset[1], 0.0, 0.0],
            };
            let slot = (self.uniform_bytes.len() / self.stride as usize) as u32;
            self.uniform_bytes.extend_from_slice(bytemuck::bytes_of(&u));
            self.uniform_bytes.resize((slot as usize + 1) * self.stride as usize, 0);
            let mirrored = determinant < 0.0;
            let mode = if is_outline { 1 } else if call.state.flags & entity_state::HAND != 0 { 2 } else { 0 };
            self.draws.push((call.list, slot, mirrored, mode));
            self.scissors.push(call.scissor);
            self.stencils.push(call.stencil);
            self.draw_textures.push((call.texture, call.sampler));
            self.draw_states.push(key);
            self.blend_colors.push(call.state.blend_constant());
        }
        if !self.uniform_bytes.is_empty() {
            queue.write_buffer(&self.uniforms, 0, &self.uniform_bytes);
            self.uniform_upload_bytes += self.uniform_bytes.len() as u64;
        }
        self.build_indirect(device, queue);
    }

    /// FNV over everything `collect_runs` reads: the resolved draw tuples and
    /// their parallel state vectors, plus the versions that track mesh-range
    /// and texture-binding mutations. Pipeline maps are insert-only, so their
    /// lengths suffice. A matching key means the rebuilt commands and runs
    /// would be identical to the stored ones.
    fn indirect_input_key(&self) -> u64 {
        let mut key = KeyMixer::new();
        key.mix(self.draws.len() as u64);
        for &(list, slot, mirrored, mode) in &self.draws {
            key.mix(u64::from(list));
            key.mix(u64::from(slot));
            key.mix(u64::from(mirrored) << 2 | u64::from(mode));
            // Commands embed this mesh's arena shape — hash it directly so only
            // changes to a drawn list invalidate, not churn elsewhere.
            match self.lists.get(&list) {
                Some(gpu) => {
                    key.mix(gpu.base_vertex as u32 as u64);
                    for (topo, range) in &gpu.segments {
                        key.mix(u64::from(*topo));
                        key.mix(u64::from(range.start));
                        key.mix(u64::from(range.end));
                    }
                }
                None => key.mix(u64::MAX),
            }
        }
        for scissor in &self.scissors {
            match scissor {
                Some([x, y, w, h]) => {
                    key.mix(1);
                    for v in [*x, *y, *w, *h] {
                        key.mix(v as u32 as u64);
                    }
                }
                None => key.mix(0),
            }
        }
        for stencil in &self.stencils {
            match stencil {
                Some(s) => {
                    key.mix(1);
                    for v in s {
                        key.mix(u64::from(*v));
                    }
                }
                None => key.mix(0),
            }
        }
        for state in &self.draw_states {
            key.mix(u64::from(state.flags));
            key.mix(u64::from(state.depth));
            for v in state.blend {
                key.mix(u64::from(v));
            }
        }
        for &(texture, sampler) in &self.draw_textures {
            key.mix(u64::from(texture));
            key.mix(u64::from(sampler));
        }
        for color in &self.blend_colors {
            for v in [color.r, color.g, color.b, color.a] {
                key.mix(v.to_bits());
            }
        }
        key.mix(self.texture_version);
        key.mix(self.pipelines.len() as u64);
        key.mix(self.stencil_pipelines.len() as u64);
        key.finish()
    }

    /// Rebuilds the indirect command list and its same-state runs from the
    /// resolved draws. Runs split wherever pipeline, texture, scissor, blend or
    /// stencil reference changes; within a run only the per-segment command
    /// (index range, base vertex, uniform slot as first_instance) varies.
    fn build_indirect(&mut self, device: &wgpu::Device, queue: &wgpu::Queue) {
        // Most frames replay the same call list: hashing the run inputs is far
        // cheaper than rebuilding commands and re-uploading the buffer.
        let key = self.indirect_input_key();
        if self.indirect_key == Some(key) {
            return;
        }
        self.indirect_key = Some(key);
        self.indirect.normal.clear();
        self.indirect.outline.clear();
        self.indirect.hand.clear();
        self.indirect.ready = false;
        if !self.indirect_supported {
            return;
        }
        let mut commands = Vec::<Command>::with_capacity(512);
        let mut normal = Vec::new();
        self.collect_runs(0, &mut commands, &mut normal);
        let mut outline = Vec::new();
        self.collect_runs(1, &mut commands, &mut outline);
        let mut hand = Vec::new();
        self.collect_runs(2, &mut commands, &mut hand);
        let max = (device.limits().max_buffer_size / size_of::<Command>() as u64).min(MAX_INDIRECT_COMMANDS as u64) as usize;
        if commands.len() > max {
            return;
        }
        if !commands.is_empty() {
            let indirect = &mut self.indirect;
            if commands.len() > indirect.capacity {
                let capacity = commands.len().next_power_of_two();
                indirect.buffer = Some(device.create_buffer(&wgpu::BufferDescriptor {
                    label: Some("entity indirect commands"),
                    size: capacity as u64 * size_of::<Command>() as u64,
                    usage: wgpu::BufferUsages::INDIRECT | wgpu::BufferUsages::COPY_DST, mapped_at_creation: false,
                }));
                indirect.capacity = capacity;
            }
            queue.write_buffer(indirect.buffer.as_ref().unwrap(), 0, bytemuck::cast_slice(&commands));
            indirect.uploads += 1;
            indirect.ready = true;
            indirect.normal = normal;
            indirect.outline = outline;
            indirect.hand = hand;
        }
    }

    /// Mirrors `draw_mode`'s resolution to collect runs of consecutive segments
    /// sharing pipeline, texture, scissor, blend and stencil state.
    fn collect_runs(&self, mode: u8, commands: &mut Vec<Command>, runs: &mut Vec<IndirectRun>) {
        for (index, &(list, slot, _, draw)) in self.draws.iter().enumerate() {
            if draw != mode {
                continue;
            }
            let Some(gpu) = self.lists.get(&list) else {
                continue;
            };
            let scissor = self.scissors.get(index).copied().flatten();
            let blend = self.blend_colors[index];
            let texture = if mode == 1 || self.draw_textures[index].0 == crate::entity_fire::ATLAS_TEXTURE && self.block_atlas.is_none() {
                Some(&self.white)
            } else if self.draw_textures[index].0 == crate::entity_fire::ATLAS_TEXTURE {
                self.block_atlas.as_ref()
            } else {
                self.texture_groups.get(&self.draw_textures[index])
            };
            let texture = texture.unwrap_or(&self.white);
            let stencil_ref = self.stencils[index].map(|s| s[1]);
            for (topo, range) in &gpu.segments {
                let pipe = if *topo == 0 && self.stencils[index].is_some() {
                    self.stencil_pipelines.get(&(self.draw_states[index], self.stencils[index].unwrap()))
                } else {
                    self.pipelines.get(&(self.draw_states[index], *topo))
                };
                let Some(pipe) = pipe else { continue };
                let same = runs.last().is_some_and(|run: &IndirectRun|
                    run.pipeline == *pipe && run.texture == *texture && run.scissor == scissor
                    && run.blend == blend && run.stencil_ref == stencil_ref);
                if !same {
                    runs.push(IndirectRun {
                        commands: commands.len() as u32..commands.len() as u32,
                        pipeline: pipe.clone(), texture: texture.clone(), scissor, blend, stencil_ref,
                    });
                }
                commands.push(Command {
                    index_count: range.end - range.start, instance_count: 1,
                    first_index: range.start, base_vertex: gpu.base_vertex, first_instance: slot,
                });
                runs.last_mut().unwrap().commands.end += 1;
            }
        }
    }

    #[allow(clippy::too_many_arguments)]
    pub fn prepare_frame(&mut self, device: &wgpu::Device, queue: &wgpu::Queue, lists: &FxHashMap<u32, Vec<GlList>>, calls: &[std::rc::Rc<ListCall>], outline: &[std::rc::Rc<ListCall>], frame: FrameKey, textures: &TextureCache, occlude: Option<(Mat4, &crate::occlusion::Cache)>) -> bool {
        let rebase = if frame.rebase.is_finite() { frame.rebase } else { Mat4::IDENTITY };
        self.write_environment(queue, Environment { rebase: rebase.to_cols_array_2d(), ..self.uploaded_environment });
        // The occlusion fingerprint rides the reuse key: identical frames under
        // a changed traversal must not replay stale visibility decisions.
        let key = (frame, self.lighting_view, occlude.map_or(0, |(_, c)| c.query_fingerprint()));
        if self.prepared == Some(key) {
            self.preparation_reuses += 1;
            return false;
        }
        self.frame_viewport = frame.viewport;
        self.prepare(device, queue, lists, calls, outline, frame.projection, textures, occlude);
        self.prepared = Some(key);
        true
    }

    pub fn diagnostics(&self) -> String {
        format!("entity preparations/reuses {}/{}, occlusion-culled {}, uniform uploads {} KiB, uniform CPU capacity/GPU reserved {}/{} KiB, entity pipelines {} (stencil {}); mesh arena vertex/index {:.1}/{:.1} MiB, growths {}; indirect runs normal/outline/hand {}/{}/{}, hand draws {}, uploads {}",
            self.preparations, self.preparation_reuses, self.occlusion_culled, self.uniform_upload_bytes / 1024,
            self.uniform_bytes.capacity() / 1024, self.uniforms.size() / 1024,
            self.pipelines.len(), self.stencil_pipelines.len(),
            self.arena.vertices.size() as f64 / 1_048_576.0, self.arena.indices.size() as f64 / 1_048_576.0, self.arena.growths,
            self.indirect.normal.len(), self.indirect.outline.len(), self.indirect.hand.len(),
            self.draws.iter().filter(|d| d.3 == 2).count(), self.indirect.uploads)
    }

    pub fn draw(&self, pass: &mut wgpu::RenderPass) {
        self.draw_mode(pass, 0);
    }

    /// Glowing-entity silhouettes into the outline mask: same calls, white
    /// texture bound so fragments write the flat team colour.
    pub fn draw_outline(&self, pass: &mut wgpu::RenderPass) {
        self.draw_mode(pass, 1);
    }

    /// First-person hand after the world, like vanilla's depth-cleared
    /// renderHand: the viewport maps its depth into the nearest 1% of the
    /// reverse-Z range, in front of anything the world can produce
    /// (world depth only exceeds 0.99 within 0.0505 of the eye, inside the
    /// 0.05 near plane), while hand parts still depth-test each other.
    pub fn draw_hand(&self, pass: &mut wgpu::RenderPass) {
        if !self.draws.iter().any(|d| d.3 == 2) {
            return;
        }
        let [w, h] = self.frame_viewport;
        pass.set_viewport(0.0, 0.0, w as f32, h as f32, 0.99, 1.0);
        self.draw_mode(pass, 2);
        pass.set_viewport(0.0, 0.0, w as f32, h as f32, 0.0, 1.0);
    }

    /// The hand pass projection (hand FOV); written only on change.
    pub fn set_hand_projection(&mut self, queue: &wgpu::Queue, projection: Mat4) {
        let inverse = projection.inverse();
        let env = Environment {
            inverse_projection: if inverse.is_finite() { inverse } else { Mat4::IDENTITY }.to_cols_array_2d(),
            projection: projection.to_cols_array_2d(),
            rebase: Mat4::IDENTITY.to_cols_array_2d(),
            fog: crate::fog::Fog::disabled(),
        };
        if self.uploaded_hand_environment != env {
            queue.write_buffer(&self.hand_environment, 0, bytemuck::bytes_of(&env));
            self.uploaded_hand_environment = env;
        }
    }

    fn draw_mode(&self, pass: &mut wgpu::RenderPass, mode: u8) {
        let mut scissor: Option<[i32; 4]> = None;
        // Consecutive calls (one entity's parts) mostly share these: re-set only
        // on change — each set is validated and recorded by wgpu.
        let mut blend: Option<wgpu::Color> = None;
        let mut texture_bound: Option<*const wgpu::BindGroup> = None;
        let mut stencil_ref: Option<u32> = None;
        let mut pipeline_bound: Option<*const wgpu::RenderPipeline> = None;
        // All per-draw state lives in the storage array indexed by instance_index,
        // so group 0 is bound once for the whole frame. All mesh data lives in
        // the shared arena, bound once — draws address their own ranges.
        pass.set_bind_group(0, if mode == 2 { &self.hand_bind_group } else { &self.bind_group }, &[]);
        pass.set_vertex_buffer(0, self.arena.vertices.slice(..));
        pass.set_index_buffer(self.arena.indices.slice(..), wgpu::IndexFormat::Uint32);
        let [w, h] = self.frame_viewport;
        if self.indirect.ready && let Some(commands) = &self.indirect.buffer {
            let runs = match mode { 1 => &self.indirect.outline, 2 => &self.indirect.hand, _ => &self.indirect.normal };
            for run in runs {
                if scissor != run.scissor {
                    scissor = run.scissor;
                    let rect = scissor.unwrap_or([0, 0, w as i32, h as i32]);
                    pass.set_scissor_rect(
                        rect[0].max(0) as u32,
                        (h as i32 - rect[1] - rect[3]).max(0) as u32,
                        rect[2].max(0) as u32,
                        rect[3].max(0) as u32,
                    );
                }
                if blend != Some(run.blend) {
                    blend = Some(run.blend);
                    pass.set_blend_constant(run.blend);
                }
                if texture_bound != Some(&run.texture as *const _) {
                    texture_bound = Some(&run.texture as *const _);
                    pass.set_bind_group(1, &run.texture, &[]);
                }
                if let Some(r) = run.stencil_ref && stencil_ref != Some(r) {
                    stencil_ref = Some(r);
                    pass.set_stencil_reference(r);
                }
                if pipeline_bound != Some(&run.pipeline as *const _) {
                    pipeline_bound = Some(&run.pipeline as *const _);
                    pass.set_pipeline(&run.pipeline);
                }
                pass.multi_draw_indexed_indirect(commands,
                    u64::from(run.commands.start) * size_of::<Command>() as u64,
                    run.commands.end - run.commands.start);
            }
            return;
        }
        for (index, &(list, slot, _, draw)) in self.draws.iter().enumerate() {
            if draw != mode {
                continue;
            }
            let Some(gpu) = self.lists.get(&list) else {
                continue;
            };
            let next = self.scissors.get(index).copied().flatten();
            if next != scissor {
                scissor = next;
                // GL scissor is bottom-left origin; wgpu is top-left.
                let rect = scissor.unwrap_or([0, 0, w as i32, h as i32]);
                pass.set_scissor_rect(
                    rect[0].max(0) as u32,
                    (h as i32 - rect[1] - rect[3]).max(0) as u32,
                    rect[2].max(0) as u32,
                    rect[3].max(0) as u32,
                );
            }
            if blend != Some(self.blend_colors[index]) {
                blend = Some(self.blend_colors[index]);
                pass.set_blend_constant(self.blend_colors[index]);
            }
            let texture = if mode == 1 || self.draw_textures[index].0 == crate::entity_fire::ATLAS_TEXTURE && self.block_atlas.is_none() {
                Some(&self.white)
            } else if self.draw_textures[index].0 == crate::entity_fire::ATLAS_TEXTURE {
                self.block_atlas.as_ref()
            } else {
                self.texture_groups.get(&self.draw_textures[index])
            };
            let texture = texture.unwrap_or(&self.white);
            if texture_bound != Some(texture as *const _) {
                texture_bound = Some(texture as *const _);
                pass.set_bind_group(1, texture, &[]);
            }
            if let Some(s) = self.stencils[index]
                && stencil_ref != Some(s[1])
            {
                stencil_ref = Some(s[1]);
                pass.set_stencil_reference(s[1]);
            }
            for (topo, range) in &gpu.segments {
                let pipe = if *topo == 0 && self.stencils[index].is_some() {
                    self.stencil_pipelines.get(&(self.draw_states[index], self.stencils[index].unwrap()))
                } else {
                    self.pipelines.get(&(self.draw_states[index], *topo))
                };
                let Some(pipe) = pipe else { continue };
                if pipeline_bound != Some(pipe as *const _) {
                    pipeline_bound = Some(pipe as *const _);
                    pass.set_pipeline(pipe);
                }
                pass.draw_indexed(range.clone(), gpu.base_vertex, slot..slot + 1);
            }
        }
    }

    /// A RESET means the list's geometry is replaced on the next frame: keep the
    /// retained buffers and mark the id dirty so `prepare` updates them in place
    /// instead of losing the allocation. An id left without new data retires.
    pub fn invalidate(&mut self, id: u32) {
        self.prepared = None;
        self.dirty_lists.insert(id);
    }

    pub fn invalidate_texture(&mut self, id: u32) {
        self.prepared = None;
        self.textures.remove(&id);
        self.texture_groups.retain(|(texture, _), _| *texture != id);
        self.texture_version += 1;
    }

    pub(crate) fn texture_layout(&self) -> &wgpu::BindGroupLayout {
        &self.texture_layout
    }

    fn stencil_state(s: &[u32; 14]) -> wgpu::StencilState {
        wgpu::StencilState {
            front: wgpu::StencilFaceState {
                compare: stencil_cmp(s[0]), fail_op: stencil_op(s[4]),
                depth_fail_op: stencil_op(s[5]), pass_op: stencil_op(s[6]),
            },
            back: wgpu::StencilFaceState {
                compare: stencil_cmp(s[7]), fail_op: stencil_op(s[11]),
                depth_fail_op: stencil_op(s[12]), pass_op: stencil_op(s[13]),
            },
            read_mask: s[2], write_mask: s[3],
        }
    }

    /// Topology class the mesh decoder attached (0 tris, 1 lines, 2 points).
    fn gl_topology(t: u8) -> wgpu::PrimitiveTopology {
        match t {
            1 => wgpu::PrimitiveTopology::LineList,
            2 => wgpu::PrimitiveTopology::PointList,
            _ => wgpu::PrimitiveTopology::TriangleList,
        }
    }

    /// Ensures a (id, sampler) texture bind group exists — shared with GUI draws.
    pub(crate) fn ensure_texture_binding(&mut self, device: &wgpu::Device, id: u32, sampler: u32) -> bool {
        if id == 0 {
            return true; // explicit disabled stage binds the white fallback
        }
        let Some(view) = self.textures.get(&id).map(|t| &t.view).or_else(|| self.external.get(&id)) else {
            return false;
        };
        if !self.texture_groups.contains_key(&(id, sampler)) {
            let gpu_sampler = device.create_sampler(&crate::entity_textures::sampler(sampler));
            self.texture_groups.insert((id, sampler),
                texture_bind_group(device, &self.texture_layout, view, &gpu_sampler));
            self.texture_version += 1;
        }
        true
    }

    /// Whether texture `id` is uploaded (its CPU pixels are no longer needed).
    pub(crate) fn has_texture(&self, id: u32) -> bool {
        self.textures.contains_key(&id)
    }

    /// The uploaded GPU view of a captured texture handle — for the terrain
    /// pass binding the blocks atlas (layout-stitched or readback) it shares
    /// with entity draws. `None` until `prepare` uploads it.
    pub(crate) fn gpu_texture_view(&self, id: u32) -> Option<&wgpu::TextureView> {
        self.textures.get(&id).map(|t| &t.view)
    }

    /// Bumped whenever a `textures` entry is uploaded or evicted: a changed
    /// value means `gpu_texture_view` results may differ from last frame.
    pub(crate) fn upload_version(&self) -> u64 {
        self.upload_version
    }

    /// Binds a GPU-produced texture under a native-reserved handle.
    pub(crate) fn set_external_texture(&mut self, id: u32, texture: &wgpu::Texture) {
        self.external.insert(id, texture.create_view(&Default::default()));
        self.texture_groups.retain(|(texture, _), _| *texture != id);
        self.texture_version += 1;
    }

    /// Drops a GPU-produced binding (FBO targets retire with their handle).
    pub(crate) fn remove_external_texture(&mut self, id: u32) {
        if self.external.remove(&id).is_some() {
            self.texture_groups.retain(|(texture, _), _| *texture != id);
            self.texture_version += 1;
        }
    }

    pub(crate) fn texture_binding(&self, id: u32, sampler: u32) -> Option<&wgpu::BindGroup> {
        if id == 0 {
            Some(&self.white)
        } else {
            self.texture_groups.get(&(id, sampler))
        }
    }

    /// Patches an already-uploaded texture in place from a committed CPU region:
    /// a straight `write_texture` into the existing image — no re-upload, no
    /// bind-group or bind-layout churn, and the pose cache is left alone.
    /// `cpu` is the same region merged into the CPU copy; mipmapped textures
    /// regenerate their chain from it so lower levels don't go stale.
    pub fn patch_texture(&self, queue: &wgpu::Queue, region: &crate::entity_textures::Region,
            cpu: Option<&crate::entity_textures::Texture>) {
        let Some(gpu) = self.textures.get(&region.id) else {
            return; // next prepare uploads the canonical CPU texture (patch included)
        };
        let extent = gpu.texture.size();
        if !region.fits(extent.width, extent.height) {
            log::error!(target: "rustvulkan",
                "entity texture region {}: {}x{}+{},{} outside {}x{}", region.id,
                region.width, region.height, region.x, region.y, extent.width, extent.height);
            return;
        }
        queue.write_texture(
            wgpu::TexelCopyTextureInfo {
                texture: &gpu.texture,
                mip_level: 0,
                origin: wgpu::Origin3d { x: region.x, y: region.y, z: 0 },
                aspect: wgpu::TextureAspect::All,
            },
            &region.rgba,
            wgpu::TexelCopyBufferLayout {
                offset: 0, bytes_per_row: Some(region.width * 4), rows_per_image: Some(region.height),
            },
            wgpu::Extent3d { width: region.width, height: region.height, depth_or_array_layers: 1 },
        );
        if gpu.texture.mip_level_count() > 1
            && let Some(cpu) = cpu
            && let Some((w, h, rgba)) = cpu.level_image(0)
            && rgba.len() as u64 == u64::from(w) * u64::from(h) * 4
        {
            let tile = crate::atlas::ALIGN;
            let tile_aligned = tile <= w.min(h)
                && region.x.is_multiple_of(tile)
                && region.y.is_multiple_of(tile)
                && region.width.is_multiple_of(tile)
                && region.height.is_multiple_of(tile);
            if tile_aligned {
                // Atlas semantics: chain each covered tile alone — a whole-image
                // downsample bleeds neighbouring sprites into one another.
                for ty in (region.y / tile)..((region.y + region.height) / tile) {
                    for tx in (region.x / tile)..((region.x + region.width) / tile) {
                        let (px, py) = (tx * tile, ty * tile);
                        let mut img = vec![0u8; (tile * tile * 4) as usize];
                        for row in 0..tile {
                            let s = (((py + row) * w + px) * 4) as usize;
                            img[(row * tile * 4) as usize..][..(tile * 4) as usize]
                                .copy_from_slice(&rgba[s..s + (tile * 4) as usize]);
                        }
                        let chain = crate::atlas::mip_chain(&crate::atlas::Image {
                            width: tile, height: tile, rgba: img,
                        }, gpu.texture.mip_level_count() - 1);
                        for (level, mip) in chain.iter().enumerate().skip(1)
                            .take(gpu.texture.mip_level_count() as usize - 1)
                        {
                            queue.write_texture(
                                wgpu::TexelCopyTextureInfo {
                                    texture: &gpu.texture, mip_level: level as u32,
                                    origin: wgpu::Origin3d { x: px >> level, y: py >> level, z: 0 },
                                    aspect: wgpu::TextureAspect::All,
                                },
                                &mip.rgba,
                                wgpu::TexelCopyBufferLayout {
                                    offset: 0, bytes_per_row: Some(mip.width * 4),
                                    rows_per_image: Some(mip.height),
                                },
                                wgpu::Extent3d {
                                    width: mip.width, height: mip.height, depth_or_array_layers: 1,
                                },
                            );
                        }
                    }
                }
                return;
            }
            let chain = crate::atlas::mip_chain(&crate::atlas::Image {
                width: w, height: h, rgba: rgba.to_vec(),
            }, crate::atlas::MIP_LEVELS);
            for (level, mip) in chain.iter().enumerate().skip(1)
                .take(gpu.texture.mip_level_count() as usize - 1)
            {
                queue.write_texture(
                    wgpu::TexelCopyTextureInfo {
                        texture: &gpu.texture, mip_level: level as u32,
                        origin: wgpu::Origin3d::ZERO, aspect: wgpu::TextureAspect::All,
                    },
                    &mip.rgba,
                    wgpu::TexelCopyBufferLayout {
                        offset: 0, bytes_per_row: Some(mip.width * 4),
                        rows_per_image: Some(mip.height),
                    },
                    wgpu::Extent3d { width: mip.width, height: mip.height, depth_or_array_layers: 1 },
                );
            }
        }
    }

    pub fn set_block_atlas(&mut self, device: &wgpu::Device, queue: &wgpu::Queue, view: &wgpu::TextureView, sampler: &wgpu::Sampler, rects: [crate::atlas::Rect; 2]) {
        self.prepared = None;
        self.texture_version += 1;
        self.block_atlas = Some(texture_bind_group(device, &self.texture_layout, view, sampler));
        for mesh in crate::entity_fire::meshes(rects) {
            if let Some(gpu) = upload_list(device, queue, &mut self.arena, std::slice::from_ref(&mesh)) {
                self.lists.insert(mesh.id, gpu);
            }
        }
    }

    /// Bumped whenever a texture bind group is created, dropped or replaced —
    /// the GUI folds this into its replay key, since its indirect runs embed
    /// resolved bind groups.
    pub(crate) fn texture_version(&self) -> u64 {
        self.texture_version
    }

}

fn texture_bind_group(
    device: &wgpu::Device,
    layout: &wgpu::BindGroupLayout,
    texture: &wgpu::TextureView,
    sampler: &wgpu::Sampler,
) -> wgpu::BindGroup {
    device.create_bind_group(&wgpu::BindGroupDescriptor {
        label: Some("entity texture"),
        layout,
        entries: &[
            wgpu::BindGroupEntry { binding: 0, resource: wgpu::BindingResource::TextureView(texture) },
            wgpu::BindGroupEntry { binding: 1, resource: wgpu::BindingResource::Sampler(sampler) },
        ],
    })
}

/// A GPU texture plus its view: the `wgpu::Texture` is kept so CPU-origin region
/// updates can `write_texture` into it in place (no re-upload, no rebind).
struct GpuTexture {
    texture: wgpu::Texture,
    view: wgpu::TextureView,
}

fn upload_texture(device: &wgpu::Device, queue: &wgpu::Queue, image: &Texture) -> Option<GpuTexture> {
    let max_side = device.limits().max_texture_dimension_2d;
    if image.width == 0 || image.height == 0 || image.width > max_side || image.height > max_side
        || image.rgba.len() != image.byte_len()
    {
        return None;
    }
    let size = wgpu::Extent3d { width: image.width, height: image.height, depth_or_array_layers: 1 };
    let captured_levels = crate::entity_textures::levels(image.flags);
    // GL's own mip levels arrive in `rgba` concatenated after level 0 — atlas
    // chains are per-sprite, so using them avoids cross-sprite bleeding that a
    // whole-image downsample produces. The generated chain stays only as the
    // fallback for a mipmapped flag without captured levels.
    let chain = if captured_levels == 1 && image.flags & crate::entity_textures::FLAG_MIPMAP != 0 {
        crate::atlas::mip_chain(&crate::atlas::Image {
            width: image.width, height: image.height, rgba: image.rgba.clone(),
        }, crate::atlas::MIP_LEVELS)
    } else {
        Vec::new()
    };
    let texture = device.create_texture(&wgpu::TextureDescriptor {
        label: Some("entity texture"),
        size,
        mip_level_count: captured_levels.max(chain.len() as u32),
        sample_count: 1,
        dimension: wgpu::TextureDimension::D2,
        format: wgpu::TextureFormat::Rgba8Unorm,
        usage: wgpu::TextureUsages::TEXTURE_BINDING | wgpu::TextureUsages::COPY_DST,
        view_formats: &[],
    });
    for level in 0..captured_levels {
        let Some((w, h, rgba)) = image.level_image(level) else { continue };
        queue.write_texture(
            wgpu::TexelCopyTextureInfo {
                texture: &texture, mip_level: level,
                origin: wgpu::Origin3d::ZERO, aspect: wgpu::TextureAspect::All,
            },
            rgba,
            wgpu::TexelCopyBufferLayout { offset: 0, bytes_per_row: Some(w * 4), rows_per_image: Some(h) },
            wgpu::Extent3d { width: w, height: h, depth_or_array_layers: 1 },
        );
    }
    for (level, mip) in chain.iter().enumerate().skip(1) {
        queue.write_texture(
            wgpu::TexelCopyTextureInfo {
                texture: &texture, mip_level: level as u32,
                origin: wgpu::Origin3d::ZERO, aspect: wgpu::TextureAspect::All,
            },
            &mip.rgba,
            wgpu::TexelCopyBufferLayout {
                offset: 0, bytes_per_row: Some(mip.width * 4), rows_per_image: Some(mip.height),
            },
            wgpu::Extent3d { width: mip.width, height: mip.height, depth_or_array_layers: 1 },
        );
    }
    let view = texture.create_view(&Default::default());
    Some(GpuTexture { texture, view })
}

fn bind_group(
    device: &wgpu::Device,
    layout: &wgpu::BindGroupLayout,
    uniforms: &wgpu::Buffer,
    lightmap: &wgpu::TextureView,
    lightmap_sampler: &wgpu::Sampler,
    environment: &wgpu::Buffer,
) -> wgpu::BindGroup {
    device.create_bind_group(&wgpu::BindGroupDescriptor {
        label: Some("entities"),
        layout,
        entries: &[
            wgpu::BindGroupEntry {
                binding: 0,
                resource: uniforms.as_entire_binding(),
            },
            wgpu::BindGroupEntry { binding: 1, resource: wgpu::BindingResource::TextureView(lightmap) },
            wgpu::BindGroupEntry { binding: 2, resource: wgpu::BindingResource::Sampler(lightmap_sampler) },
            wgpu::BindGroupEntry { binding: 3, resource: environment.as_entire_binding() },
        ],
    })
}

/// Reads a captured list's vertices (position, first UV set, normal) and builds an
/// index list for its GL draw mode, plus the wgpu topology class (0 triangles,
/// 1 lines, 2 points) it needs at draw time.
fn decode_list(list: &GlList) -> Option<(Vec<Vertex>, Vec<u32>, u8)> {
    let read_f32 = |b: &[u8]| f32::from_le_bytes([b[0], b[1], b[2], b[3]]);
    let find = |usage: u32, index: usize| list.elements.iter().filter(|e| e.usage == usage).nth(index).copied();
    let pos = find(0, 0)?;
    let uv = find(3, 0);
    let uv1 = find(3 + 256, 0);
    let normal = find(1, 0);
    let color = find(2, 0);
    let stride = list.stride as usize;
    let fits = |e: crate::GlElement, count: u32, size: u32| {
        e.count >= count && u64::from(e.offset) + u64::from(count * size) <= u64::from(list.stride)
    };
    let type_size = |ty: u32| match ty {
        0 | 5 | 6 => 4,
        1 | 2 => 1,
        3 | 4 => 2,
        _ => 0,
    };
    let valid_count = match list.mode {
        0 => list.vertices > 0,
        1 => list.vertices > 0 && list.vertices.is_multiple_of(2),
        3 | 5 | 6 | 9 => list.vertices >= 3,
        4 => list.vertices > 0 && list.vertices.is_multiple_of(3),
        2 => list.vertices >= 3,
        7 => list.vertices > 0 && list.vertices.is_multiple_of(4),
        8 => list.vertices >= 4 && list.vertices.is_multiple_of(2),
        _ => false,
    };
    if !valid_count || stride == 0 || list.bytes.len() < (list.vertices as usize).checked_mul(stride)?
        || pos.ty != 0 || !fits(pos, 3, 4)
        || uv.is_some_and(|e| e.ty != 0 || !fits(e, 2, 4))
        || uv1.is_some_and(|e| e.ty > 6 || !fits(e, 2, type_size(e.ty)))
        || normal.is_some_and(|e| !matches!(e.ty, 0 | 2) || !fits(e, 3, if e.ty == 0 { 4 } else { 1 }))
        || color.is_some_and(|e| !matches!(e.ty, 0 | 1) || !fits(e, 4, if e.ty == 0 { 4 } else { 1 }))
    {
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
            let rgba = color.map_or([1.0; 4], |e| {
                let b = at(e);
                // GL reads the FLOAT colour raw — the shader clamps the lit
                // primary, so early clamping would be a second source of truth.
                std::array::from_fn(|i| if e.ty == 0 { read_f32(&b[i * 4..]) } else { b[i] as f32 / 255.0 })
            });
            let lm = uv1.map_or([0.0; 2], |e| {
                let b = at(e);
                match e.ty {
                    0 => [read_f32(b), read_f32(&b[4..])],
                    5 => [u32::from_le_bytes(b[..4].try_into().unwrap()) as f32,
                          u32::from_le_bytes(b[4..8].try_into().unwrap()) as f32],
                    6 => [i32::from_le_bytes(b[..4].try_into().unwrap()) as f32,
                          i32::from_le_bytes(b[4..8].try_into().unwrap()) as f32],
                    1 => [b[0] as f32, b[1] as f32],
                    2 => [b[0] as i8 as f32, b[1] as i8 as f32],
                    3 => [u16::from_le_bytes(b[..2].try_into().unwrap()) as f32,
                          u16::from_le_bytes(b[2..4].try_into().unwrap()) as f32],
                    _ => [i16::from_le_bytes(b[..2].try_into().unwrap()) as f32,
                          i16::from_le_bytes(b[2..4].try_into().unwrap()) as f32],
                }
            });
            Vertex { pos: [px, py, pz], uv, normal, color: rgba, has_color: if color.is_some() { 1.0 } else { 0.0 },
                lm, has_lm: if uv1.is_some() { 1.0 } else { 0.0 } }
        })
        .collect();
    if vertices.iter().any(|v| v.pos.iter().chain(&v.uv).chain(&v.normal).chain(&v.color).any(|c| !c.is_finite())) {
        return None;
    }
    let n = vertices.len() as u32;
    // 0 = triangle topology, 1 = lines, 2 = points.
    let (indices, topo): (Vec<u32>, u8) = match list.mode {
        // GL_QUADS
        7 => ((0..n / 4).flat_map(|q| [q * 4, q * 4 + 1, q * 4 + 2, q * 4, q * 4 + 2, q * 4 + 3]).collect(), 0),
        // GL_TRIANGLES
        4 => ((0..n).collect(), 0),
        // GL_TRIANGLE_STRIP — alternate winding per triangle.
        5 => ((0..n.saturating_sub(2))
            .flat_map(|i| if i % 2 == 0 { [i, i + 1, i + 2] } else { [i + 1, i, i + 2] })
            .collect(), 0),
        // GL_TRIANGLE_FAN / GL_POLYGON — every triangle shares vertex 0.
        6 | 9 => ((1..n.saturating_sub(1)).flat_map(|i| [0, i, i + 1]).collect(), 0),
        // GL_QUAD_STRIP — pairs of vertices form quads.
        8 => ((0..n / 2).flat_map(|q| [q * 2, q * 2 + 1, q * 2 + 2, q * 2 + 1, q * 2 + 3, q * 2 + 2]).collect(), 0),
        // GL_LINES / GL_LINE_LOOP / GL_LINE_STRIP
        1 => ((0..n).collect(), 1),
        3 => ((0..n.saturating_sub(1)).flat_map(|i| [i, i + 1]).collect(), 1),
        2 => ((0..n).map(|i| [i, (i + 1) % n]).flatten().collect(), 1),
        // GL_POINTS
        0 => ((0..n).collect(), 2),
        _ => return None,
    };
    Some((vertices, indices, topo))
}

/// A GUI vertex: the 64-byte entity vertex plus two more UV sets and an
/// attribute-presence mask (bit0 normal, bit1 uv0, bit2 uv1, bit3 uv2).
#[repr(C)]
#[derive(Clone, Copy, bytemuck::Pod, bytemuck::Zeroable)]
pub(crate) struct GuiVertex {
    pub base: Vertex,
    pub uv1: [f32; 2],
    pub uv2: [f32; 2],
    pub attribs: u32,
}

pub(crate) const GUI_VERTEX_STRIDE: u32 = 84;

/// Decodes a GUI list (extra UV channels accepted) into 72-byte vertices and
/// the shared triangle indices. `flat` duplicates per-triangle vertices copying
/// the provoking vertex's colour/normal/presence (GL last-vertex provocation).
///
/// The wire `usage` field is `EnumUsage.ordinal() + index * 256`: UV indices 0/1/2
/// arrive as 3/259/515, padding is usage 6, and every other attribute must be
/// index 0. Only the first three texture coordinate sets fit the GUI vertex.
pub(crate) fn decode_gui_list(list: &GlList, flat: bool) -> Option<(Vec<GuiVertex>, Vec<u32>, u8)> {
    let stride = list.stride as usize;
    if stride == 0 || list.vertices == 0 {
        return None;
    }
    let vertex_bytes = (list.vertices as usize).checked_mul(stride)?;
    if list.bytes.len() < vertex_bytes {
        return None;
    }

    let type_size = |ty: u32| match ty {
        0 | 5 | 6 => Some(4u64),
        1 | 2 => Some(1),
        3 | 4 => Some(2),
        _ => None,
    };
    let mut seen = FxHashSet::default();
    let mut uv_seen = [false; 3];
    for e in &list.elements {
        let size = type_size(e.ty)?;
        if e.count == 0 || u64::from(e.offset) + u64::from(e.count) * size > u64::from(list.stride) {
            return None;
        }
        match e.usage {
            // PADDING carries no attribute; its span was validated above.
            6 => {}
            0..=2 => {
                if !seen.insert(e.usage) {
                    return None;
                }
            }
            usage if usage & 0xff == 3 => {
                let index = (usage >> 8) as usize;
                if index >= uv_seen.len() || uv_seen[index] {
                    return None;
                }
                uv_seen[index] = true;
                if e.count != 2 || e.ty > 6 {
                    return None;
                }
            }
            _ => return None,
        }
    }
    let find = |usage: u32| list.elements.iter().find(|e| e.usage == usage).copied();
    let find_uv = |index: usize| find(3 + (index as u32) * 256);
    let uv0 = find_uv(0);
    let uv1 = find_uv(1);
    let uv2 = find_uv(2);
    if find(0).is_some_and(|e| e.ty != 0 || e.count != 3)
        || find(1).is_some_and(|e| !matches!(e.ty, 0 | 2) || e.count != 3)
        || find(2).is_some_and(|e| !matches!(e.ty, 0 | 1) || e.count != 4)
    {
        return None;
    }

    // decode_list handles position/normal/color; UVs are re-read below because
    // GUI needs all three sets and integer UV types it does not model.
    let mut base = list.clone();
    base.elements.retain(|e| e.usage & 0xff != 3);
    let (vertices, indices, topo) = decode_list(&base)?;

    let read_uv = |e: Option<crate::GlElement>, v: usize| -> [f32; 2] {
        let Some(e) = e else { return [0.0; 2] };
        let b = &list.bytes[v * stride + e.offset as usize..];
        match e.ty {
            // FLOAT and the INT/UINT family store u then v.
            0 => [f32::from_le_bytes(b[..4].try_into().unwrap()), f32::from_le_bytes(b[4..8].try_into().unwrap())],
            5 => [u32::from_le_bytes(b[..4].try_into().unwrap()) as f32, u32::from_le_bytes(b[4..8].try_into().unwrap()) as f32],
            6 => [i32::from_le_bytes(b[..4].try_into().unwrap()) as f32, i32::from_le_bytes(b[4..8].try_into().unwrap()) as f32],
            // Wire order: GL binds element component 0 to s, 1 to t.
            // lightmap()/putBrightness4() write [block, sky] directly; tex()'s
            // own [v, u] quirk for these types stays on the wire — replaying
            // it verbatim reproduces GL's literal sampling either way.
            1 => [b[0] as f32, b[1] as f32],
            2 => [b[0] as i8 as f32, b[1] as i8 as f32],
            3 => {
                let u = u16::from_le_bytes(b[..2].try_into().unwrap()) as f32;
                let v = u16::from_le_bytes(b[2..4].try_into().unwrap()) as f32;
                [u, v]
            }
            _ => {
                let u = i16::from_le_bytes(b[..2].try_into().unwrap()) as f32;
                let v = i16::from_le_bytes(b[2..4].try_into().unwrap()) as f32;
                [u, v]
            }
        }
    };
    let normal = find(1);
    let mut out: Vec<GuiVertex> = vertices
        .into_iter()
        .enumerate()
        .map(|(v, mut base)| {
            base.uv = read_uv(uv0, v);
            if normal.is_some_and(|e| e.ty == 2) {
                base.normal = base.normal.map(|n| n.clamp(-1.0, 1.0));
            }
            GuiVertex {
                base,
                uv1: read_uv(uv1, v),
                uv2: read_uv(uv2, v),
                attribs: (normal.is_some() as u32) | (uv0.is_some() as u32) << 1
                    | (uv1.is_some() as u32) << 2 | (uv2.is_some() as u32) << 3,
            }
        })
        .collect();
    if out.iter().any(|v| v.base.uv.iter().chain(&v.uv1).chain(&v.uv2).any(|x| !x.is_finite())) {
        return None;
    }
    if flat {
        // GL last-vertex provocation, per primitive: quads provoke both their
        // triangles with vertex 3; triangles/strips/fans vertex i+2; lines the
        // second vertex; points the vertex itself.
        let width = match topo { 1 => 2, 2 => 1, _ => 3 };
        let provoking = |prim: usize| match topo {
            1 => prim * 2 + 1,
            2 => prim,
            _ => match list.mode {
                7 => prim / 2 * 4 + 3,
                5 => prim + 2,
                _ => prim * 3 + 2,
            },
        };
        let mut flat_v = Vec::with_capacity(indices.len());
        let mut flat_i = Vec::with_capacity(indices.len());
        for (prim, chunk) in indices.chunks(width).enumerate() {
            let pv = out[provoking(prim).min(out.len() - 1)];
            for &i in chunk {
                let mut v = out[i as usize];
                v.base.color = pv.base.color;
                v.base.normal = pv.base.normal;
                v.base.has_color = pv.base.has_color;
                v.attribs = (v.attribs & !1) | (pv.attribs & 1);
                flat_v.push(v);
                flat_i.push(flat_v.len() as u32 - 1);
            }
        }
        return Some((flat_v, flat_i, topo));
    }
    out.shrink_to_fit();
    Some((out, indices, topo))
}

/// Decodes a list's parts into one vertex buffer plus one index segment per
/// consecutive run of the same topology — a mixed-mode list (quads + lines)
/// needs separate pipelines per segment.
fn decode_lists(lists: &[GlList]) -> Option<(Vec<Vertex>, Vec<(u8, Vec<u32>)>)> {
    let mut vertices = Vec::new();
    let mut segments: Vec<(u8, Vec<u32>)> = Vec::new();
    for list in lists {
        let (part_vertices, part_indices, topo) = decode_list(list)?;
        let base = u32::try_from(vertices.len()).ok()?;
        match segments.last_mut() {
            Some((t, seg)) if *t == topo => seg.extend(part_indices.into_iter().map(|i| base + i)),
            _ => {
                let mut seg = Vec::with_capacity(part_indices.len());
                seg.extend(part_indices.into_iter().map(|i| base + i));
                segments.push((topo, seg));
            }
        }
        vertices.extend(part_vertices);
    }
    (!segments.is_empty()).then_some((vertices, segments))
}

/// Lays out decoded segments contiguously inside one index-range lease and
/// writes both arrays into the arena. `None` means the data is invalid or no
/// arena space fits it — the caller drops (or never keeps) the mesh.
/// Returns the draw addressing (base_vertex, per-segment index ranges) and the
/// leases that keep the ranges alive.
pub(crate) fn store_ranges<V: bytemuck::Pod>(
    device: &wgpu::Device, queue: &wgpu::Queue, arena: &mut MeshArena,
    vertices: &[V], segments: &[(u8, Vec<u32>)],
    vertex_lease: Option<Allocation>, index_lease: Option<Allocation>,
) -> Option<(i32, Vec<(u8, Range<u32>)>, Allocation, Allocation)> {
    let vertex_lease = arena.lease_vertices(device, queue, vertices.len() as u32, vertex_lease)?;
    let index_lease = arena.lease_indices(device, queue, segments.iter().map(|(_, i)| i.len() as u32).sum(), index_lease)?;
    queue.write_buffer(&arena.vertices, u64::from(vertex_lease.range().start) * arena.vertex_stride, bytemuck::cast_slice(vertices));
    let mut offset = index_lease.range().start;
    let mut ranges = Vec::with_capacity(segments.len());
    for (topo, indices) in segments {
        let end = offset + indices.len() as u32;
        queue.write_buffer(&arena.indices, u64::from(offset) * 4, bytemuck::cast_slice(indices));
        ranges.push((*topo, offset..end));
        offset = end;
    }
    Some((vertex_lease.range().start as i32, ranges, vertex_lease, index_lease))
}

fn store_list(device: &wgpu::Device, queue: &wgpu::Queue, arena: &mut MeshArena,
    vertices: &[Vertex], segments: &[(u8, Vec<u32>)],
    vertex_lease: Option<Allocation>, index_lease: Option<Allocation>) -> Option<GpuList> {
    let (base_vertex, ranges, vertex_lease, index_lease) =
        store_ranges(device, queue, arena, vertices, segments, vertex_lease, index_lease)?;
    Some(GpuList {
        base_vertex, segments: ranges,
        vertex_lease: Some(vertex_lease), index_lease: Some(index_lease),
    })
}

fn upload_list(device: &wgpu::Device, queue: &wgpu::Queue, arena: &mut MeshArena, lists: &[GlList]) -> Option<GpuList> {
    let (vertices, segments) = decode_lists(lists)?;
    store_list(device, queue, arena, &vertices, &segments, None, None)
}

/// Decodes and replaces a retained list's geometry in place (dynamic meshes such
/// as shadows): ranges that fit are rewritten, oversized ones resize or relocate
/// in the arena. `None` means the new bytes are invalid or exceed arena limits —
/// the caller drops the old mesh rather than keeping stale data.
fn update_list(device: &wgpu::Device, queue: &wgpu::Queue, arena: &mut MeshArena, gpu: &mut GpuList, lists: &[GlList]) -> Option<()> {
    let (vertices, segments) = decode_lists(lists)?;
    *gpu = store_list(device, queue, arena, &vertices, &segments,
        gpu.vertex_lease.take(), gpu.index_lease.take())?;
    Some(())
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::GlElement;

    #[test]
    fn key_mixer_is_deterministic_and_input_sensitive() {
        let build = |values: &[u64]| {
            let mut mixer = KeyMixer::new();
            for &value in values {
                mixer.mix(value);
            }
            mixer.finish()
        };
        let base = build(&[1, 2, 3, 4, 5]);
        assert_eq!(base, build(&[1, 2, 3, 4, 5]));
        assert_ne!(base, build(&[1, 2, 3, 4, 6]));
        assert_ne!(base, build(&[1, 2, 3, 4]));
        assert_ne!(base, build(&[5, 4, 3, 2, 1]));
    }

    #[test]
    fn entity_occlusion_culls_only_fully_hidden_calls() {
        use crate::occlusion::{Cache, Connectivity, Metadata};
        use glam::{DVec3, Vec3};

        let at = |x: f32, y: f32, z: f32| Mat4::from_translation(Vec3::new(x, y, z));
        let eye = Some(DVec3::new(8.5, 8.5, 8.5));
        let target = IVec3::new(0, 0, -2);
        let wall = Metadata { connectivity: Connectivity::CLOSED, ..Default::default() };
        let hidden_call = at(8.0, 8.0, -24.0); // inside section (0,0,-2)

        // Pocket sealed on all six faces: unreachable, and every neighbour is a
        // drawn occluder — nothing straddles into visible space.
        let mut sealed = Cache::default();
        for d in ENTITY_CULL_FACES {
            sealed.set(target + d, wall);
        }
        sealed.set(target, Metadata::default());
        assert!(sealed.prepare(eye, 192.0, true, true));
        assert!(!sealed.visible(target));
        assert!(call_hidden(Mat4::IDENTITY, hidden_call, 0, &sealed));

        // Reachable origin, HAND exemption, inactive query and non-finite
        // origin all stay visible.
        assert!(!call_hidden(Mat4::IDENTITY, at(8.0, 8.0, 8.0), 0, &sealed));
        assert!(!call_hidden(Mat4::IDENTITY, hidden_call, entity_state::HAND, &sealed));
        assert!(!call_hidden(Mat4::IDENTITY, hidden_call, 0, &Cache::default()));
        assert!(!call_hidden(Mat4::IDENTITY, Mat4::from_translation(Vec3::NAN), 0, &sealed));

        // Drop the -X wall: that neighbour becomes reachable open space (the
        // monotone flood reaches it diagonally but can't backtrack into the
        // pocket) — a straddling model could show through the shared face.
        let mut gap = Cache::default();
        for d in ENTITY_CULL_FACES {
            if d != IVec3::NEG_X {
                gap.set(target + d, wall);
            }
        }
        gap.set(target, Metadata::default());
        assert!(gap.prepare(eye, 192.0, true, true));
        assert!(!gap.visible(target), "pocket still unreachable");
        assert!(gap.visible(target + IVec3::NEG_X) && gap.open(target + IVec3::NEG_X));
        assert!(!call_hidden(Mat4::IDENTITY, hidden_call, 0, &gap));

        // An unmeshed neighbour (no metadata) also saves the draw.
        let mut unknown = Cache::default();
        for d in ENTITY_CULL_FACES {
            unknown.set(target + d, wall);
        }
        unknown.remove(target + IVec3::NEG_X);
        unknown.set(target, Metadata::default());
        assert!(unknown.prepare(eye, 192.0, true, true));
        assert!(!unknown.visible(target));
        assert!(!call_hidden(Mat4::IDENTITY, hidden_call, 0, &unknown));
    }

    #[test]
    #[ignore = "run Gradle entityBridgeCheck first"]
    fn shadow_geometry_java_fixture_decodes() {
        let bytes = std::fs::read(concat!(env!("CARGO_MANIFEST_DIR"), "/../build/bridge-check/shadow-geometry.bin")).unwrap();
        let updates = crate::protocol::decode(&bytes).unwrap();
        let [crate::Update::GlListReset(9001), crate::Update::GlList(list)] = updates.as_slice() else {
            panic!("fixture is exactly RESET + one list")
        };
        assert_eq!((list.id, list.mode, list.vertices, list.stride, list.elements.len()), (9001, 7, 4, 36, 4));
        let owned = [list.clone()];
        let (vertices, segments) = decode_lists(&owned).unwrap();
        assert_eq!(vertices.len(), 4);
        assert_eq!(segments[0].1, vec![0, 1, 2, 0, 2, 3]);
        let pos = [[-0.5f32, 0.0, -0.5], [-0.5, 0.0, 0.5], [0.5, 0.0, 0.5], [0.5, 0.0, -0.5]];
        let uv = [[0.0f32, 0.0], [0.0, 1.0], [1.0, 1.0], [1.0, 0.0]];
        for (v, (pos, uv)) in vertices.iter().zip(pos.iter().zip(uv.iter())) {
            assert_eq!(v.pos, *pos);
            assert_eq!(v.uv, *uv);
            assert_eq!(v.normal, [0.0, 1.0, 0.0]);
            assert_eq!(v.color[3], 128.0 / 255.0, "shadow alpha byte preserved");
            assert_eq!(v.has_color, 1.0);
        }
    }


    #[test]
    fn float_vertex_colors_preserve_range_until_lighting_and_absent_colors_keep_current_color() {
        let mut bytes = Vec::new();
        for position in [[0.0f32, 0.0, 0.0], [1.0, 0.0, 0.0], [0.0, 1.0, 0.0]] {
            for value in position.into_iter().chain([-0.25, 1.25, 0.5, 0.75]) {
                bytes.extend(value.to_le_bytes());
            }
        }
        let mut list = GlList { id: 1, mode: 4, vertices: 3, stride: 28, bytes, elements: vec![
            GlElement { usage: 0, ty: 0, count: 3, offset: 0 }, GlElement { usage: 2, ty: 0, count: 4, offset: 12 },
        ] };
        let (vertices, _, _) = decode_list(&list).unwrap();
        assert!(vertices.iter().all(|v| v.color == [-0.25, 1.25, 0.5, 0.75] && v.has_color == 1.0));
        list.bytes[12..16].copy_from_slice(&f32::NAN.to_le_bytes());
        assert!(decode_list(&list).is_none());
        list.elements.pop();
        let (vertices, _, _) = decode_list(&list).unwrap();
        assert!(vertices.iter().all(|v| v.has_color == 0.0));
    }

    /// The lightning bolt's exact wire shape: POSITION_COLOR (float3 + ubyte4,
    /// stride 16) drawn as a GL_TRIANGLE_STRIP — the path that runs untextured
    /// (call texture 0). Strip conversion must alternate winding per triangle
    /// and ubyte colours decode /255 with no UV or normal elements required.
    #[test]
    fn position_color_triangle_strip_decodes() {
        let mut bytes = Vec::new();
        for i in 0..10u8 {
            for value in [i as f32, i as f32 * 16.0, -(i as f32)] {
                bytes.extend(value.to_le_bytes());
            }
            bytes.extend([115, 115, 128, 77]); // vanilla bolt colour 0.45,0.45,0.5,0.3
        }
        let list = GlList { id: 7, mode: 5, vertices: 10, stride: 16, bytes,
            elements: vec![
                GlElement { usage: 0, ty: 0, count: 3, offset: 0 },
                GlElement { usage: 2, ty: 1, count: 4, offset: 12 },
            ] };
        let (vertices, indices, topo) = decode_list(&list).unwrap();
        assert_eq!(topo, 0);
        assert_eq!(vertices.len(), 10);
        assert_eq!(indices.len(), 8 * 3, "10-vertex strip -> 8 triangles");
        // Even triangles keep winding; odd triangles swap the first two indices.
        for (tri, expect) in [[0u32, 1, 2], [2, 1, 3], [2, 3, 4], [4, 3, 5]]
            .iter().enumerate() {
            assert_eq!(&indices[tri * 3..tri * 3 + 3], expect);
        }
        let v = &vertices[3];
        assert_eq!(v.pos, [3.0, 48.0, -3.0]);
        assert_eq!(v.uv, [0.0; 2]);
        assert_eq!(v.normal, [0.0, 1.0, 0.0]);
        assert!((v.color[0] - 115.0 / 255.0).abs() < 1e-6 && (v.color[3] - 77.0 / 255.0).abs() < 1e-6);
        assert_eq!(v.has_color, 1.0);
    }

    #[test]
    #[ignore = "requires a GPU adapter"]
    fn gpu_overlay_and_shared_atlas_updates_preserve_alpha() {
        let instance = wgpu::Instance::new(wgpu::InstanceDescriptor {
            backends: crate::test_backends(), ..wgpu::InstanceDescriptor::new_without_display_handle()
        });
        let adapter = pollster::block_on(instance.request_adapter(&Default::default())).unwrap();
        let (device, queue) = pollster::block_on(adapter.request_device(&Default::default())).unwrap();
        let extent = wgpu::Extent3d { width: 1, height: 1, depth_or_array_layers: 1 };
        let make = |format, usage| device.create_texture(&wgpu::TextureDescriptor {
            label: None, size: extent, mip_level_count: 1, sample_count: 1,
            dimension: wgpu::TextureDimension::D2, format, usage, view_formats: &[],
        });
        let color = make(wgpu::TextureFormat::Rgba8Unorm, wgpu::TextureUsages::RENDER_ATTACHMENT | wgpu::TextureUsages::COPY_SRC);
        let depth = make(wgpu::TextureFormat::Depth32Float, wgpu::TextureUsages::RENDER_ATTACHMENT);
        let lightmap = make(wgpu::TextureFormat::Rgba8Unorm, wgpu::TextureUsages::TEXTURE_BINDING | wgpu::TextureUsages::COPY_DST);
        queue.write_texture(lightmap.as_image_copy(), &[128, 64, 255, 255], wgpu::TexelCopyBufferLayout {
            offset: 0, bytes_per_row: Some(4), rows_per_image: Some(1),
        }, extent);
        let color_view = color.create_view(&Default::default());
        let depth_view = depth.create_view(&Default::default());
        let mut renderer = EntityRenderer::new(
            &device, &queue, wgpu::TextureFormat::Rgba8Unorm, wgpu::TextureFormat::Depth32Float,
            &lightmap.create_view(&Default::default()), &device.create_sampler(&Default::default()),
        );
        let mut bytes = Vec::new();
        for [x, y] in [[-1.0f32, -1.0], [1.0, -1.0], [1.0, 1.0], [-1.0, 1.0]] {
            for value in [x, y, 0.5, 0.0, -1.0, 0.0] {
                bytes.extend(value.to_le_bytes());
            }
        }
        let mut lists = FxHashMap::from_iter([(1, vec![GlList {
            id: 1, mode: 7, vertices: 4, stride: 24,
            elements: vec![
                GlElement { usage: 0, ty: 0, count: 3, offset: 0 },
                GlElement { usage: 1, ty: 0, count: 3, offset: 12 },
            ], bytes,
        }])]);
        let mut colored = Vec::new();
        for vertex in lists[&1][0].bytes.as_chunks::<24>().0 {
            colored.extend(&vertex[..12]);
            colored.extend([128, 64, 192, 128]);
        }
        lists.insert(2, vec![GlList { id: 2, mode: 7, vertices: 4, stride: 16, bytes: colored,
            elements: vec![
                GlElement { usage: 0, ty: 0, count: 3, offset: 0 },
                GlElement { usage: 2, ty: 1, count: 4, offset: 12 },
            ],
        }]);
        let mut textures = TextureCache::default();
        textures.begin(7, Texture::new(1, 1, 0).unwrap());
        textures.append(7, 0, &[51, 102, 153, 128]).unwrap();
        textures.commit();
        let readback = device.create_buffer(&wgpu::BufferDescriptor {
            label: None, size: 256, usage: wgpu::BufferUsages::COPY_DST | wgpu::BufferUsages::MAP_READ, mapped_at_creation: false,
        });
        let atlas = make(wgpu::TextureFormat::Rgba8Unorm, wgpu::TextureUsages::TEXTURE_BINDING | wgpu::TextureUsages::COPY_DST);
        let new_atlas = make(wgpu::TextureFormat::Rgba8Unorm, wgpu::TextureUsages::TEXTURE_BINDING | wgpu::TextureUsages::COPY_DST);
        let rect = crate::atlas::Rect { u0: 0.0, v0: 0.0, u1: 1.0, v1: 1.0 };
        let empty_cache = TextureCache::default();
        for (case, (overlay, alpha, expected)) in [
            ([0.0; 4], 1.0, [10u8, 10, 61, 128]),
            ([1.0, 0.0, 0.0, 0.3], 1.0, [46, 7, 43, 128]),
            ([1.0, 0.0, 0.0, 1.0], 0.05, [0, 0, 0, 0]),
            ([0.0; 4], 1.0, [10, 10, 61, 128]),
            ([0.0; 4], 1.0, [26, 26, 153, 128]),
            ([0.0; 4], 1.0, [128, 0, 0, 255]),
            ([0.0; 4], 1.0, [0, 64, 0, 255]),
            ([0.0; 4], 1.0, [0, 0, 0, 0]),
            ([0.0; 4], 1.0, [10, 10, 61, 128]),
            ([0.0; 4], 1.0, [64, 16, 192, 128]),
            ([0.0; 4], 1.0, [64, 16, 192, 128]),
            ([0.0; 4], 1.0, [0, 0, 0, 0]),
            ([0.0; 4], 1.0, [64, 0, 0, 0]),
            ([0.0; 4], 1.0, [0, 0, 0, 0]),
            ([0.0; 4], 1.0, [64, 16, 192, 128]),
            ([0.0; 4], 1.0, [64, 16, 192, 128]),
            ([0.0; 4], 1.0, [10, 10, 61, 128]),
            ([0.0; 4], 1.0, [10, 10, 61, 128]),
            ([0.0; 4], 1.0, [10, 10, 61, 128]),
            ([1.0, 0.0, 0.0, 0.3], 1.0, [46, 7, 43, 128]),
        ].into_iter().enumerate() {
            if (4..=7).contains(&case) {
                let pixels = match case {
                    4 => [51, 102, 153, 128], 5 => [255, 0, 0, 255], 6 => [0, 255, 0, 255], _ => [255, 0, 0, 0],
                };
                let image = if case < 6 { &atlas } else { &new_atlas };
                queue.write_texture(image.as_image_copy(), &pixels, wgpu::TexelCopyBufferLayout {
                    offset: 0, bytes_per_row: Some(4), rows_per_image: Some(1),
                }, extent);
                if case == 4 || case == 6 {
                    renderer.set_block_atlas(&device, &queue, &image.create_view(&Default::default()),
                        &device.create_sampler(&Default::default()), [rect; 2]);
                }
            }
            let mut call = ListCall {
                list: 1, texture: 7, modelview: Mat4::IDENTITY.to_cols_array(),
                color: [1.0, 1.0, 1.0, alpha], lightmap: [240.0; 2], overlay, ..Default::default()
            };
            let shared = (4..=7).contains(&case);
            if shared {
                call.list = crate::entity_fire::meshes([rect; 2])[0].id;
                call.texture = crate::entity_fire::ATLAS_TEXTURE;
                call.modelview = (Mat4::from_translation(glam::Vec3::new(0.0, -0.7, 0.5))
                    * Mat4::from_scale(glam::Vec3::new(-1.0, 1.0, 1.0))).to_cols_array();
                call.state.flags &= !entity_state::LIGHTING;
                call.state.flags |= entity_state::CULL;
            }
            if (9..=15).contains(&case) {
                call.list = 2;
                call.texture = 0;
                call.color = [0.0; 4];
                call.state.flags &= !entity_state::LIGHTING;
                if case == 10 {
                    call.modelview = (Mat4::from_translation(glam::Vec3::new(0.0, 0.0, 0.5))
                        * Mat4::from_scale(glam::Vec3::new(1.0, 1.0, 0.0))).to_cols_array();
                }
            }
            let lighting_view = match case {
                16 => Mat4::from_rotation_z(std::f32::consts::FRAC_PI_2),
                17 => Mat4::from_rotation_z(-std::f32::consts::FRAC_PI_2),
                18 | 19 => Mat4::from_rotation_y(1.2) * Mat4::from_rotation_z(0.7) * Mat4::from_rotation_x(0.2),
                _ => Mat4::IDENTITY,
            };
            renderer.set_lighting_view(lighting_view);
            if case >= 16 {
                call.modelview = lighting_view.to_cols_array();
            }
            let mut calls = vec![call];
            if (11..=15).contains(&case) {
                calls[0].state.flags |= if case == 12 { 14 << 9 } else { entity_state::COLOR_WRITE_OFF };
                if case >= 13 {
                    calls[0].modelview = Mat4::from_translation(glam::Vec3::new(0.0, 0.0, 0.25)).to_cols_array();
                    if case == 14 {
                        calls[0].state.flags &= !entity_state::DEPTH_WRITE;
                    }
                    if case == 15 {
                        call.modelview = Mat4::from_translation(glam::Vec3::new(0.0, 0.0, 0.4)).to_cols_array();
                    }
                    calls.push(call);
                }
            }
            let frame = FrameKey {
                snapshot: Some(if shared { 4 } else { case as u64 }), projection: lighting_view.inverse(),
                viewport: [1, 1], ..Default::default()
            };
            renderer.set_fog(&queue, frame.projection, crate::fog::Fog::disabled());
            let cache = if shared { &empty_cache } else { &textures };
            assert_eq!(renderer.prepare_frame(&device, &queue, &lists, &calls.iter().cloned().map(std::rc::Rc::new).collect::<Vec<_>>(), &[], frame, cache, None), case != 5 && case != 7);
            let uploaded = renderer.uniform_upload_bytes;
            assert!(!renderer.prepare_frame(&device, &queue, &lists, &calls.iter().cloned().map(std::rc::Rc::new).collect::<Vec<_>>(), &[], frame, cache, None));
            assert_eq!(renderer.uniform_upload_bytes, uploaded);
            if shared {
                assert!(renderer.textures.is_empty(), "the block atlas must not be copied into the entity texture cache");
            }
            let mut encoder = device.create_command_encoder(&Default::default());
            {
                let mut pass = encoder.begin_render_pass(&wgpu::RenderPassDescriptor {
                    color_attachments: &[Some(wgpu::RenderPassColorAttachment {
                        view: &color_view, resolve_target: None, depth_slice: None,
                        ops: wgpu::Operations { load: wgpu::LoadOp::Clear(wgpu::Color::TRANSPARENT), store: wgpu::StoreOp::Store },
                    })],
                    depth_stencil_attachment: Some(wgpu::RenderPassDepthStencilAttachment {
                        view: &depth_view, depth_ops: Some(wgpu::Operations { load: wgpu::LoadOp::Clear(0.0), store: wgpu::StoreOp::Store }),
                        stencil_ops: None,
                    }), ..Default::default()
                });
                renderer.draw(&mut pass);
            }
            encoder.copy_texture_to_buffer(color.as_image_copy(), wgpu::TexelCopyBufferInfo {
                buffer: &readback, layout: wgpu::TexelCopyBufferLayout { offset: 0, bytes_per_row: Some(256), rows_per_image: Some(1) },
            }, extent);
            queue.submit([encoder.finish()]);
            let (send, receive) = std::sync::mpsc::channel();
            readback.slice(..).map_async(wgpu::MapMode::Read, move |result| send.send(result).unwrap());
            device.poll(wgpu::PollType::wait_indefinitely()).unwrap();
            receive.recv().unwrap().unwrap();
            let data = readback.slice(..).get_mapped_range().unwrap();
            for (actual, expected) in data[..4].iter().zip(expected) {
                assert!(actual.abs_diff(expected) <= 1, "case {case}, overlay {overlay:?}: {:?} != {expected:?}", &data[..4]);
            }
            drop(data);
            readback.unmap();
        }
    }

    /// Dynamic (RESET-updated) list geometry rewrites the retained buffers in
    /// place, grows them on demand, drops invalid replacements and retires when
    /// the id leaves the frame's list map — all without invalidating the pose key.
    #[test]
    #[ignore = "requires a GPU adapter"]
    fn gpu_dynamic_lists_reuse_buffers_and_retire() {
        let instance = wgpu::Instance::new(wgpu::InstanceDescriptor {
            backends: crate::test_backends(), ..wgpu::InstanceDescriptor::new_without_display_handle()
        });
        let adapter = pollster::block_on(instance.request_adapter(&Default::default())).unwrap();
        let (device, queue) = pollster::block_on(adapter.request_device(&wgpu::DeviceDescriptor {
            required_features: if crate::terrain_batch::supported(adapter.features(), adapter.get_downlevel_capabilities().flags) {
                crate::terrain_batch::FEATURES
            } else {
                wgpu::Features::empty()
            }, ..Default::default() })).unwrap();
        let extent = wgpu::Extent3d { width: 1, height: 1, depth_or_array_layers: 1 };
        let make = |format, usage| device.create_texture(&wgpu::TextureDescriptor {
            label: None, size: extent, mip_level_count: 1, sample_count: 1,
            dimension: wgpu::TextureDimension::D2, format, usage, view_formats: &[],
        });
        let color = make(wgpu::TextureFormat::Rgba8Unorm, wgpu::TextureUsages::RENDER_ATTACHMENT | wgpu::TextureUsages::COPY_SRC);
        let depth = make(wgpu::TextureFormat::Depth32Float, wgpu::TextureUsages::RENDER_ATTACHMENT);
        let lightmap = make(wgpu::TextureFormat::Rgba8Unorm, wgpu::TextureUsages::TEXTURE_BINDING | wgpu::TextureUsages::COPY_DST);
        queue.write_texture(lightmap.as_image_copy(), &[255; 4], wgpu::TexelCopyBufferLayout {
            offset: 0, bytes_per_row: Some(4), rows_per_image: Some(1),
        }, extent);
        let color_view = color.create_view(&Default::default());
        let depth_view = depth.create_view(&Default::default());
        let mut renderer = EntityRenderer::new(
            &device, &queue, wgpu::TextureFormat::Rgba8Unorm, wgpu::TextureFormat::Depth32Float,
            &lightmap.create_view(&Default::default()), &device.create_sampler(&Default::default()),
        );
        renderer.set_fog(&queue, Mat4::IDENTITY, crate::fog::Fog::disabled());
        // quad list, stride 36 (pos3f + uv2f + color4ub + normal3f); optional offscreen shift.
        let quad = |rgba: [u8; 4], off: bool| {
            let mut bytes = Vec::new();
            for (x, y) in [(-1.0f32, -1.0f32), (1.0, -1.0), (1.0, 1.0), (-1.0, 1.0)] {
                let x = if off { x + 10.0 } else { x };
                for v in [x, y, 0.5, 0.0, 0.0] { bytes.extend(v.to_le_bytes()); }
                bytes.extend(rgba);
                for v in [0.0f32, 1.0, 0.0] { bytes.extend(v.to_le_bytes()); }
            }
            bytes
        };
        let elements = || vec![
            GlElement { usage: 0, ty: 0, count: 3, offset: 0 },
            GlElement { usage: 3, ty: 0, count: 2, offset: 12 },
            GlElement { usage: 2, ty: 1, count: 4, offset: 20 },
            GlElement { usage: 1, ty: 0, count: 3, offset: 24 },
        ];
        let list = |alpha: u8, quads: u32| GlList {
            id: 9, mode: 7, vertices: 4 * quads, stride: 36, elements: elements(),
            bytes: (0..quads).flat_map(|q| quad([255, 255, 255, alpha], q == 1)).collect(),
        };
        let list_of = |id: u32, rgba: [u8; 4]| GlList {
            id, mode: 7, vertices: 4, stride: 36, elements: elements(), bytes: quad(rgba, false),
        };
        let mut call = ListCall {
            list: 9, texture: 7, modelview: Mat4::IDENTITY.to_cols_array(),
            color: [1.0; 4], lightmap: [240.0; 2], overlay: [0.0; 4], ..Default::default()
        };
        call.state.flags = entity_state::DEPTH_TEST | entity_state::BLEND | entity_state::ALPHA_TEST;
        call.state.depth = 515;
        call.state.blend = [770, 771, 770, 771, 32774, 32774];
        call.state.alpha_func = 516;
        call.state.alpha_ref = 0.1;
        let mut textures = TextureCache::default();
        textures.begin(7, Texture::new(1, 1, 0).unwrap());
        textures.append(7, 0, &[0, 0, 0, 255]).unwrap();
        textures.commit();
        let frame = FrameKey { snapshot: Some(1), projection: Mat4::IDENTITY, viewport: [1, 1], ..Default::default() };
        let readback = device.create_buffer(&wgpu::BufferDescriptor {
            label: None, size: 256, usage: wgpu::BufferUsages::COPY_DST | wgpu::BufferUsages::MAP_READ, mapped_at_creation: false,
        });
        let render = |renderer: &EntityRenderer| -> [u8; 4] {
            let mut encoder = device.create_command_encoder(&Default::default());
            {
                let mut pass = encoder.begin_render_pass(&wgpu::RenderPassDescriptor {
                    color_attachments: &[Some(wgpu::RenderPassColorAttachment {
                        view: &color_view, resolve_target: None, depth_slice: None,
                        ops: wgpu::Operations { load: wgpu::LoadOp::Clear(wgpu::Color { r: 200.0 / 255.0, g: 160.0 / 255.0, b: 80.0 / 255.0, a: 1.0 }), store: wgpu::StoreOp::Store },
                    })],
                    depth_stencil_attachment: Some(wgpu::RenderPassDepthStencilAttachment {
                        view: &depth_view, depth_ops: Some(wgpu::Operations { load: wgpu::LoadOp::Clear(0.0), store: wgpu::StoreOp::Store }),
                        stencil_ops: None,
                    }), ..Default::default()
                });
                renderer.draw(&mut pass);
            }
            encoder.copy_texture_to_buffer(color.as_image_copy(), wgpu::TexelCopyBufferInfo {
                buffer: &readback, layout: wgpu::TexelCopyBufferLayout { offset: 0, bytes_per_row: Some(256), rows_per_image: Some(1) },
            }, extent);
            queue.submit([encoder.finish()]);
            let (send, receive) = std::sync::mpsc::channel();
            readback.slice(..).map_async(wgpu::MapMode::Read, move |result| send.send(result).unwrap());
            device.poll(wgpu::PollType::wait_indefinitely()).unwrap();
            receive.recv().unwrap().unwrap();
            let data = readback.slice(..).get_mapped_range().unwrap().to_vec();
            readback.unmap();
            data[..4].try_into().unwrap()
        };
        let mut lists = FxHashMap::from_iter([(9u32, vec![list(128, 1)])]);
        let calls = [call];
        assert!(renderer.prepare_frame(&device, &queue, &lists, &calls.iter().cloned().map(std::rc::Rc::new).collect::<Vec<_>>(), &[], frame, &textures, None));
        let px = render(&renderer);
        assert_eq!(px, [100, 80, 40, 191], "alpha128 blend");
        let count = |renderer: &EntityRenderer| renderer.lists[&9].segments[0].1.end - renderer.lists[&9].segments[0].1.start;
        // Same-count rewrite: same arena ranges, pose key untouched.
        let old_base = renderer.lists[&9].base_vertex;
        let old_indices = renderer.lists[&9].segments[0].1.clone();
        assert_eq!(count(&renderer), 6);
        renderer.invalidate(9);
        lists.insert(9, vec![list(64, 1)]);
        assert!(renderer.prepare_frame(&device, &queue, &lists, &calls.iter().cloned().map(std::rc::Rc::new).collect::<Vec<_>>(), &[], frame, &textures, None));
        assert!(renderer.lists[&9].base_vertex == old_base && renderer.lists[&9].segments[0].1 == old_indices,
            "same-size update rewrites in place");
        let px = render(&renderer);
        assert_eq!(px, [150, 120, 60, 207], "alpha64 blend");
        // Grow to two quads: the index range doubles (resize in place or relocate).
        renderer.invalidate(9);
        lists.insert(9, vec![list(64, 2)]);
        assert!(renderer.prepare_frame(&device, &queue, &lists, &calls.iter().cloned().map(std::rc::Rc::new).collect::<Vec<_>>(), &[], frame, &textures, None));
        assert_eq!(count(&renderer), 12, "growth doubles the index range");
        let px = render(&renderer);
        assert_eq!(px, [150, 120, 60, 207], "grown quad 2 offscreen");
        // Shrink back: the range releases its tail, count drops back.
        renderer.invalidate(9);
        lists.insert(9, vec![list(64, 1)]);
        assert!(renderer.prepare_frame(&device, &queue, &lists, &calls.iter().cloned().map(std::rc::Rc::new).collect::<Vec<_>>(), &[], frame, &textures, None));
        assert_eq!(count(&renderer), 6, "shrink releases the tail range");
        // Invalid replacement drops the old mesh rather than leaving stale geometry.
        renderer.invalidate(9);
        let mut bad = list(64, 1);
        bad.bytes.truncate(bad.bytes.len() - 8);
        lists.insert(9, vec![bad]);
        assert!(renderer.prepare_frame(&device, &queue, &lists, &calls.iter().cloned().map(std::rc::Rc::new).collect::<Vec<_>>(), &[], frame, &textures, None));
        assert!(!renderer.lists.contains_key(&9), "invalid update removes the mesh");
        let px = render(&renderer);
        assert_eq!(px, [200, 160, 80, 255], "clear after invalid update");
        // Restore, then retire the canonical id (each preceded by its RESET).
        renderer.invalidate(9);
        lists.insert(9, vec![list(64, 1)]);
        assert!(renderer.prepare_frame(&device, &queue, &lists, &calls.iter().cloned().map(std::rc::Rc::new).collect::<Vec<_>>(), &[], frame, &textures, None));
        assert!(renderer.lists.contains_key(&9));
        renderer.invalidate(9);
        lists.remove(&9);
        assert!(renderer.prepare_frame(&device, &queue, &lists, &calls.iter().cloned().map(std::rc::Rc::new).collect::<Vec<_>>(), &[], frame, &textures, None));
        assert!(!renderer.lists.contains_key(&9), "retire frees the buffers");
        let px = render(&renderer);
        assert_eq!(px, [200, 160, 80, 255], "retired mesh leaves no ghost");

        // GL COLOR_MATERIAL ordering: ambient+diffuse shade multiplies the vertex
        // colour and clamps the primary BEFORE the texture modulates.
        let mut lit = ListCall {
            list: 10, texture: 8, modelview: Mat4::IDENTITY.to_cols_array(),
            color: [1.0; 4], lightmap: [240.0; 2], overlay: [0.0; 4], ..Default::default()
        };
        lit.state.flags = entity_state::LIGHTING;
        textures.begin(8, Texture::new(1, 1, 0).unwrap());
        textures.append(8, 0, &[255, 255, 255, 255]).unwrap();
        textures.begin(9, Texture::new(1, 1, 0).unwrap());
        textures.append(9, 0, &[128, 64, 192, 255]).unwrap();
        textures.commit();
        lists.insert(10, vec![list_of(10, [128, 64, 192, 255])]);
        lists.insert(11, vec![list_of(11, [255, 255, 255, 255])]);
        // Coloured vertex + white texture: shade 1.3701425 -> 128->175, 64->88, 192->clamped 255.
        renderer.prepare_frame(&device, &queue, &lists, &[std::rc::Rc::new(lit)], &[],
            FrameKey { snapshot: Some(2), projection: Mat4::IDENTITY, viewport: [1, 1], ..Default::default() }, &textures, None);
        let px = render(&renderer);
        assert_eq!(px, [175, 88, 255, 255], "primary clamps before texture");
        // White vertex clamps at 1.0 -> texture colour survives unshaded.
        lit.list = 11;
        lit.texture = 9;
        renderer.prepare_frame(&device, &queue, &lists, &[std::rc::Rc::new(lit)], &[],
            FrameKey { snapshot: Some(3), projection: Mat4::IDENTITY, viewport: [1, 1], ..Default::default() }, &textures, None);
        let px = render(&renderer);
        assert_eq!(px, [128, 64, 192, 255], "white vertex passes texture through");
    }

    /// A committed CPU texture region `write_texture`s into the existing GPU
    /// image in place: same image, same view, same bind group, no re-upload.
    #[test]
    #[ignore = "requires a GPU adapter"]
    fn gpu_texture_regions_keep_image_and_bindings() {
        let instance = wgpu::Instance::new(wgpu::InstanceDescriptor {
            backends: crate::test_backends(), ..wgpu::InstanceDescriptor::new_without_display_handle()
        });
        let adapter = pollster::block_on(instance.request_adapter(&Default::default())).unwrap();
        let (device, queue) = pollster::block_on(adapter.request_device(&Default::default())).unwrap();
        let extent = wgpu::Extent3d { width: 1, height: 1, depth_or_array_layers: 1 };
        let make = |format, usage| device.create_texture(&wgpu::TextureDescriptor {
            label: None, size: extent, mip_level_count: 1, sample_count: 1,
            dimension: wgpu::TextureDimension::D2, format, usage, view_formats: &[],
        });
        let color = make(wgpu::TextureFormat::Rgba8Unorm, wgpu::TextureUsages::RENDER_ATTACHMENT | wgpu::TextureUsages::COPY_SRC);
        let depth = make(wgpu::TextureFormat::Depth32Float, wgpu::TextureUsages::RENDER_ATTACHMENT);
        let lightmap = make(wgpu::TextureFormat::Rgba8Unorm, wgpu::TextureUsages::TEXTURE_BINDING | wgpu::TextureUsages::COPY_DST);
        queue.write_texture(lightmap.as_image_copy(), &[255; 4], wgpu::TexelCopyBufferLayout {
            offset: 0, bytes_per_row: Some(4), rows_per_image: Some(1),
        }, extent);
        let color_view = color.create_view(&Default::default());
        let depth_view = depth.create_view(&Default::default());
        let mut renderer = EntityRenderer::new(
            &device, &queue, wgpu::TextureFormat::Rgba8Unorm, wgpu::TextureFormat::Depth32Float,
            &lightmap.create_view(&Default::default()), &device.create_sampler(&Default::default()),
        );
        let mut textures = TextureCache::default();
        textures.begin(8, Texture::new(2, 2, 0).unwrap());
        textures.append(8, 0, &[255; 16]).unwrap();
        textures.commit();
        // Constant-UV quad, stride 36, unlit white vertex.
        let quad = |u: f32| {
            let mut bytes = Vec::new();
            for (x, y) in [(-1.0f32, -1.0f32), (1.0, -1.0), (1.0, 1.0), (-1.0, 1.0)] {
                for v in [x, y, 0.5, u, u] { bytes.extend(v.to_le_bytes()); }
                bytes.extend([255, 255, 255, 255]);
                for v in [0.0f32, 1.0, 0.0] { bytes.extend(v.to_le_bytes()); }
            }
            bytes
        };
        let elements = || vec![
            GlElement { usage: 0, ty: 0, count: 3, offset: 0 },
            GlElement { usage: 3, ty: 0, count: 2, offset: 12 },
            GlElement { usage: 2, ty: 1, count: 4, offset: 20 },
            GlElement { usage: 1, ty: 0, count: 3, offset: 24 },
        ];
        let mut lists = FxHashMap::from_iter([(5u32, vec![GlList {
            id: 5, mode: 7, vertices: 4, stride: 36, elements: elements(), bytes: quad(0.75),
        }])]);
        let mut call = ListCall {
            list: 5, texture: 8, modelview: Mat4::IDENTITY.to_cols_array(),
            color: [1.0; 4], lightmap: [240.0; 2], overlay: [0.0; 4], ..Default::default()
        };
        call.state.flags = 0;
        let frame = FrameKey { snapshot: Some(1), projection: Mat4::IDENTITY, viewport: [1, 1], ..Default::default() };
        let readback = device.create_buffer(&wgpu::BufferDescriptor {
            label: None, size: 256, usage: wgpu::BufferUsages::COPY_DST | wgpu::BufferUsages::MAP_READ, mapped_at_creation: false,
        });
        let render = |renderer: &EntityRenderer| -> [u8; 4] {
            let mut encoder = device.create_command_encoder(&Default::default());
            {
                let mut pass = encoder.begin_render_pass(&wgpu::RenderPassDescriptor {
                    color_attachments: &[Some(wgpu::RenderPassColorAttachment {
                        view: &color_view, resolve_target: None, depth_slice: None,
                        ops: wgpu::Operations { load: wgpu::LoadOp::Clear(wgpu::Color::BLACK), store: wgpu::StoreOp::Store },
                    })],
                    depth_stencil_attachment: Some(wgpu::RenderPassDepthStencilAttachment {
                        view: &depth_view, depth_ops: Some(wgpu::Operations { load: wgpu::LoadOp::Clear(0.0), store: wgpu::StoreOp::Store }),
                        stencil_ops: None,
                    }), ..Default::default()
                });
                renderer.draw(&mut pass);
            }
            encoder.copy_texture_to_buffer(color.as_image_copy(), wgpu::TexelCopyBufferInfo {
                buffer: &readback, layout: wgpu::TexelCopyBufferLayout { offset: 0, bytes_per_row: Some(256), rows_per_image: Some(1) },
            }, extent);
            queue.submit([encoder.finish()]);
            let (send, receive) = std::sync::mpsc::channel();
            readback.slice(..).map_async(wgpu::MapMode::Read, move |result| send.send(result).unwrap());
            device.poll(wgpu::PollType::wait_indefinitely()).unwrap();
            receive.recv().unwrap().unwrap();
            let data = readback.slice(..).get_mapped_range().unwrap().to_vec();
            readback.unmap();
            data[..4].try_into().unwrap()
        };
        renderer.prepare_frame(&device, &queue, &lists, &[std::rc::Rc::new(call)], &[], frame, &textures, None);
        assert_eq!(render(&renderer), [255, 255, 255, 255], "all-white texture");
        let image = renderer.textures[&8].texture.clone();
        let view = renderer.textures[&8].view.clone();
        let group = renderer.texture_groups[&(8, 0)].clone();
        // Stage the region; the CPU copy is untouched until commit.
        let region = crate::entity_textures::Region { id: 8, x: 1, y: 1, width: 1, height: 1, rgba: vec![42, 84, 126, 255] };
        textures.region(region.clone()).unwrap();
        assert_eq!(render(&renderer), [255, 255, 255, 255], "staged but uncommitted stays white");
        textures.commit();
        assert_eq!(textures.regions.as_slice(), std::slice::from_ref(&region));
        for region in textures.regions.drain(..) {
            renderer.patch_texture(&queue, &region, textures.ready.get(&region.id));
        }
        let uniforms = renderer.uniform_upload_bytes;
        assert!(!renderer.prepare_frame(&device, &queue, &lists, &[std::rc::Rc::new(call)], &[], frame, &textures, None),
            "region patch keeps the pose key and uniform state");
        assert_eq!(renderer.uniform_upload_bytes, uniforms);
        assert_eq!(render(&renderer), [42, 84, 126, 255], "region texel patched in place");
        assert!(renderer.textures[&8].texture == image && renderer.textures[&8].view == view
            && renderer.texture_groups[&(8, 0)] == group, "image/view/bind group untouched");
        // A different texel is untouched — sample the still-white corner.
        renderer.invalidate(5);
        lists.insert(5, vec![GlList {
            id: 5, mode: 7, vertices: 4, stride: 36, elements: elements(), bytes: quad(0.25),
        }]);
        renderer.prepare_frame(&device, &queue, &lists, &[std::rc::Rc::new(call)], &[],
            FrameKey { snapshot: Some(2), projection: Mat4::IDENTITY, viewport: [1, 1], ..Default::default() }, &textures, None);
        assert_eq!(render(&renderer), [255, 255, 255, 255], "only the patched texel changed");
    }

    #[test]
    #[ignore = "requires a GPU adapter"]
    fn gpu_draws_past_1024_with_independent_samplers_and_blending() {
        let instance = wgpu::Instance::new(wgpu::InstanceDescriptor {
            backends: crate::test_backends(), ..wgpu::InstanceDescriptor::new_without_display_handle()
        });
        let adapter = pollster::block_on(instance.request_adapter(&Default::default())).unwrap();
        let (device, queue) = pollster::block_on(adapter.request_device(&wgpu::DeviceDescriptor {
            required_features: if crate::terrain_batch::supported(adapter.features(), adapter.get_downlevel_capabilities().flags) {
                crate::terrain_batch::FEATURES
            } else {
                wgpu::Features::empty()
            }, ..Default::default() })).unwrap();
        let make = |format, usage| device.create_texture(&wgpu::TextureDescriptor {
            label: None, size: wgpu::Extent3d { width: 8, height: 8, depth_or_array_layers: 1 },
            mip_level_count: 1, sample_count: 1, dimension: wgpu::TextureDimension::D2, format, usage, view_formats: &[],
        }).create_view(&Default::default());
        let color = make(wgpu::TextureFormat::Rgba8Unorm, wgpu::TextureUsages::RENDER_ATTACHMENT);
        let depth = make(wgpu::TextureFormat::Depth32Float, wgpu::TextureUsages::RENDER_ATTACHMENT);
        let lightmap = make(wgpu::TextureFormat::Rgba8Unorm, wgpu::TextureUsages::TEXTURE_BINDING);
        let sampler = device.create_sampler(&Default::default());
        let mut renderer = EntityRenderer::new(&device, &queue, wgpu::TextureFormat::Rgba8Unorm, wgpu::TextureFormat::Depth32Float, &lightmap, &sampler);
        let mesh = GlList {
            id: 11, mode: 7, vertices: 4, stride: 12,
            elements: vec![crate::GlElement { usage: 0, ty: 0, count: 3, offset: 0 }],
            bytes: vec![0; 48],
        };
        let id = mesh.id;
        let lists = FxHashMap::from_iter([(id, vec![mesh])]);
        let mut textures = TextureCache::default();
        textures.begin(7, Texture::new(1, 1, 0).unwrap());
        textures.append(7, 0, &[255; 4]).unwrap();
        textures.commit();
        let mut calls = vec![ListCall {
            list: id, texture: 7, modelview: Mat4::IDENTITY.to_cols_array(),
            color: [1.0; 4], lightmap: [240.0; 2], ..Default::default()
        }; 2049];
        calls[1].sampler = 3;
        calls[2].state.flags |= entity_state::BLEND;
        let frame = FrameKey { snapshot: Some(1), projection: Mat4::IDENTITY, viewport: [8, 8], ..Default::default() };
        assert!(renderer.prepare_frame(&device, &queue, &lists, &calls.iter().cloned().map(std::rc::Rc::new).collect::<Vec<_>>(), &[], frame, &textures, None));
        let uploaded = renderer.uniform_upload_bytes;
        assert!(!renderer.prepare_frame(&device, &queue, &lists, &calls.iter().cloned().map(std::rc::Rc::new).collect::<Vec<_>>(), &[], frame, &textures, None));
        assert_eq!(renderer.uniform_upload_bytes, uploaded);
        assert_eq!(renderer.draws.len(), 2049);
        assert_eq!(renderer.textures.len(), 1);
        assert_eq!(renderer.texture_groups.len(), 2);
        assert_eq!(renderer.pipelines.len(), 2);
        assert!(renderer.uniforms.size() >= 2049 * renderer.stride);
        assert_eq!(renderer.preparations, 1);
        assert_eq!(renderer.preparation_reuses, 1);
        renderer.invalidate(id);
        assert!(renderer.prepare_frame(&device, &queue, &lists, &calls.iter().cloned().map(std::rc::Rc::new).collect::<Vec<_>>(), &[], frame, &textures, None));
        renderer.invalidate_texture(7);
        assert!(renderer.prepare_frame(&device, &queue, &lists, &calls.iter().cloned().map(std::rc::Rc::new).collect::<Vec<_>>(), &[], frame, &textures, None));
        renderer.set_lighting_view(Mat4::from_rotation_y(0.3));
        assert!(renderer.prepare_frame(&device, &queue, &lists, &calls.iter().cloned().map(std::rc::Rc::new).collect::<Vec<_>>(), &[], frame, &textures, None));
        renderer.set_lighting_view(Mat4::from_rotation_y(0.3));
        assert!(!renderer.prepare_frame(&device, &queue, &lists, &calls.iter().cloned().map(std::rc::Rc::new).collect::<Vec<_>>(), &[], frame, &textures, None));
        let frame = FrameKey { projection: Mat4::from_scale(glam::Vec3::splat(0.9)), ..frame };
        assert!(renderer.prepare_frame(&device, &queue, &lists, &calls.iter().cloned().map(std::rc::Rc::new).collect::<Vec<_>>(), &[], frame, &textures, None));
        let frame = FrameKey { snapshot: Some(2), ..frame };
        calls.resize(4097, calls[0]);
        assert!(renderer.prepare_frame(&device, &queue, &lists, &calls.iter().cloned().map(std::rc::Rc::new).collect::<Vec<_>>(), &[], frame, &textures, None));
        assert_eq!(renderer.draws.len(), 4097);
        assert!(renderer.uniforms.size() >= 4097 * renderer.stride);
        let uploaded = renderer.uniform_upload_bytes;
        assert!(!renderer.prepare_frame(&device, &queue, &lists, &calls.iter().cloned().map(std::rc::Rc::new).collect::<Vec<_>>(), &[], frame, &textures, None));
        assert_eq!(renderer.uniform_upload_bytes, uploaded);
        let mut encoder = device.create_command_encoder(&Default::default());
        {
            let mut pass = encoder.begin_render_pass(&wgpu::RenderPassDescriptor {
                color_attachments: &[Some(wgpu::RenderPassColorAttachment {
                    view: &color, resolve_target: None, depth_slice: None,
                    ops: wgpu::Operations { load: wgpu::LoadOp::Clear(wgpu::Color::BLACK), store: wgpu::StoreOp::Store },
                })],
                depth_stencil_attachment: Some(wgpu::RenderPassDepthStencilAttachment {
                    view: &depth, depth_ops: Some(wgpu::Operations { load: wgpu::LoadOp::Clear(0.0), store: wgpu::StoreOp::Store }),
                    stencil_ops: None,
                }),
                ..Default::default()
            });
            renderer.draw(&mut pass);
        }
        queue.submit([encoder.finish()]);
        device.poll(wgpu::PollType::wait_indefinitely()).unwrap();
        let no_frame = FrameKey { snapshot: None, ..frame };
        let empty_lists = FxHashMap::default();
        let empty_textures = TextureCache::default();
        assert!(renderer.prepare_frame(&device, &queue, &empty_lists, &[], &[], no_frame, &empty_textures, None));
        assert!(renderer.draws.is_empty() && renderer.textures.is_empty() && renderer.texture_groups.is_empty());
        assert!(!renderer.lists.contains_key(&id));
        assert!(!renderer.prepare_frame(&device, &queue, &empty_lists, &[], &[], no_frame, &empty_textures, None));
        assert_eq!(renderer.uniform_upload_bytes, uploaded);
        assert!(renderer.prepare_frame(&device, &queue, &lists, &calls.iter().cloned().map(std::rc::Rc::new).collect::<Vec<_>>(), &[], frame, &textures, None));
        assert_eq!(renderer.draws.len(), 4097);
    }

    #[test]
    fn malformed_vertex_attributes_are_rejected_without_panicking() {
        for (ty, count, offset) in [(0, 3, 4), (0, 2, 0), (2, 3, 0), (0, 3, u32::MAX)] {
            let list = GlList {
                id: 1, mode: 4, vertices: 3, stride: 12,
                elements: vec![GlElement { usage: 0, ty, count, offset }],
                bytes: vec![0; 36],
            };
            assert!(decode_list(&list).is_none(), "type {ty}, count {count}, offset {offset}");
        }
    }

    #[test]
    fn combines_every_face_and_box_into_one_mesh() {
        let quad = GlList {
            id: 7, mode: 7, vertices: 4, stride: 12,
            elements: vec![GlElement { usage: 0, ty: 0, count: 3, offset: 0 }],
            bytes: vec![0; 48],
        };
        for faces in [6, 12] {
            let (vertices, segments) = decode_lists(&vec![quad.clone(); faces]).unwrap();
            assert_eq!(vertices.len(), faces * 4);
            assert_eq!(segments[0].1.len(), faces * 6);
            for face in 0..faces {
                let base = face as u32 * 4;
                assert_eq!(&segments[0].1[face * 6..face * 6 + 6], &[base, base + 1, base + 2, base, base + 2, base + 3]);
            }
        }
    }

    #[test]
    fn combines_different_vertex_formats_and_primitive_modes() {
        let quad = GlList {
            id: 7, mode: 7, vertices: 4, stride: 12,
            elements: vec![GlElement { usage: 0, ty: 0, count: 3, offset: 0 }],
            bytes: vec![0; 48],
        };
        let triangle = GlList {
            id: 7, mode: 4, vertices: 3, stride: 20,
            elements: vec![
                GlElement { usage: 0, ty: 0, count: 3, offset: 0 },
                GlElement { usage: 3, ty: 0, count: 2, offset: 12 },
            ],
            bytes: vec![0; 60],
        };
        let (vertices, segments) = decode_lists(&[quad, triangle]).unwrap();
        assert_eq!(vertices.len(), 7);
        assert_eq!(segments[0].1, [0, 1, 2, 0, 2, 3, 4, 5, 6]); assert_eq!(segments.len(), 1);
        assert!(decode_lists(&[]).is_none());
    }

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
        let (v, i, _) = decode_list(&list).unwrap();
        assert_eq!(v.len(), 4);
        assert_eq!(v[2].pos, [2.0, 0.0, 1.0]);
        assert_eq!(v[2].uv, [0.5, 0.25]);
        assert!((v[2].normal[1] - 1.0).abs() < 1e-6);
        assert_eq!(i, vec![0, 1, 2, 0, 2, 3]);
    }

    fn gui_quad() -> GlList {
        // pos 3f @0, ubyte4 color @12, uv0 2f @16, uv1 2s @24, uv2 2ub @28,
        // byte3 normal @30, byte padding @33; stride 40.
        GlList {
            id: 91, mode: 7, vertices: 4, stride: 40,
            elements: vec![
                GlElement { usage: 0, ty: 0, count: 3, offset: 0 },
                GlElement { usage: 2, ty: 1, count: 4, offset: 12 },
                GlElement { usage: 3, ty: 0, count: 2, offset: 16 },
                GlElement { usage: 259, ty: 4, count: 2, offset: 24 },
                GlElement { usage: 515, ty: 1, count: 2, offset: 28 },
                GlElement { usage: 1, ty: 2, count: 3, offset: 30 },
                GlElement { usage: 6, ty: 2, count: 1, offset: 33 },
            ],
            bytes: Vec::new(),
        }
    }

    #[test]
    fn gui_list_decodes_all_uv_sets_padding_and_short_order() {
        let mut list = gui_quad();
        for i in 0..4 {
            let v = i as f32;
            for value in [v, v + 1.0, v + 2.0] {
                list.bytes.extend(value.to_le_bytes());
            }
            list.bytes.extend([10 + i, 20 + i, 30 + i, 40 + i]);
            for value in [0.25 + v, 0.5 + v] {
                list.bytes.extend(value.to_le_bytes());
            }
            // Integer UV elements read in wire order (component 0 = s);
            // BufferBuilder.lightmap writes [block, sky] directly.
            for value in [10 + i, 20 + i] {
                list.bytes.extend((value as i16).to_le_bytes());
            }
            list.bytes.extend([30 + i, 40 + i]);
            list.bytes.extend([i as i8 as u8, (i + 1) as i8 as u8, (i + 2) as i8 as u8, 0]);
            list.bytes.extend([0; 6]);
        }
        let (vertices, indices, _) = decode_gui_list(&list, false).unwrap();
        assert_eq!(indices, vec![0, 1, 2, 0, 2, 3]);
        assert_eq!(vertices.len(), 4);
        for (i, v) in vertices.iter().enumerate() {
            let i = i as f32;
            assert_eq!(v.base.pos, [i, i + 1.0, i + 2.0]);
            assert_eq!(v.base.color, [(10.0 + i) / 255.0, (20.0 + i) / 255.0, (30.0 + i) / 255.0, (40.0 + i) / 255.0]);
            assert_eq!(v.base.uv, [0.25 + i, 0.5 + i]);
            assert_eq!(v.uv1, [10.0 + i, 20.0 + i], "SHORT UV reads in wire order");
            assert_eq!(v.uv2, [30.0 + i, 40.0 + i], "UBYTE UV reads in wire order");
            assert_eq!(v.attribs, 15);
            assert_eq!(v.base.has_color, 1.0);
            for c in v.base.normal { assert!(c.is_finite()); }
        }
    }

    #[test]
    fn gui_list_flat_uses_quad_provoking_vertex_and_keeps_uvs() {
        let mut list = gui_quad();
        for i in 0..4 {
            let v = i as f32;
            for value in [v, 0.0, 0.0] { list.bytes.extend(value.to_le_bytes()); }
            list.bytes.extend([255 - i * 40, i * 40, 0, 255]);
            for value in [0.1 + v, 0.2 + v] { list.bytes.extend(value.to_le_bytes()); }
            for value in [i as i16, i as i16 + 1] { list.bytes.extend(value.to_le_bytes()); }
            list.bytes.extend([i, i]);
            list.bytes.extend([0i8 as u8, 0, 0, 0]);
            list.bytes.extend([0; 6]);
        }
        let (vertices, indices, _) = decode_gui_list(&list, true).unwrap();
        assert_eq!(indices, (0..6).collect::<Vec<_>>());
        assert_eq!(vertices.len(), 6);
        // GL_QUADS provokes on vertex 3 for both triangles.
        for v in &vertices {
            assert_eq!(v.base.color, [135.0 / 255.0, 120.0 / 255.0, 0.0, 1.0]);
        }
        let uvs: Vec<_> = vertices.iter().map(|v| v.base.uv).collect();
        assert_eq!(uvs, vec![[0.1, 0.2], [1.1, 1.2], [2.1, 2.2], [0.1, 0.2], [2.1, 2.2], [3.1, 3.2]]);
    }

    #[test]
    fn gui_list_rejects_matrix_blend_weight_generic_and_duplicate_uvs() {
        for usage in [4, 5, 7, 771] {
            let mut list = gui_quad();
            list.elements.push(GlElement { usage, ty: 0, count: 1, offset: 36 });
            list.stride = 40;
            list.bytes = vec![0; list.vertices as usize * list.stride as usize];
            assert!(decode_gui_list(&list, false).is_none(), "usage {usage}");
        }
        let mut list = gui_quad();
        list.elements.push(GlElement { usage: 3, ty: 0, count: 2, offset: 36 });
        list.stride = 44;
        list.bytes = vec![0; list.vertices as usize * list.stride as usize];
        assert!(decode_gui_list(&list, false).is_none(), "duplicate UV0");
        let mut list = gui_quad();
        list.bytes = vec![0; list.vertices as usize * list.stride as usize];
        list.elements[2].offset = u32::MAX;
        assert!(decode_gui_list(&list, false).is_none(), "offset overflow");
        let mut list = gui_quad();
        list.bytes = vec![0; list.vertices as usize * list.stride as usize];
        list.elements[4].ty = 7;
        assert!(decode_gui_list(&list, false).is_none(), "unknown type");
    }
}
