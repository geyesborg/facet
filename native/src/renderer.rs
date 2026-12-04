//! Render thread: owns the debug window, the GPU, the world mirror and the section meshes.
//!
//! Terrain is drawn camera-relative: vertices are section-local, and each draw gets its
//! section's offset from the camera as per-draw data, so precision doesn't degrade far
//! from the origin. Depth is reverse-Z with an infinite far plane.

use rustc_hash::{FxHashMap, FxHashSet};
use std::sync::Arc;
use std::sync::atomic::{AtomicBool, AtomicU32, Ordering};
use std::time::{Duration, Instant};

use glam::camera::rh;
use glam::{DVec3, IVec3, Mat4, Vec3, Vec4};
use wgpu::util::DeviceExt;
use winit::application::ApplicationHandler;
use winit::dpi::PhysicalSize;
use winit::event::{DeviceEvent, DeviceId, ElementState, MouseScrollDelta, WindowEvent};
use winit::event_loop::{ActiveEventLoop, ControlFlow, EventLoop};
use winit::keyboard::{Key, PhysicalKey};
use winit::window::{CursorGrabMode, Fullscreen, Icon, Window, WindowAttributes, WindowId};

use crate::atlas::Image;
use crate::sky::SkyRenderer;
use crate::entities::EntityRenderer;
use crate::camera::CAMERA;
use crate::performance::{self, DrawOutcome, DrawResult, FrameTimes, Performance, SkipReason, Snapshot};
use crate::world::{Vertex, World};
use crate::terrain_batch::{self, Allocation, TerrainBatch};
use crate::{Camera, SHUTDOWN, Update, feed, input, protocol, set_error};

const DEPTH_FORMAT: wgpu::TextureFormat = wgpu::TextureFormat::Depth24PlusStencil8;
/// FBO render targets (`TAG_FBO_TEXTURE`) — GL colour attachments are RGBA8.
const FBO_FORMAT: wgpu::TextureFormat = wgpu::TextureFormat::Rgba8Unorm;
/// Time per frame spent remeshing before the rest of the dirty set waits for the next frame.
const MESH_BUDGET: Duration = Duration::from_millis(6);

/// Camera re-cull deadband: skip the ~20K-section frustum cull while the eye
/// moves less than this many blocks and the projection drifts less than the
/// matrix-element epsilon. The cull expands its planes by a matching margin,
/// so sections entering the true frustum mid-window still draw.
const CULL_EYE_DEADBAND: f64 = 1.0;
const CULL_VIEW_DEADBAND: f32 = 0.02;
/// Built-but-not-uploaded section meshes kept between frames (parallel batches
/// can outrun a frame's upload budget).
const MAX_DEFERRED_MESH_BYTES: usize = 16 * 1024 * 1024;
const TRANSLUCENT_SORT_BUDGET: usize = 15;
/// Radius of a section's bounding sphere (half the diagonal of a 16³ cube).
const SECTION_RADIUS: f32 = 13.86;
const FEED_LOG_INTERVAL: Duration = Duration::from_secs(10);

pub(crate) const SHADER: &str = concat!(include_str!("fog.wgsl"), r#"
// Mirrors vanilla's fixed-function terrain path: texture x vertex colour (shade x tint x AO,
// baked exactly like BlockModelRenderer) x lightmap texel, then fog. All values are the
// raw 0..1 numbers GL works with (no sRGB conversion), so colours match the game's.
struct Globals {
    view_proj: mat4x4<f32>,
    view: mat4x4<f32>,
    fog: FogState,
    batch_camera: vec4<f32>,
    // Per-layer GL_TEXTURE_LOD_BIAS, applied as an LOD gradient scale.
    lod_bias: vec4<f32>,
}
struct Section {
    // xyz = section origin minus camera position
    offset: vec4<f32>,
}

@group(0) @binding(0) var<uniform> globals: Globals;
@group(0) @binding(1) var atlas: texture_2d<f32>;
@group(0) @binding(2) var atlas_sampler: sampler;
@group(0) @binding(3) var lightmap: texture_2d<f32>;
@group(0) @binding(4) var lightmap_sampler: sampler;
@group(0) @binding(5) var cutout_mipped_sampler: sampler;
@group(0) @binding(6) var cutout_sampler: sampler;
@group(0) @binding(7) var translucent_sampler: sampler;
var<immediate> section: Section;

struct VsOut {
    @builtin(position) @invariant clip: vec4<f32>,
    @location(0) uv: vec2<f32>,
    @location(1) color: vec3<f32>,
    @location(2) distance: f32,
    @location(3) cutout: f32,
    // vanilla lightmap coordinates (block, sky), already in texture space
    @location(4) light_uv: vec2<f32>,
}

@vertex
fn vs_main(@location(0) pos: vec4<u32>, @location(1) uv: vec2<u32>, @location(2) color: vec4<f32>) -> VsOut {
    return terrain_vertex(pos, uv, color, section.offset.xyz);
}

@vertex
fn vs_batched(@location(0) pos: vec4<u32>, @location(1) uv: vec2<u32>, @location(2) color: vec4<f32>, @location(4) offset: vec4<f32>) -> VsOut {
    return terrain_vertex(pos, uv, color, offset.xyz - globals.batch_camera.xyz);
}

// Packed vertex (`world::GpuVertex`): pos xyz = (p + 8) * 2048, w = block << 8 | sky;
// uv = atlas * 32768; colour unorm8.
fn terrain_vertex(packed: vec4<u32>, packed_uv: vec2<u32>, color: vec4<f32>, offset: vec3<f32>) -> VsOut {
    let pos = vec3<f32>(packed.xyz) / 2048.0 - 8.0;
    let light = vec2<f32>(f32(packed.w >> 8u), f32(packed.w & 255u));
    let rel = pos + offset;
    var out: VsOut;
    out.clip = globals.view_proj * vec4<f32>(rel, 1.0);
    out.uv = vec2<f32>(packed_uv) / 32768.0;
    out.color = color.rgb;
    // GL fog distance in eye space (eye-plane or radial per the published state).
    out.distance = fog_distance(globals.fog, (globals.view * vec4<f32>(rel, 1.0)).xyz);
    out.cutout = color.a;
    // Packed lightmap coords (0..240) through vanilla's texture matrix: (c + 8) / 256.
    out.light_uv = (light + 8.0) / 256.0;
    return out;
}

@fragment
fn fs_main(in: VsOut) -> @location(0) vec4<f32> {
    // Layer in vertex alpha: 0 solid, ~0.502 cutout-mipped, 1 cutout, ~0.251 translucent.
    // Each layer samples the atlas through its own captured GL sampler state.
    // Derivatives are uniform, so they are taken before the layer branch.
    let dx = dpdx(in.uv);
    let dy = dpdy(in.uv);
    let translucent = abs(in.cutout - 0.251) < 0.05;
    var layer = 0u;
    if in.cutout > 0.75 {
        layer = 2u;
    } else if translucent {
        layer = 3u;
    } else if in.cutout > 0.4 {
        layer = 1u;
    }
    let scale = exp2(globals.lod_bias[layer]);
    var texel: vec4<f32>;
    if layer == 0u {
        texel = textureSampleGrad(atlas, atlas_sampler, in.uv, dx * scale, dy * scale);
    } else if layer == 1u {
        texel = textureSampleGrad(atlas, cutout_mipped_sampler, in.uv, dx * scale, dy * scale);
    } else if layer == 2u {
        texel = textureSampleGrad(atlas, cutout_sampler, in.uv, dx * scale, dy * scale);
    } else {
        texel = textureSampleGrad(atlas, translucent_sampler, in.uv, dx * scale, dy * scale);
    }
    // alphaFunc(GL_GREATER, ref): 0.5 for the cutout layers, 0.1 for translucent (code 0.25);
    // the solid layer ignores texture alpha.
    let alpha_ref = select(0.5, 0.1, translucent);
    if in.cutout > 0.2 && texel.a <= alpha_ref {
        discard;
    }
    let lit = textureSample(lightmap, lightmap_sampler, in.light_uv).rgb;
    let alpha = select(1.0, texel.a, translucent);
    return apply_fog(globals.fog, vec4<f32>(texel.rgb * in.color * lit, alpha), in.distance);
}
"#);

#[repr(C)]
#[derive(Clone, Copy, PartialEq, bytemuck::Pod, bytemuck::Zeroable)]
pub(crate) struct Globals {
    pub(crate) view_proj: [[f32; 4]; 4],
    pub(crate) view: [[f32; 4]; 4],
    pub(crate) fog: crate::fog::Fog,
    pub(crate) batch_camera: [f32; 4],
    pub(crate) lod_bias: [f32; 4],
}

/// Captured entity rendering: compiled model-part lists and the latest frame's list calls.
enum EntityDraw {
    Call(std::rc::Rc<crate::ListCall>),
    MatrixModel(std::sync::Arc<crate::entity_models::Instance>, Mat4, Option<u32>),
    Fire(crate::entity_fire::Fire),
    SelectionBox(crate::selection_box::SelectionBox),
    Weather(crate::weather::Weather),
}

/// Native-reserved mesh handles for generated text geometry — Java's `nextList`
/// counter only counts up from 1 and `entity_fire` reserves 0x80000000+.
const GLYPH_MESH_BASE: u32 = 0xC000_0000;

struct PoseBody {
    instance: std::sync::Arc<crate::entity_models::Instance>,
    used: u64,
    root: Mat4,
    /// Whether the body has been emitted again after its defining record. Node
    /// matrices are cached only for reused bodies, avoiding allocation for the
    /// many one-off animated replacement bodies.
    reused: bool,
    /// Lazily computed `Transform::matrix` values. A body id's node transforms are
    /// immutable — node/material changes create a replacement body id — while the
    /// camera-dependent hierarchy composition runs whenever the fuller draw cache misses.
    node_matrices: Option<Box<[Mat4]>>,
    /// Latest camera/root key seen for this exact reused pose. Draw calls are
    /// cached only after the key repeats, so a continuously moving camera does
    /// not allocate a per-body draw vector that would never hit.
    draw_camera: Option<crate::FrameCamera>,
    draw_position: glam::DVec3,
    draw_root: Mat4,
    draws: Option<Box<[std::rc::Rc<crate::ListCall>]>>,
}

impl PoseBody {
    fn new(instance: std::sync::Arc<crate::entity_models::Instance>, used: u64, root: Mat4) -> Self {
        Self { instance, used, root, reused: false, node_matrices: None,
            draw_camera: None, draw_position: glam::DVec3::ZERO, draw_root: Mat4::ZERO, draws: None }
    }
}

#[derive(Default)]
struct Entities {
    models: FxHashMap<u32, crate::entity_models::Model>,
    pending_models: FxHashMap<u32, crate::entity_models::Model>,
    textures: crate::entity_textures::TextureCache,
    lists: FxHashMap<u32, Vec<crate::GlList>>,
    pending_lists: FxHashMap<u32, Vec<crate::GlList>>,
    dirty_lists: FxHashSet<u32>,
    /// Calls of the frame being received.
    pending: Vec<EntityDraw>,
    pending_gui: Vec<crate::gui::Command>,
    /// The FBO lane open during drain (`TAG_FBO_BEGIN`), or `None` on the
    /// surface: GUI commands route to `pending_fbo_gui[handle]` while set.
    pending_fbo: Option<u32>,
    /// FBO-scoped GUI commands of the in-flight frame, per render-target handle.
    pending_fbo_gui: FxHashMap<u32, Vec<crate::gui::Command>>,
    /// Committed per-frame FBO lanes — replayed into their render targets before
    /// the surface passes each frame (`TAG_FBO_TEXTURE` declared the targets).
    fbo_gui: FxHashMap<u32, Vec<crate::gui::Command>>,
    /// Render-target dims per texture handle, from `TAG_FBO_TEXTURE` — survives
    /// frames like the GL attachment does; deleted textures drop their entry.
    fbo_dims: FxHashMap<u32, (u32, u32)>,
    /// Last full GUI draw record per mesh handle, for `GuiDrawSame` — persists
    /// across frames since an unchanged slot may emit only SAME markers.
    pending_gui_same: FxHashMap<u32, std::rc::Rc<crate::gui::Draw>>,
    /// Interned GUI draw records by `Draw::fingerprint` — identical records
    /// (state-dedup expansions, repeated text/rect draw bodies) reuse one `Rc`,
    /// so pointer-keyed caches like uniform slots stay stable across frames.
    /// Weak entries: one-frame draws (animating glint, particles) die with the
    /// frame, and dead fingerprints are reclaimed when the map fills — a strong
    /// `Rc` here would saturate the 4096 cap in under a second and silently
    /// disable interning. Collisions and overflow just skip interning (a
    /// slot-cache miss, never a substituted draw).
    gui_draw_intern: FxHashMap<u64, std::rc::Weak<crate::gui::Draw>>,
    /// Latest `FontRenderer` metrics (`TAG_FONT_METRICS`) — text draws are
    /// skipped until the first metrics record arrives.
    font_metrics: Option<std::rc::Rc<crate::gui_text::FontMetrics>>,
    /// Generated meshes (text, rects, particles, the panorama quad), interned by
    /// content: geometry identical to an earlier frame's keeps its handle, so the
    /// GUI renderer's GPU buffers stay valid instead of being re-decoded and
    /// re-uploaded every frame. Handles unused by a committed frame are retired.
    generated: FxHashMap<u64, u32>,
    generated_used: FxHashSet<u32>,
    generated_live: FxHashSet<u32>,
    next_glyph_mesh: u32,
    /// Last full `ListCall` per mesh handle, for `ListCallSame` — unconditional
    /// store like `pending_gui_same` (a record written camera-less must replay).
    pending_call_same: FxHashMap<(u32, u32), std::rc::Rc<crate::ListCall>>,
    /// Owner (entity) of the list calls being received, from `TAG_CALL_OWNER`.
    call_owner: u32,
    same_push: u32,
    same_skip: u32,
    same_miss: u32,
    /// `TAG_GUI_CLEAR` records received/skipped since the last stats line — a
    /// GUI scope missing its depth clear leaves leaked depth draws occluded.
    gui_clears: u32, gui_clears_skip: u32,
    /// Flash probes: committed GUI count and bounded collapse events.
    last_gui_len: usize,
    gui_collapse_logs: u32,
    seg_miss_logs: u32,
    frame_anomaly_logs: u32,
    abandoned_gui: u32,
    frame_begins: u32,
    frame_ends: u32,
    /// Per-texture-id reject count for region updates — rate-limits the
    /// "unknown texture" spam a missing definition produces.
    region_errors: FxHashMap<u32, u64>,
    /// The texture handle that is the blocks atlas (layout-stitched or readback).
    /// Terrain and the entity fire bind its GPU view once uploaded.
    atlas_handle: Option<u32>,
    /// Sprite name → atlas rect, for the entity fire's fire layers. Empty under
    /// the readback fallback (the marker record carries no sprite table).
    atlas_rects: FxHashMap<String, crate::atlas::Rect>,
    /// Sprite name → (pixel width, frame height) — the same layout, used by
    /// the model baker for `builtin/generated` rim spans.
    atlas_px: FxHashMap<String, (u32, u32)>,
    same_log_at: Option<std::time::Instant>,
    gui: Vec<crate::gui::Command>,
    /// Calls of the last complete frame, and the camera they were captured with.
    frame: Vec<std::rc::Rc<crate::ListCall>>,
    /// Reused hierarchy workspace for pose composition at frame commit.
    pose_compose_scratch: Vec<(Mat4, bool)>,
    camera: crate::FrameCamera,
    pending_camera: Option<crate::FrameCamera>,
    /// Active vanilla post-effect for the frame being received.
    pending_post_effect: u32,
    /// Post effect of the last complete frame (0 = none).
    post_effect: u32,
    /// Glowing-entity outline replays for the frame being received / last frame.
    pending_outline: Vec<std::rc::Rc<crate::ListCall>>,
    frame_outline: Vec<std::rc::Rc<crate::ListCall>>,
    /// First-person hand state per slot for the frame being received.
    pending_hands: [Option<crate::first_person::Hand>; 2],
    /// Hand-tagged model poses for the frame being received.
    pending_hand_poses: Vec<(std::sync::Arc<crate::entity_models::Instance>, Mat4, Option<u32>)>,
    /// Hand FOV of the published frame; 0 when it drew no hand.
    hand_fov: f32,
    /// Pose bodies by the content id Java stamped them with, plus the last
    /// root/position they drew at — the target of TAG_MATRIX_MODEL_POSE_SAME
    /// and TAG_MATRIX_MODEL_POSE_REPEAT. An id Rust never received (or evicted)
    /// is a counted miss, never a wrong body.
    pose_bodies: FxHashMap<u32, PoseBody>,
    pose_frame: u64,
    /// Repeats whose key had no cached body (stats window).
    pose_misses: u32,
    /// Latest complete shadow per entity, the referent of tag 79. Reset with
    /// the rest of `Entities`; an unknown repeat is counted, never guessed.
    shadows: FxHashMap<u32, std::rc::Rc<crate::entity_shadow::Shadow>>,
    shadow_misses: u32,
    /// Stable-camera pose draw-cache hits and eligible misses (stats window).
    pose_draw_hits: u32,
    pose_draw_misses: u32,
    /// Invalid GUI records reported so far (the first few are logged).
    invalid_gui_logs: u32,
    /// GUI commands kept per retained segment (TAG_GUI_SEGMENT), and where
    /// the segment being recorded starts in the pending command list.
    gui_segments: FxHashMap<u32, Vec<crate::gui::Command>>,
    gui_segment_start: Option<(u32, usize)>,
    /// Selection box of the last complete frame (drawn by a dedicated fat-line
    /// pass, not the shared list-call pipeline, for 2 px line width).
    selection: Option<crate::selection_box::SelectionBox>,
    /// Vanilla precipitation of the last complete frame (semantic weather feed).
    weather: Option<crate::weather::Weather>,
    /// Native main-menu panorama for the frame being received / last frame.
    pending_panorama: Option<crate::panorama::Params>,
    panorama: Option<crate::panorama::Params>,
    /// Face resource locations of the frame being received / last frame.
    pending_panorama_faces: Vec<String>,
    panorama_faces: Vec<String>,
    sequence: u64,
    published: Option<Snapshot>,
    /// Pieces of a reset's old state, dropped a chunk per drain: the entity
    /// tables hold tens of thousands of allocations and a single drop stalls
    /// the frame by ~100 ms.
    trash: std::collections::VecDeque<Box<dyn std::any::Any>>,
}

/// Whether two list part sequences hold identical geometry.
fn same_lists(a: &[crate::GlList], b: &[crate::GlList]) -> bool {
    a.len() == b.len() && a.iter().zip(b).all(|(a, b)| {
        a.mode == b.mode && a.vertices == b.vertices && a.stride == b.stride
            && a.elements == b.elements && a.bytes == b.bytes
    })
}

impl Entities {
    /// Returns a mesh handle for generated geometry: the existing one when an
    /// identical list is already live (or queued this frame), else a new handle
    /// with the list queued for upload.
    fn intern_generated(&mut self, mut list: crate::GlList) -> u32 {
        use std::hash::{Hash, Hasher};
        let mut hasher = rustc_hash::FxHasher::default();
        (list.mode, list.vertices, list.stride, &list.elements, &list.bytes).hash(&mut hasher);
        let hash = hasher.finish();
        if let Some(&id) = self.generated.get(&hash) {
            let same = |parts: &Vec<crate::GlList>| same_lists(parts, std::slice::from_ref(&list));
            if self.pending_lists.get(&id).or_else(|| self.lists.get(&id)).is_some_and(same) {
                self.generated_used.insert(id);
                return id;
            }
        }
        let id = GLYPH_MESH_BASE.wrapping_add(self.next_glyph_mesh);
        self.next_glyph_mesh = self.next_glyph_mesh.wrapping_add(1);
        list.id = id;
        self.generated.insert(hash, id);
        self.generated_used.insert(id);
        self.pending_lists.insert(id, vec![list]);
        id
    }

    /// Retain a superseded frame's shadow as a repeat referent without paying
    /// to generate and queue geometry whose frame will never present.
    fn cache_shadow(&mut self, shadow: Box<crate::entity_shadow::Shadow>) {
        let shadow = std::rc::Rc::new(*shadow);
        self.shadows.insert(shadow.entity, shadow);
    }

    /// Queue one retained shadow for the in-flight frame when it is visible on
    /// the surface entity pass. Geometry is interned like generated GUI meshes.
    fn push_shadow(&mut self, shadow: &std::rc::Rc<crate::entity_shadow::Shadow>) {
        if let Some(camera) = self.pending_camera
            && self.pending_fbo.is_none()
            && !shadow.quads.is_empty()
        {
            let mesh = self.intern_generated(shadow.mesh());
            self.pending.push(EntityDraw::Call(std::rc::Rc::new(shadow.call(camera, mesh))));
        }
    }

    /// Returns a shared `Rc` for a draw record identical to an earlier one.
    /// Java's state dedup re-sends byte-identical draw bodies every frame; a
    /// stable pointer lets `GuiRenderer`'s slot cache skip the uniform rebuild.
    /// Fingerprint hits are content-verified, so a collision only costs a miss.
    fn intern_draw(&mut self, draw: crate::gui::Draw) -> std::rc::Rc<crate::gui::Draw> {
        let fp = draw.fingerprint();
        if let Some(rc) = self
            .gui_draw_intern
            .get(&fp)
            .and_then(|weak| weak.upgrade())
            .filter(|rc| **rc == draw)
        {
            return rc;
        }
        let rc = std::rc::Rc::new(draw);
        if self.gui_draw_intern.len() >= 4096 {
            self.gui_draw_intern.retain(|_, weak| weak.strong_count() > 0);
        }
        if self.gui_draw_intern.len() < 4096 {
            self.gui_draw_intern
                .insert(fp, std::rc::Rc::downgrade(&rc));
        }
        rc
    }

    #[cfg(test)]
    fn apply(&mut self, update: Update) -> Option<Update> {
        self.apply_received(update, Instant::now())
    }

    /// Draws destined for the surface entity pass; FBO-bound frames route their
    /// captures to the FBO lanes instead (a leaked entity record there would
    /// paint the FBO's content onto the screen).
    fn surface_entity_pass(&self) -> bool {
        self.pending_camera.is_some() && self.pending_fbo.is_none()
    }

    fn emit_pose(&mut self, pose: std::sync::Arc<crate::entity_models::Instance>, root: Mat4, body: u32) {
        if crate::first_person::HAND_ENTITY.contains(&pose.entity) {
            self.pending_hand_poses.push((pose, root, Some(body)));
        } else if self.surface_entity_pass() {
            self.pending.push(EntityDraw::MatrixModel(pose, root, Some(body)));
        }
    }

    fn ensure_pose_node_matrices(pose_bodies: &mut FxHashMap<u32, PoseBody>, body: u32,
        instance: &std::sync::Arc<crate::entity_models::Instance>,
    ) {
        if let Some(cached) = pose_bodies.get_mut(&body)
            && std::sync::Arc::ptr_eq(&cached.instance, instance)
            && cached.reused
            && cached.node_matrices.is_none()
        {
            cached.node_matrices = Some(cached.instance.parts.iter().map(|part| part.matrix())
                .collect::<Vec<_>>().into_boxed_slice());
        }
    }

    fn apply_pose_repeat(&mut self, body: u32) {
        let frame = self.pose_frame;
        let pose = self.pose_bodies.get_mut(&body).map(|cached| {
            cached.used = frame;
            cached.reused = true;
            (cached.instance.clone(), cached.root)
        });
        match pose {
            Some((p, root)) => self.emit_pose(p, root, body),
            None => self.pose_misses += 1,
        }
    }

    fn apply_pose_node_delta(&mut self, base_body: u32, body: u32, model: u32, entity: u32,
        placement: Option<crate::entity_models::PlacementEdit>, edits: Vec<crate::entity_models::NodeEdit>,
    ) {
        let frame = self.pose_frame;
        let base = self.pose_bodies.get_mut(&base_body).and_then(|cached| {
            if cached.instance.model != model || cached.instance.entity != entity {
                return None;
            }
            let mut position = cached.instance.position;
            let mut root = cached.root;
            if let Some(placement) = placement
                && !placement.apply(&mut position, &mut root)
            {
                return None;
            }
            cached.used = frame;
            Some((cached.instance.material, position, root, cached.instance.parts.clone()))
        });
        let Some((material, position, root, parts)) = base else {
            self.pose_misses += 1;
            return;
        };
        let mut edited = parts.as_ref().clone();
        for edit in &edits {
            let applied = match edited.get_mut(edit.node as usize) {
                Some(transform) => edit.apply(transform),
                None => false,
            };
            if !applied {
                self.pose_misses += 1;
                return;
            }
        }
        let inherited = self.pose_bodies.get_mut(&base_body)
            .and_then(|cached| cached.node_matrices.take());
        let inherited_len = inherited.as_ref().map(|matrices| matrices.len());
        let mut matrices = match inherited {
            Some(matrices) if inherited_len == Some(edited.len()) => matrices.into_vec(),
            _ => edited.iter().map(|part| part.matrix()).collect(),
        };
        if inherited_len == Some(edited.len()) {
            for edit in edits.iter().filter(|edit| edit.mask & 0x1ff != 0) {
                let node = edit.node as usize;
                if let Some(matrix) = matrices.get_mut(node) {
                    *matrix = edited[node].matrix();
                }
            }
        }
        let pose = Arc::new(crate::entity_models::Instance {
            model, entity, position, material, parts: Arc::new(edited),
        });
        let mut pose_body = PoseBody::new(pose.clone(), frame, root);
        pose_body.node_matrices = Some(matrices.into_boxed_slice());
        self.pose_bodies.insert(body, pose_body);
        self.emit_pose(pose, root, body);
    }

    fn apply_received(&mut self, update: Update, received: Instant) -> Option<Update> {
        match update {
            Update::EntityFire(fire) => {
                if self.surface_entity_pass() {
                    self.pending.push(EntityDraw::Fire(fire));
                }
            }
            Update::SelectionBox(selection) => {
                if self.surface_entity_pass() {
                    self.pending.push(EntityDraw::SelectionBox(selection));
                }
            }
            Update::Weather(weather) => {
                if self.surface_entity_pass() {
                    self.pending.push(EntityDraw::Weather(weather));
                }
            }
            Update::EntityModel(model) => {
                if self.models.contains_key(&model.id) || self.pending_models.contains_key(&model.id) {
                    set_error(format!("entity model {} must use a new handle for replacement", model.id));
                } else {
                    self.pending_models.insert(model.id, model);
                }
            }
            Update::FirstPerson(hand) => self.pending_hands[hand.slot as usize] = Some(hand),
            Update::MatrixModelPose(body, pose, root) => {
                // Every full pose stores its body under the stamped id —
                // content-addressed, so a later SAME can't pick up a body
                // meant for a different slot.
                let pose = std::sync::Arc::new(pose);
                self.pose_bodies.insert(body, PoseBody::new(pose.clone(), self.pose_frame, root));
                self.emit_pose(pose, root, body);
            }
            Update::MatrixModelPoseSharedMaterial { base_body, body, model, entity, position, root, parts } => {
                let frame = self.pose_frame;
                let material = self.pose_bodies.get_mut(&base_body).and_then(|cached| {
                    (cached.instance.model == model && cached.instance.entity == entity).then(|| {
                        cached.used = frame;
                        cached.instance.material
                    })
                });
                match material {
                    Some(material) => {
                        let pose = std::sync::Arc::new(crate::entity_models::Instance { model, entity, position, material, parts });
                        self.pose_bodies.insert(body, PoseBody::new(pose.clone(), frame, root));
                        self.emit_pose(pose, root, body);
                    }
                    None => self.pose_misses += 1,
                }
            }
            Update::MatrixModelPoseSharedParts { base_body, body, model, entity, position, root, material } => {
                let frame = self.pose_frame;
                let parts = self.pose_bodies.get_mut(&base_body).and_then(|cached| {
                    (cached.instance.model == model && cached.instance.entity == entity).then(|| {
                        cached.used = frame;
                        cached.instance.parts.clone()
                    })
                });
                match parts {
                    Some(parts) => {
                        let pose = std::sync::Arc::new(crate::entity_models::Instance { model, entity, position, material, parts });
                        self.pose_bodies.insert(body, PoseBody::new(pose.clone(), frame, root));
                        self.emit_pose(pose, root, body);
                    }
                    None => self.pose_misses += 1,
                }
            }
            Update::MatrixModelPoseNodeDelta { base_body, body, model, entity, edits } => {
                self.apply_pose_node_delta(base_body, body, model, entity, None, edits);
            }
            Update::MatrixModelPoseMovedNodeDelta { base_body, body, model, entity, placement, edits } => {
                self.apply_pose_node_delta(base_body, body, model, entity, Some(placement), edits);
            }
            Update::MatrixModelPoseSame { body, position, root } => {
                let frame = self.pose_frame;
                let pose = self.pose_bodies.get_mut(&body).map(|cached| {
                    cached.used = frame;
                    cached.reused = true;
                    std::sync::Arc::make_mut(&mut cached.instance).position = position;
                    cached.root = root;
                    cached.instance.clone()
                });
                match pose {
                    Some(p) => self.emit_pose(p, root, body),
                    None => self.pose_misses += 1,
                }
            }
            Update::MatrixModelPosePlace { body, edit } => {
                let frame = self.pose_frame;
                let pose = self.pose_bodies.get_mut(&body).and_then(|cached| {
                    let mut position = cached.instance.position;
                    let mut root = cached.root;
                    if !edit.apply(&mut position, &mut root) {
                        return None;
                    }
                    cached.used = frame;
                    cached.reused = true;
                    std::sync::Arc::make_mut(&mut cached.instance).position = position;
                    cached.root = root;
                    Some((cached.instance.clone(), cached.root))
                });
                match pose {
                    Some((p, root)) => self.emit_pose(p, root, body),
                    None => self.pose_misses += 1,
                }
            }
            Update::MatrixModelPoseRepeat { body } => self.apply_pose_repeat(body),
            Update::MatrixModelPoseRepeatBatch(bodies) => {
                for body in bodies {
                    self.apply_pose_repeat(body);
                }
            }
            Update::EntityTexture(id, texture) => self.textures.begin(id, texture),
            Update::EntityTextureData(id, offset, bytes) => {
                if let Err(err) = self.textures.append(id, offset, &bytes) {
                    set_error(err);
                }
            }
            Update::EntityTextureDelete(id) => {
                self.textures.delete(id);
                self.fbo_dims.remove(&id);
            }
            Update::FboTexture { handle, width, height } => {
                self.fbo_dims.insert(handle, (width, height));
            }
            Update::FboBegin(handle) => self.pending_fbo = Some(handle),
            Update::FboEnd => self.pending_fbo = None,
            Update::EntityTextureRegion(region) => {
                let id = region.id;
                if let Err(err) = self.textures.region(region) {
                    // A missing definition spams once per animated-sprite tick —
                    // keep the first few per id and a running total instead.
                    let seen = self.region_errors.entry(id).or_insert(0);
                    *seen += 1;
                    if *seen <= 4 || (*seen).is_multiple_of(4096) {
                        set_error(format!("{err} (x{seen})"));
                    }
                }
            }
            Update::GlListReset(id) => {
                self.pending_lists.insert(id, Vec::new());
            }
            Update::GlList(list) => self.pending_lists.entry(list.id).or_default().push(list),
            Update::FrameBegin(camera) => {
                self.frame_begins += 1;
                self.abandoned_gui += self.pending_gui.len() as u32;
                if (!self.pending_gui.is_empty() || self.gui_segment_start.is_some())
                    && self.frame_anomaly_logs < 20
                {
                    self.frame_anomaly_logs += 1;
                    log::info!(target: "rustvulkan",
                        "frame begin found {} uncommitted gui commands, seg open={} (prior frame never ended)",
                        self.pending_gui.len(), self.gui_segment_start.is_some());
                }
                self.pending.clear();
                self.pending_gui.clear();
                self.gui_segment_start = None;
                self.pending_fbo = None;
                self.pending_fbo_gui.clear();
                self.pending_post_effect = 0;
                self.pending_outline.clear();
                self.pending_hands = [None, None];
                self.pending_hand_poses.clear();
                self.pose_frame += 1;
                if self.pose_frame % 512 == 0 {
                    // Dead entities' bodies age out — a missed id just makes
                    // the next SAME a counted miss until Java resends it.
                    let now = self.pose_frame;
                    self.pose_bodies.retain(|_, cached| now - cached.used < 1024);
                }
                self.pending_panorama = None;
                // Generated meshes stay in `lists` until this frame commits:
                // the ones it reuses keep their GPU buffers.
                self.generated_used.clear();
                self.call_owner = 0;
                self.pending_camera = Some(camera);
            }
            Update::PostEffect(id) => {
                if self.pending_camera.is_some() {
                    self.pending_post_effect = id;
                }
            }
            Update::ListCall(call) => {
                let call = std::rc::Rc::new(call);
                self.pending_call_same.insert((self.call_owner, call.list), call.clone());
                if self.surface_entity_pass() {
                    if call.state.flags & crate::entity_state::OUTLINE != 0 {
                        self.pending_outline.push(call);
                    } else {
                        self.pending.push(EntityDraw::Call(call));
                    }
                }
            }
            Update::ListCallSame(list) => {
                if let Some(call) = self.pending_call_same.get(&(self.call_owner, list)) {
                    if self.surface_entity_pass() {
                        if call.state.flags & crate::entity_state::OUTLINE != 0 {
                            self.pending_outline.push(call.clone());
                        } else {
                            self.pending.push(EntityDraw::Call(call.clone()));
                        }
                    }
                } else {
                    self.same_miss += 1;
                }
            }
            Update::EntityShadow(shadow) => {
                let shadow = std::rc::Rc::new(*shadow);
                self.shadows.insert(shadow.entity, shadow.clone());
                self.push_shadow(&shadow);
            }
            Update::EntityShadowRepeat(entity) => {
                if let Some(shadow) = self.shadows.get(&entity).cloned() {
                    self.push_shadow(&shadow);
                } else {
                    self.shadow_misses += 1;
                }
            }
            Update::EntityLeash(leash) => {
                // Still endpoints intern to the same ribbons — the moving case
                // pays one ~4.6 KB hash + upload per frame.
                if let Some(camera) = self.pending_camera && self.pending_fbo.is_none() {
                    let mesh = self.intern_generated(leash.mesh());
                    self.pending.push(EntityDraw::Call(std::rc::Rc::new(leash.call(camera, mesh))));
                }
            }
            Update::Nameplate(plate) => {
                // An unchanged name interns to the same glyph mesh; the shared
                // FontMetrics expands pen-space quads exactly like GUI text.
                if let (Some(camera), Some(metrics)) = (self.pending_camera, self.font_metrics.clone())
                    && self.pending_fbo.is_none()
                    && let Some(list) = plate.mesh(&metrics)
                {
                    let mesh = self.intern_generated(list);
                    self.pending.push(EntityDraw::Call(std::rc::Rc::new(plate.call(camera, mesh))));
                }
            }
            // u32::MAX: Java dropped its replay cache (bounded); drop ours too.
            Update::CallOwner(u32::MAX) => self.pending_call_same.clear(),
            Update::CallOwner(owner) => self.call_owner = owner,
            Update::ListCallModelview(list, modelview) => {
                // Becomes the new last call, so later SAME/MV records build on it.
                if let Some(last) = self.pending_call_same.get(&(self.call_owner, list)) {
                    let call = std::rc::Rc::new(crate::ListCall { modelview, ..**last });
                    self.pending_call_same.insert((self.call_owner, list), call.clone());
                    if self.surface_entity_pass() {
                        if call.state.flags & crate::entity_state::OUTLINE != 0 {
                            self.pending_outline.push(call);
                        } else {
                            self.pending.push(EntityDraw::Call(call));
                        }
                    }
                } else {
                    self.same_miss += 1;
                }
            }
            Update::GuiDraw(draw) => {
                // Store unconditionally — SAME lookups must find any record the
                // feed ever emitted, including ones dropped by camera/validity
                // gating (a record first written during a camera-less frame would
                // otherwise make every later SAME miss forever).
                // Interned: identical records reuse one `Rc` so pointer-keyed
                // caches (uniform slots) stay stable across frames.
                let draw = self.intern_draw(*draw);
                self.pending_gui_same.insert(draw.mesh, draw.clone());
                if self.pending_camera.is_some() && draw.valid() {
                    self.push_gui(crate::gui::Command::Draw(draw));
                } else if !draw.valid() && self.invalid_gui_logs < 4 {
                    self.invalid_gui_logs += 1;
                    log::warn!(target: "rustvulkan", "GUI draw rejected as invalid: {draw:?}");
                }
            }
            Update::GuiDrawSame(mesh) => {
                if let Some(draw) = self.pending_gui_same.get(&mesh) {
                    if self.pending_camera.is_some() && draw.valid() {
                        self.push_gui(crate::gui::Command::Draw(draw.clone()));
                        self.same_push += 1;
                    } else {
                        self.same_skip += 1;
                    }
                } else {
                    self.same_miss += 1;
                }
            }
            Update::GuiText(draw, glyphs) => {
                if self.pending_camera.is_some() && self.font_metrics.is_some() && draw.valid_body() {
                    let draw = self.intern_draw(*draw);
                    self.push_gui(crate::gui::Command::Text(
                        draw, std::rc::Rc::new(glyphs)));
                }
            }
            Update::FontMetrics(metrics) => {
                log::info!(target: "rustvulkan", "font metrics received ({} ascii widths)", metrics.char_width.len());
                self.font_metrics = Some(std::rc::Rc::from(metrics));
            }
            Update::Particles(draw, basis, particles) => {
                if self.pending_camera.is_some() {
                    if let Some(list) = crate::gui_particles::list(0, &basis, &particles) {
                        let id = self.intern_generated(list);
                        let mut draw = *draw;
                        draw.mesh = id;
                        if draw.valid() {
                            let draw = self.intern_draw(draw);
                            self.push_gui(crate::gui::Command::Draw(draw));
                        }
                    }
                }
            }
            Update::GuiRects(draw, kind, rects) => {
                if self.pending_camera.is_some() {
                    if let Some(list) = crate::gui_rects::list(0, kind, &draw, &rects) {
                        let id = self.intern_generated(list);
                        let mut draw = *draw;
                        draw.mesh = id;
                        crate::gui_rects::apply_state(kind, &mut draw);
                        if draw.valid() {
                            let draw = self.intern_draw(draw);
                            self.push_gui(crate::gui::Command::Draw(draw));
                        } else if self.invalid_gui_logs < 4 {
                            // A record Java cancelled vanilla for must not vanish silently.
                            self.invalid_gui_logs += 1;
                            log::warn!(target: "rustvulkan", "GUI rect run (kind {kind}) rejected as invalid: {draw:?}");
                        }
                    }
                }
            }
            Update::GuiPanorama(draw, params, faces) => {
                self.pending_panorama_faces = faces;
                // The final quad is a GUI draw in stream order; the cube/blur
                // passes render offscreen before the frame's main pass.
                if self.pending_camera.is_some() {
                    let id = self.intern_generated(crate::panorama::final_quad(0, params));
                    let mut draw = *draw;
                    draw.mesh = id;
                    crate::panorama::final_state(&mut draw);
                    if draw.valid() {
                        self.pending_panorama = Some(params);
                        let draw = self.intern_draw(draw);
                        self.push_gui(crate::gui::Command::Draw(draw));
                    }
                }
            }
            Update::GuiSegment { op, id } => match op {
                // Segments live in the main command list only (no FBO lane).
                0 => self.gui_segment_start = self.pending_fbo.is_none().then(|| (id, self.pending_gui.len())),
                1 => {
                    // Re-capture wins when it ran: an FBO lane opening mid-record
                    // routed the draws elsewhere — keep the previously-kept set
                    // rather than replacing it with a partially-captured range.
                    if let Some((open, start)) = self.gui_segment_start.take()
                        && open == id && self.pending_fbo.is_none() && start <= self.pending_gui.len()
                    {
                        self.gui_segments.insert(id, self.pending_gui[start..].to_vec());
                    }
                }
                _ => {
                    // Kept commands are main-lane content (the record only runs
                    // with the lane closed); replay them regardless of the lane
                    // currently open — gating on it made a mod's mid-frame FBO
                    // bind drop a whole segment for one frame.
                    if self.pending_camera.is_some()
                        && let Some(kept) = self.gui_segments.get(&id)
                    {
                        for command in kept {
                            // Generated meshes stay live while a kept command draws them.
                            if let crate::gui::Command::Draw(draw) | crate::gui::Command::Text(draw, _) = command
                                && self.generated_live.contains(&draw.mesh)
                            {
                                self.generated_used.insert(draw.mesh);
                            }
                        }
                        self.pending_gui.extend(kept.iter().cloned());
                    } else if self.seg_miss_logs < 20 {
                        self.seg_miss_logs += 1;
                        log::info!(target: "rustvulkan",
                            "gui segment {id} replay dropped (kept={}, camera={})",
                            self.gui_segments.contains_key(&id), self.pending_camera.is_some());
                    }
                }
            },
            Update::GuiClear(clear) => {
                if self.pending_camera.is_some() && clear.valid() {
                    self.gui_clears += 1;
                    self.push_gui(crate::gui::Command::Clear(clear));
                } else {
                    self.gui_clears_skip += 1;
                }
            }
            Update::FrameEnd => {
                self.frame_ends += 1;
                let now = std::time::Instant::now();
                if self.same_log_at.map_or(true, |at| now >= at)
                    && self.same_push + self.same_skip + self.same_miss
                        + self.gui_clears + self.gui_clears_skip > 0 {
                    self.same_log_at = Some(now + std::time::Duration::from_secs(3));
                    if debug_enabled("stats") {
                        log::info!(target: "rustvulkan", "gui same: {} pushed, {} skipped (camera/valid), {} missed, {} clears ({} skipped), {} abandoned, frames {}/{}",
                            self.same_push, self.same_skip, self.same_miss,
                            self.gui_clears, self.gui_clears_skip, self.abandoned_gui,
                            self.frame_begins, self.frame_ends);
                    }
                    self.same_push = 0;
                    self.same_skip = 0;
                    self.same_miss = 0;
                    self.gui_clears = 0;
                    self.gui_clears_skip = 0;
                    self.abandoned_gui = 0;
                    self.frame_begins = 0;
                    self.frame_ends = 0;
                }
                if let Some(camera) = self.pending_camera.take() {
                    self.gui.clear();
                    self.gui.append(&mut self.pending_gui);
                    // Probe: a one-frame overlay drop reads as a whole-screen
                    // brightness pulse — count committed-command collapses.
                    let glen = self.gui.len();
                    let fbo_len: usize = self.pending_fbo_gui.values().map(|v| v.len()).sum();
                    if self.last_gui_len > 50 && glen * 2 < self.last_gui_len && self.gui_collapse_logs < 20 {
                        self.gui_collapse_logs += 1;
                        // Kinds: draw/text/clear — and the lane count shows
                        // whether the missing records were routed to an FBO.
                        let mut kinds = [0u32; 3];
                        for c in &self.gui {
                            kinds[match c {
                                crate::gui::Command::Draw(_) => 0,
                                crate::gui::Command::Text(..) => 1,
                                crate::gui::Command::Clear(_) => 2,
                            }] += 1;
                        }
                        log::info!(target: "rustvulkan", "gui commands collapsed {} -> {} (draw/text/clear {:?}, fbo {})",
                            self.last_gui_len, glen, kinds, fbo_len);
                    }
                    self.last_gui_len = glen;
                    self.fbo_gui = std::mem::take(&mut self.pending_fbo_gui);
                    self.post_effect = self.pending_post_effect;
                    self.frame_outline = std::mem::take(&mut self.pending_outline);
                    self.panorama = self.pending_panorama.take();
                    if self.panorama.is_some() {
                        self.panorama_faces = std::mem::take(&mut self.pending_panorama_faces);
                    }
                    self.frame.clear();
                    self.selection = None;
                    self.weather = None;
                    self.camera = camera;
                    self.commit_retained();
                    for draw in self.pending.drain(..) {
                        match draw {
                            EntityDraw::MatrixModel(pose, root, body) => {
                                if let Some(model) = self.models.get(&pose.model) {
                                    let cache_candidate = body.and_then(|body| self.pose_bodies.get(&body))
                                        .is_some_and(|cached| std::sync::Arc::ptr_eq(&cached.instance, &pose) && cached.reused);
                                    let mut replayed = false;
                                    if let Some(cached) = body.and_then(|body| self.pose_bodies.get(&body))
                                        && std::sync::Arc::ptr_eq(&cached.instance, &pose)
                                        && cached.reused
                                        && cached.draw_camera == Some(camera)
                                        && cached.draw_position == pose.position
                                        && cached.draw_root == root
                                        && let Some(draws) = cached.draws.as_deref()
                                    {
                                        self.frame.extend(draws.iter().cloned());
                                        replayed = true;
                                    }
                                    if replayed {
                                        self.pose_draw_hits += 1;
                                    } else {
                                        if cache_candidate {
                                            self.pose_draw_misses += 1;
                                        }
                                        if let Some(body) = body {
                                            Self::ensure_pose_node_matrices(&mut self.pose_bodies, body, &pose);
                                        }
                                        let node_matrices = body.and_then(|body| {
                                            let cached = self.pose_bodies.get(&body)?;
                                            std::sync::Arc::ptr_eq(&cached.instance, &pose)
                                                .then_some(cached.node_matrices.as_deref())?
                                        });
                                        let start = self.frame.len();
                                        let result = match node_matrices {
                                            Some(matrices) => pose.append_draws_with_node_matrices_scratch(model, camera, root, matrices, &mut self.frame, &mut self.pose_compose_scratch),
                                            None => pose.append_draws_with_root(model, camera, root, &mut self.frame),
                                        };
                                        if let Err(error) = result {
                                            set_error(error);
                                        } else if let Some(cached) = body.and_then(|body| self.pose_bodies.get_mut(&body))
                                            && std::sync::Arc::ptr_eq(&cached.instance, &pose)
                                            && cached.reused
                                        {
                                            if cached.draw_camera == Some(camera) && cached.draw_position == pose.position
                                                && cached.draw_root == root
                                            {
                                                if cached.draws.is_none() {
                                                    cached.draws = Some(self.frame[start..].to_vec().into_boxed_slice());
                                                }
                                            } else {
                                                cached.draw_camera = Some(camera);
                                                cached.draw_position = pose.position;
                                                cached.draw_root = root;
                                                cached.draws = None;
                                            }
                                        }
                                    }
                                } else {
                                    set_error(format!("unknown matrix-pose model {}", pose.model));
                                }
                            }
                            EntityDraw::Fire(fire) => {
                                if let Err(error) = fire.append_draws(camera, &mut self.frame) {
                                    set_error(error);
                                }
                            }
                            EntityDraw::SelectionBox(selection) => {
                                if selection.valid() {
                                    self.selection = Some(selection);
                                } else {
                                    set_error("invalid selection box".into());
                                }
                            }
                            EntityDraw::Weather(weather) => {
                                if weather.valid() {
                                    self.weather = Some(weather);
                                } else {
                                    set_error("invalid weather record".into());
                                }
                            }
                            EntityDraw::Call(call) => {
                                self.frame.push(call);
                            }
                        }
                    }
                    // First-person hands: vanilla's per-hand chain from game
                    // state, drawn in the hand pass (own projection, depth-forward).
                    let hands = std::mem::take(&mut self.pending_hands);
                    self.hand_fov = 0.0;
                    for (pose, root, body) in std::mem::take(&mut self.pending_hand_poses) {
                        let slot = (u32::MAX - pose.entity) as usize;
                        let (Some(Some(hand)), Some(model)) = (hands.get(slot), self.models.get(&pose.model)) else {
                            set_error(format!("first-person pose without hand state or model {}", pose.model));
                            continue;
                        };
                        let view = crate::FrameCamera { yaw: 0.0, pitch: 0.0, eye: pose.position, view: hand.matrix() };
                        let start = self.frame.len();
                        if let Some(body) = body {
                            Self::ensure_pose_node_matrices(&mut self.pose_bodies, body, &pose);
                        }
                        let node_matrices = body.and_then(|body| {
                            let cached = self.pose_bodies.get(&body)?;
                            std::sync::Arc::ptr_eq(&cached.instance, &pose)
                                .then_some(cached.node_matrices.as_deref())?
                        });
                        let result = match node_matrices {
                            Some(matrices) => pose.append_draws_with_node_matrices_scratch(model, view, root, matrices, &mut self.frame, &mut self.pose_compose_scratch),
                            None => pose.append_draws_with_root(model, view, root, &mut self.frame),
                        };
                        if let Err(error) = result {
                            set_error(error);
                            continue;
                        }
                        for call in &mut self.frame[start..] {
                            if let Some(call) = std::rc::Rc::get_mut(call) {
                                call.state.flags |= crate::entity_state::HAND;
                            }
                        }
                        self.hand_fov = hand.fov;
                    }
                    self.sequence = self.sequence.wrapping_add(1);
                    self.published = Some(Snapshot { sequence: self.sequence, received });
                } else {
                    // A camera-less End — its Begin was dropped, rejected, or
                    // a superseded End already closed the frame. Per-frame
                    // lanes are camera-gated, so their contents belong to an
                    // abandoned frame and are cleared; retained defs still
                    // commit so models, lists and textures can never get
                    // stuck behind a missing camera. `published` stays put:
                    // it tracks fresh camera-bearing frames, and pretending
                    // one arrived would hide a real stall.
                    self.abandoned_gui += self.pending_gui.len() as u32;
                    if !self.pending_gui.is_empty() && self.frame_anomaly_logs < 20 {
                        self.frame_anomaly_logs += 1;
                        log::info!(target: "rustvulkan",
                            "camera-less frame end dropped {} gui commands",
                            self.pending_gui.len());
                    }
                    self.pending.clear();
                    self.pending_gui.clear();
                    self.gui_segment_start = None;
                    self.pending_fbo = None;
                    self.fbo_gui = std::mem::take(&mut self.pending_fbo_gui);
                    self.pending_post_effect = 0;
                    self.pending_outline.clear();
                    self.pending_hands = [None, None];
                    self.pending_hand_poses.clear();
                    self.pending_panorama = None;
                    self.pending_panorama_faces.clear();
                    self.commit_retained();
                }
            }
            Update::Reset | Update::UnloadWorld => {
                // `FontRenderer` metrics are renderer state — the renderer
                // instance (and its arrays) outlives the world, and Java
                // re-sends only on change — so preserve them across the reset.
                let font_metrics = self.font_metrics.take();
                let mut textures = std::mem::take(&mut self.textures);
                let mut dropped = textures.retain_files();
                let mut old = std::mem::replace(self, Self { sequence: self.sequence, ..Self::default() });
                self.font_metrics = font_metrics;
                self.textures = textures;
                // Captured texture pixels die in the trash with everything
                // else, not serially inside this record.
                while !dropped.is_empty() {
                    let tail = dropped.split_off(dropped.len().saturating_sub(256));
                    self.trash.push_back(Box::new(tail));
                }
                // The old state frees piecemeal over the next frames — one
                // bulk drop serialises tens of thousands of deallocations
                // into a ~100 ms drain stall.
                self.trash.append(&mut old.trash);
                macro_rules! scatter {
                    ($($field:ident),*) => {$(
                        let mut batch = Vec::new();
                        for pair in std::mem::take(&mut old.$field).drain() {
                            batch.push(pair);
                            if batch.len() == 256 {
                                self.trash.push_back(Box::new(std::mem::take(&mut batch)));
                            }
                        }
                        if !batch.is_empty() {
                            self.trash.push_back(Box::new(batch));
                        }
                    )*};
                }
                scatter!(models, pending_models, lists, pending_lists, dirty_lists,
                    pending_fbo_gui, fbo_gui, fbo_dims, pending_gui_same, gui_draw_intern,
                    generated, pending_call_same, region_errors, atlas_rects, atlas_px,
                    pose_bodies, gui_segments, generated_used, generated_live);
                macro_rules! scatter_vec {
                    ($($field:ident),*) => {$(
                        let mut batch: Vec<_> = Vec::new();
                        for item in std::mem::take(&mut old.$field) {
                            batch.push(item);
                            if batch.len() == 256 {
                                self.trash.push_back(Box::new(std::mem::take(&mut batch)));
                            }
                        }
                        if !batch.is_empty() {
                            self.trash.push_back(Box::new(batch));
                        }
                    )*};
                }
                scatter_vec!(pending, pending_gui, gui, frame, frame_outline,
                    pending_outline, pending_panorama_faces, panorama_faces,
                    pending_hand_poses);
                self.trash.push_back(Box::new(old));
                return Some(Update::Reset);
            }
            other => return Some(other),
        }
        None
    }

    /// Commits retained state at frame end: textures, model defs, list defs
    /// and generated-mesh retirement. Runs for camera-less Ends too — a
    /// missing camera must never strand defs the producer already published.
    fn commit_retained(&mut self) {
        self.textures.commit();
        self.models.extend(self.pending_models.drain());
        for (id, list) in self.pending_lists.drain() {
            if list.is_empty() {
                self.lists.remove(&id);
            } else if self.lists.get(&id).is_some_and(|held| same_lists(held, &list)) {
                // Resent unchanged (the loading screen redraws its quads):
                // keep the GPU copy instead of re-uploading it.
                continue;
            } else {
                self.lists.insert(id, list);
            }
            self.dirty_lists.insert(id);
        }
        // Retire generated meshes this frame no longer draws. A stored GUI
        // segment's commands still draw their meshes on replay — keep them
        // live while the segment survives, or a screen switching away and
        // back replays dead mesh ids (replay itself doesn't re-intern).
        let mut used = std::mem::take(&mut self.generated_used);
        for kept in self.gui_segments.values() {
            for command in kept {
                if let crate::gui::Command::Draw(draw) | crate::gui::Command::Text(draw, _) = command {
                    used.insert(draw.mesh);
                }
            }
        }
        for id in self.generated_live.drain() {
            if !used.contains(&id) {
                self.lists.remove(&id);
            }
        }
        self.generated.retain(|_, id| used.contains(id));
        self.generated_live.clone_from(&used);
        self.generated_used = used;
    }

    /// Routes a GUI command into the open FBO lane, or the surface pass when
    /// no lane is live — `TAG_FBO_BEGIN`/`END` brackets redirect records.
    fn push_gui(&mut self, command: crate::gui::Command) {
        if let Some(handle) = self.pending_fbo {
            self.pending_fbo_gui.entry(handle).or_default().push(command);
        } else {
            self.pending_gui.push(command);
        }
    }
}

struct GpuMesh {
    /// Solid and cutout layers (`None` when the section has none).
    opaque: Option<OpaqueMesh>,
    translucent: Option<TranslucentMesh>,
    /// Present while either layer is `Pending`: dropping it decrements the
    /// shared pending count however the mesh dies (promotion, unload, reset,
    /// re-upload), so the promotion sweep can skip itself at zero.
    pending: Option<PendingGuard>,
}

/// Keeps `Gpu::pending_meshes` exact: created with a `Pending` mesh layer,
/// destroyed with it.
struct PendingGuard(Arc<AtomicU32>);

impl Drop for PendingGuard {
    fn drop(&mut self) { self.0.fetch_sub(1, Ordering::Relaxed); }
}

/// Whether `mesh` still holds an unpromoted `Pending` layer in either slot.
fn has_pending(mesh: &GpuMesh) -> bool {
    matches!(mesh.opaque, Some(OpaqueMesh::Pending(..)))
        || mesh.translucent.as_ref().is_some_and(|t| matches!(t.storage, TranslucentDraw::Pending(..)))
}

/// Section meshes built but not uploaded yet (the frame's upload budget ran
/// out, or a parallel batch outran it): reused next frame unless the world
/// changes. Bounded by `MAX_DEFERRED_MESH_BYTES` in total.
#[derive(Default)]
struct DeferredMesh {
    pending: FxHashMap<IVec3, crate::world::Mesh>,
    bytes: usize,
    hits: u64,
}

fn mesh_capacity_bytes(mesh: &crate::world::Mesh) -> usize {
    mesh.opaque.capacity() * size_of::<[Vertex; 4]>() + mesh.translucent.capacity() * size_of::<Vertex>()
}

impl DeferredMesh {
    fn contains(&self, pos: IVec3) -> bool {
        self.pending.contains_key(&pos)
    }

    fn take(&mut self, pos: IVec3) -> Option<crate::world::Mesh> {
        let mesh = self.pending.remove(&pos)?;
        self.bytes -= mesh_capacity_bytes(&mesh);
        self.hits += 1;
        Some(mesh)
    }

    /// Keeps `mesh` if it fits the total bound (replacing an older one for `pos`).
    fn store(&mut self, pos: IVec3, mesh: crate::world::Mesh) {
        if let Some(old) = self.pending.remove(&pos) {
            self.bytes -= mesh_capacity_bytes(&old);
        }
        let bytes = mesh_capacity_bytes(&mesh);
        if self.bytes + bytes <= MAX_DEFERRED_MESH_BYTES {
            self.bytes += bytes;
            self.pending.insert(pos, mesh);
        }
    }

    /// Hands the pending map to the caller so the mesh data can die off the
    /// render thread (reset dealloc is offloaded — see `apply_update`).
    fn invalidate(&mut self) -> FxHashMap<IVec3, crate::world::Mesh> {
        self.bytes = 0;
        std::mem::take(&mut self.pending)
    }

    /// Drops the prebuilt mesh for `pos` (its section changed).
    fn discard(&mut self, pos: IVec3) {
        if let Some(mesh) = self.pending.remove(&pos) {
            self.bytes -= mesh_capacity_bytes(&mesh);
        }
    }

    fn bytes(&self) -> usize {
        self.bytes
    }
}

/// An asset image from the world's store (inline mode) or the render-side
/// file map Java filled via `TAG_ASSET_FILE` records (world-thread mode).
fn asset_image(world: &World, files: &FxHashMap<String, Arc<Vec<u8>>>, threaded: bool, path: &str)
    -> Option<Image> {
    crate::atlas::decode_png(&asset_bytes(world, files, threaded, path)?).ok()
}

/// Raw asset bytes from the same store `asset_image` uses (`.png.mcmeta`
/// sidecars resolve through this path).
fn asset_bytes(world: &World, files: &FxHashMap<String, Arc<Vec<u8>>>, threaded: bool, path: &str)
    -> Option<Vec<u8>> {
    if !threaded {
        return world.asset_bytes(path);
    }
    files.get(path).map(|bytes| (**bytes).clone())
}

/// Presence check through the same split `asset_bytes` reads — no byte copy.
fn asset_staged(world: &World, files: &FxHashMap<String, Arc<Vec<u8>>>, threaded: bool, path: &str)
    -> bool {
    if !threaded {
        world.has_asset(path)
    } else {
        files.contains_key(path)
    }
}

/// The `model_bake::AssetIo` the state bake runs against: asset files through
/// `asset_bytes`; sprite pixels as override `TAG_ATLAS_SPRITE` frames first,
/// then the PNG's frame 0 — the same pixels Java's `spriteOpaque` scans.
/// Results are cached per sprite name for the layout's lifetime.
struct StateSpriteIo<'a> {
    world: &'a World,
    files: &'a FxHashMap<String, Arc<Vec<u8>>>,
    overrides: &'a FxHashMap<String, crate::atlas::SpriteOverride>,
    dims: &'a FxHashMap<String, (u32, u32)>,
    threaded: bool,
    cache: &'a mut FxHashMap<String, Option<std::rc::Rc<(Vec<u8>, u32, u32)>>>,
}

impl crate::model_bake::AssetIo for StateSpriteIo<'_> {
    fn asset(&mut self, path: &str) -> Option<Vec<u8>> {
        asset_bytes(self.world, self.files, self.threaded, path)
    }

    fn sprite_pixels(&mut self, name: &str) -> Option<std::rc::Rc<(Vec<u8>, u32, u32)>> {
        if let Some(hit) = self.cache.get(name) {
            return hit.clone();
        }
        let found = (|| {
            if let Some(&(w, h)) = self.dims.get(name)
                && let Some(sent) = self.overrides.get(name)
                && sent.width == w
                && sent.height == h
            {
                return Some(std::rc::Rc::new((sent.first_frame().rgba, w, h)));
            }
            let (ns, rel) = name.split_once(':').unwrap_or(("minecraft", name));
            let img = self
                .asset(&format!("assets/{ns}/textures/{rel}.png"))
                .and_then(|b| crate::atlas::decode_png(&b).ok())?;
            let h = self.dims.get(name).map(|&(_, h)| h).unwrap_or(img.height);
            Some(std::rc::Rc::new((img.rgba, img.width, h)))
        })();
        self.cache.insert(name.to_string(), found.clone());
        found
    }
}

/// Worker threads for section meshing. Up to 8 threads it leaves one for the
/// render thread; on wider machines it leaves four for Java's client, server,
/// netty and GC — meshing is bursty and idle workers cost nothing.
pub(crate) fn mesh_workers() -> usize {
    let n = std::thread::available_parallelism().map_or(1, |n| n.get());
    if n >= 12 {
        (n - 4).min(12)
    } else {
        (n - 1).clamp(1, 8)
    }
}

/// Builds the meshes for `positions` on worker threads (in order). Meshing only
/// reads the world, so sections split across threads with no locking. Sections
/// vary hugely in cost (uniform stone vs a dense flower forest), so workers
/// pull indices off a shared counter instead of taking a fixed slice — one
/// heavy region can't stall the batch while the rest idle. Indices come in
/// bursts so neighbouring sections still tend to land on the same worker.
pub(crate) fn mesh_parallel(world: &World, positions: &[IVec3]) -> Vec<crate::world::Mesh> {
    use std::sync::atomic::{AtomicUsize, Ordering};
    let workers = mesh_workers();
    if positions.len() <= 1 || workers == 1 {
        return positions.iter().map(|&pos| world.mesh(pos)).collect();
    }
    let next = AtomicUsize::new(0);
    const BURST: usize = 4;
    std::thread::scope(|scope| {
        let parts: Vec<_> = (0..workers.min(positions.len()))
            .map(|_| scope.spawn(|| {
                let mut done = Vec::new();
                loop {
                    let base = next.fetch_add(BURST, Ordering::Relaxed);
                    if base >= positions.len() {
                        break;
                    }
                    let end = (base + BURST).min(positions.len());
                    for (i, &pos) in positions[base..end].iter().enumerate() {
                        done.push((base + i, world.mesh(pos)));
                    }
                }
                done
            }))
            .collect();
        let mut slots: Vec<Option<crate::world::Mesh>> = std::iter::repeat_with(|| None).take(positions.len()).collect();
        for part in parts {
            for (i, mesh) in part.join().expect("section mesh worker panicked") {
                slots[i] = Some(mesh);
            }
        }
        slots.into_iter().map(|s| s.expect("every position was claimed")).collect()
    })
}

enum OpaqueMesh {
    Individual(wgpu::Buffer, wgpu::Buffer, u32),
    Pooled(Allocation),
    /// Uploaded but never drawn yet: CPU vertices only, no GPU buffers or
    /// arena space. Holds the previous lease when a rebuilt section was
    /// pooled, so promotion can reuse it. Never-rendered sections stay this
    /// way forever. The u8 counts frames a *visible* section spent waiting on
    /// staging; at `PENDING_FRAMES` it degrades to dedicated buffers so a
    /// saturated stream can't hold a terrain hole open.
    Pending(Vec<[crate::world::GpuVertex; 4]>, Option<Allocation>, u8),
}

/// Frames a visible pending layer retries the arena before falling back to
/// per-section buffers. Bounds the draw-nothing hole to ~4 frames while still
/// preferring arena promotion under transient staging pressure.
const PENDING_FRAMES: u8 = 4;

impl OpaqueMesh {
    fn allocation(&self) -> Option<&Allocation> {
        match self {
            Self::Pooled(a) => Some(a),
            // A remeshing pooled section keeps its lease: the command list may
            // keep drawing the previous (stale but valid) geometry while the
            // replacement waits for staging, instead of opening a hole.
            Self::Pending(_, a, _) => a.as_ref(),
            Self::Individual(..) => None,
        }
    }

    fn draw(&self, pass: &mut wgpu::RenderPass<'_>, batch: Option<&TerrainBatch>, arena_bound: &mut bool) {
        match self {
            Self::Pending(_, previous, _) => {
                if let (Some(batch), Some(a)) = (batch, previous) {
                    if !*arena_bound {
                        batch.bind(pass);
                        *arena_bound = true;
                    }
                    batch.draw_direct(pass, a);
                }
            }
            Self::Pooled(a) => {
                let batch = batch.unwrap();
                if !*arena_bound {
                    batch.bind(pass);
                    *arena_bound = true;
                }
                batch.draw_direct(pass, a);
            }
            Self::Individual(vertices, indices, count) => {
                pass.set_vertex_buffer(0, vertices.slice(..));
                pass.set_index_buffer(indices.slice(..), wgpu::IndexFormat::Uint32);
                pass.draw_indexed(0..*count, 0, 0..1);
                *arena_bound = false;
            }
        }
    }
}

/// Translucent quads of one section and the state of their back-to-front order.
struct TranslucentMesh {
    storage: TranslucentDraw,
    /// Packed quads in mesh order; the resort reorders the GPU copy in place.
    quads: Vec<[crate::world::GpuVertex; 4]>,
    /// Quad centres, section-local.
    centers: Vec<Vec3>,
    /// Camera position the quad order was last sorted for.
    sorted_for: Option<DVec3>,
}

/// Where a translucent section's quads live. Mirrors `OpaqueMesh`, but the CPU
/// quad copy stays in `TranslucentMesh::quads` so resorts can rewrite the
/// vertex data in sorted order (the shared canonical index buffer then yields
/// that order automatically).
enum TranslucentDraw {
    Individual(wgpu::Buffer, wgpu::Buffer, u32),
    Pooled(Allocation),
    /// Like `OpaqueMesh::Pending`: uploaded but never drawn yet, so no arena
    /// space or buffers. The quads live in `TranslucentMesh::quads`; the option
    /// holds the previous lease for reuse. Same `PENDING_FRAMES` countdown.
    Pending(Option<Allocation>, u8),
}

impl TranslucentMesh {
    fn allocation(&self) -> Option<&Allocation> {
        match &self.storage {
            TranslucentDraw::Pooled(a) => Some(a),
            TranslucentDraw::Pending(a, _) => a.as_ref(),
            TranslucentDraw::Individual(..) => None,
        }
    }

    fn draw(&self, pass: &mut wgpu::RenderPass<'_>, batch: Option<&TerrainBatch>, arena_bound: &mut bool) {
        match &self.storage {
            TranslucentDraw::Pending(previous, _) => {
                if let (Some(batch), Some(a)) = (batch, previous) {
                    if !*arena_bound {
                        batch.bind(pass);
                        *arena_bound = true;
                    }
                    batch.draw_direct(pass, a);
                }
            }
            TranslucentDraw::Pooled(a) => {
                let batch = batch.unwrap();
                if !*arena_bound {
                    batch.bind(pass);
                    *arena_bound = true;
                }
                batch.draw_direct(pass, a);
            }
            TranslucentDraw::Individual(vertices, indices, count) => {
                pass.set_vertex_buffer(0, vertices.slice(..));
                pass.set_index_buffer(indices.slice(..), wgpu::IndexFormat::Uint32);
                pass.draw_indexed(0..*count, 0, 0..1);
                *arena_bound = false;
            }
        }
    }
}

#[derive(Default)]
struct TranslucentOrder {
    settled: Option<DVec3>,
}

impl TranslucentOrder {
    fn invalidate(&mut self) {
        self.settled = None;
    }

    fn prepare(&mut self, eye: DVec3, sections: impl Iterator<Item = (IVec3, Option<DVec3>)>) -> Vec<(f64, IVec3)> {
        if self.settled == Some(eye) {
            return Vec::new();
        }
        let mut stale: Vec<_> = sections.filter(|(_, sorted_for)| sorted_for.is_none_or(|p| p.distance_squared(eye) > 1.0))
            .map(|(pos, _)| ((pos.as_dvec3() * 16.0 + DVec3::splat(8.0)).distance_squared(eye), pos)).collect();
        stale.sort_by(|a, b| a.0.total_cmp(&b.0));
        self.settled = (stale.len() <= TRANSLUCENT_SORT_BUDGET).then_some(eye);
        stale.truncate(TRANSLUCENT_SORT_BUDGET);
        stale
    }
}

#[derive(Clone, Copy, PartialEq)]
struct TerrainView {
    eye: DVec3,
    projection: Mat4,
    distance: f32,
    sorted: bool,
}

#[derive(Default)]
struct Visibility {
    view: Option<TerrainView>,
    opaque: Vec<(f32, IVec3, Vec3)>,
    translucent: Vec<(f32, IVec3, Vec3)>,
    previous_opaque: Vec<IVec3>,
    /// Sections rejected by the occlusion callback in the last computation.
    culled: (u32, u32),
}

fn batch_origin(eye: DVec3) -> DVec3 {
    (eye / 16.0).round() * 16.0
}

impl Visibility {
    fn invalidate(&mut self) {
        self.view = None;
    }

    #[cfg(test)]
    fn prepare(&mut self, view: TerrainView, sections: impl Iterator<Item = (IVec3, bool, bool)>) -> bool {
        self.prepare_for(view, sections, true)
    }

    #[cfg(test)]
    fn prepare_for(&mut self, view: TerrainView, sections: impl Iterator<Item = (IVec3, bool, bool)>, batching: bool) -> bool {
        self.prepare_culled(view, sections, batching, |_| true)
    }

    /// Like `prepare_for`, additionally rejecting sections `visible` reports as occluded,
    /// after distance/frustum tests and before the draw lists are built.
    fn prepare_culled(&mut self, view: TerrainView, sections: impl Iterator<Item = (IVec3, bool, bool)>, batching: bool, visible: impl Fn(IVec3) -> bool) -> bool {
        // Deadband: at thousands of Java fps most frames move the camera by
        // sub-pixel amounts — re-culling ~20K sections per micro-step was the
        // dominant per-frame cost while turning. Within the window the
        // expanded frustum below still covers the true one. The batch origin
        // must match too: it snaps on 16-block boundaries, and a stale origin
        // would shift every pooled draw by a whole cell until the next cull.
        if let Some(old) = self.view
            && (view.eye - old.eye).length() <= CULL_EYE_DEADBAND
            && view.projection.abs_diff_eq(old.projection, CULL_VIEW_DEADBAND)
            && batch_origin(old.eye) == batch_origin(view.eye)
            && view.distance == old.distance
            && view.sorted == old.sorted
        {
            return false;
        }
        let force_batch = !batching || self.view.is_none_or(|old| batch_origin(old.eye) != batch_origin(view.eye));
        if batching {
            self.previous_opaque.clear();
            self.previous_opaque.extend(self.opaque.iter().map(|(_, pos, _)| *pos));
        }
        self.opaque.clear();
        self.translucent.clear();
        self.culled = (0, 0);
        // Expand the planes by the window's worst-case boundary drift
        // (eye translation + distance×orientation change), so a section
        // entering the true frustum mid-window is already in the list.
        let margin = 2.0 + 0.04 * view.distance;
        let mut planes = frustum_planes(&view.projection);
        for plane in &mut planes {
            plane.w += margin;
        }
        let limit = view.distance + 16.0 + SECTION_RADIUS + CULL_EYE_DEADBAND as f32;
        for (pos, opaque, translucent) in sections {
            // f64 subtraction first, so far-out coordinates stay exact.
            let offset = ((pos.as_dvec3() * 16.0) - view.eye).as_vec3();
            let center = offset + Vec3::splat(8.0);
            let distance = center.length_squared();
            if distance.sqrt() > limit || !sphere_visible(&planes, center) {
                continue;
            }
            if !visible(pos) {
                self.culled.0 += u32::from(opaque);
                self.culled.1 += u32::from(translucent);
                continue;
            }
            if opaque {
                self.opaque.push((distance, pos, offset));
            }
            if translucent {
                self.translucent.push((distance, pos, offset));
            }
        }
        if view.sorted {
            self.opaque.sort_unstable_by(|a, b| a.0.total_cmp(&b.0));
        }
        self.translucent.sort_by(|a, b| b.0.total_cmp(&a.0));
        self.view = Some(view);
        force_batch || !self.previous_opaque.iter().copied().eq(self.opaque.iter().map(|(_, pos, _)| *pos))
    }
}

/// Occlusion inputs for one draw: safe effective eye + whether all meshes settled.
#[derive(Clone, Copy)]
struct OcclusionInput {
    /// Effective eye when the camera is usable for occlusion; `None` disables it
    /// (invalid transform, boundary ambiguity, inside/near-clipped solid).
    eye: Option<DVec3>,
    /// No pending remesh work: occlusion metadata matches what the GPU will draw.
    settled: bool,
}

/// Effective camera for section occlusion. The view matrix can carry bob or other
/// translation, so the eye is `camera.pos + inverse(view) * 0` — not necessarily
/// `camera.pos`. Also returns the padded world AABB of eye + four near-plane
/// corners (clip xy±1, z=1 through the inverse view-projection with homogeneous
/// divide): intersecting opaque voxels makes volume culling unsafe. `None` on any
/// non-affine, singular, non-finite, or section-boundary-ambiguous transform.
fn occlusion_camera(camera: &Camera, aspect: f32) -> Option<(DVec3, DVec3, DVec3)> {
    if !aspect.is_finite() || aspect <= 0.0 || !camera.fov.is_finite() || !(0.0..180.0).contains(&camera.fov) {
        return None;
    }
    let view = camera.view;
    if view.row(3) != Vec4::W {
        return None;
    }
    // view_det <= 0 includes reflections, which reverse winding and can expose
    // volume interiors that volume culling assumes hidden.
    let (view_det, vp_det) = (view.determinant(), (projection_matrix(camera, aspect) * view).determinant());
    if !view_det.is_finite() || view_det <= 1e-12 || !vp_det.is_finite() || vp_det.abs() < 1e-12 {
        return None;
    }
    let inverse_view = view.inverse();
    let inverse_vp = (projection_matrix(camera, aspect) * view).inverse();
    if !inverse_view.is_finite() || !inverse_vp.is_finite() {
        return None;
    }
    let eye = camera.pos + inverse_view.transform_point3(Vec3::ZERO).as_dvec3();
    if !eye.is_finite() {
        return None;
    }
    // Ambiguous exact-boundary cases: reject when the eye sits within 0.01 blocks
    // of a section plane.
    let local = (eye / 16.0).fract();
    if (0..3).any(|axis| {
        let f = local[axis].abs();
        f.min(1.0 - f) < 0.01 / 16.0
    }) {
        return None;
    }
    let mut min = eye;
    let mut max = eye;
    for (x, y) in [(-1.0, -1.0), (1.0, -1.0), (-1.0, 1.0), (1.0, 1.0)] {
        let corner = camera.pos + inverse_vp.project_point3(Vec3::new(x, y, 1.0)).as_dvec3();
        if !corner.is_finite() {
            return None;
        }
        min = min.min(corner);
        max = max.max(corner);
    }
    Some((eye, min - DVec3::splat(0.01), max + DVec3::splat(0.01)))
}

struct AcquiredFrame {
    texture: wgpu::SurfaceTexture,
    acquire: Duration,
}

fn render_acquired<T>(acquired: Result<T, DrawResult>, render: impl FnOnce(T) -> DrawResult) -> DrawResult {
    match acquired {
        Ok(frame) => render(frame),
        Err(skipped) => skipped,
    }
}

struct Gpu {
    /// Compute-shader section mesher (`None` when the storage limit is too low).
    mesher: Option<crate::gpu_mesh::GpuMesher>,
    /// Per-section mesh generation: bumped on every mesh message so GPU results
    /// superseded by a newer send (CPU fallback or a later job) drop on arrival.
    mesh_gen: FxHashMap<IVec3, u64>,
    /// The world thread was told once that compute meshing is unavailable.
    gpu_off_notified: bool,
    terrain_batch: Option<TerrainBatch>,
    batched_pipeline: Option<wgpu::RenderPipeline>,
    /// `vs_batched` translucent pipeline: instance offsets instead of immediates.
    batched_translucent: Option<wgpu::RenderPipeline>,
    batch_opaque: bool,
    /// Set when batching was active last frame; a falling edge sweeps pending
    /// sections into individual buffers so they still draw.
    was_batching: bool,
    /// Count of `Pending` (unpromoted) mesh layers, kept exact by the guards
    /// inside `GpuMesh::pending`: the promotion sweeps skip their visibility
    /// scans once every uploaded section is pooled.
    pending_meshes: Arc<AtomicU32>,
    translucent_batch_ready: bool,
    opaque_calls: usize,
    opaque_sections: usize,
    translucent_calls: usize,
    translucent_sections: usize,
    mesh_upload_peak: u64,
    mesh_deferrals: u64,
    visibility: Visibility,
    occlusion: crate::occlusion::Cache,
    occlusion_enabled: bool,
    translucent_order: TranslucentOrder,
    batch_dirty: bool,
    batch_ready: bool,
    uploaded_globals: Option<Globals>,
    uploaded_lightmap: Option<[u32; 256]>,
    timing: Option<crate::gpu_timing::GpuTiming>,
    sort_opaque: bool,
    debug_polled: Instant,
    profile_acquire: bool,
    profile_encode: bool,
    acquire_profiler: crate::acquire_profile::Profiler,
    vsync: bool,
    present_modes: Vec<wgpu::PresentMode>,
    window: Arc<Window>,
    /// The game framebuffer's pixel size, mirrored into the debug window so the
    /// captured GUI (and world) compare 1:1 instead of stretching to this window.
    game_framebuffer: [u32; 2],
    surface: wgpu::Surface<'static>,
    /// The swapchain allows copies out of the presented image (F2 screenshots).
    frame_copy: bool,
    /// An acquired swapchain image a held transition declined to present: kept
    /// because Vulkan cannot un-acquire it — the next frame draws and presents
    /// it instead of leaking the swapchain slot.
    stashed: Option<wgpu::SurfaceTexture>,
    /// Consecutive acquire timeouts; a starved swapchain is recreated.
    acquire_timeouts: u32,
    /// Last swapchain rebuild made to recover from a failed acquire.
    reconfigured_at: Option<Instant>,
    /// Rebuilds since the last successful acquire (sets the retry interval).
    rebuild_failures: u32,
    /// The window was minimised or had no area on the last frame.
    hidden: bool,
    device: wgpu::Device,
    queue: wgpu::Queue,
    config: wgpu::SurfaceConfiguration,
    depth: wgpu::TextureView,
    pipeline: wgpu::RenderPipeline,
    translucent: wgpu::RenderPipeline,
    globals: wgpu::Buffer,
    bind_layout: wgpu::BindGroupLayout,
    bind_group: wgpu::BindGroup,
    /// Entity fire atlas sampler (kept separate from terrain layer samplers).
    sampler: wgpu::Sampler,
    /// `mips` debug override captured once at startup.
    force_mips: bool,
    /// Effective per-layer sampler states backing `terrain_samplers`.
    terrain_states: [crate::terrain_sampling::SamplerState; 4],
    terrain_samplers: [wgpu::Sampler; 4],
    terrain_available_level: u32,
    /// Atlas level count the current `terrain_samplers` were built against.
    samplers_built_for: u32,
    atlas_view: Option<wgpu::TextureView>,
    /// Vanilla's 16x16 lightmap (sky x block), uploaded when the shared camera block changes it.
    lightmap: wgpu::Texture,
    lightmap_view: wgpu::TextureView,
    lightmap_sampler: wgpu::Sampler,
    sky: SkyRenderer,
    entities: EntityRenderer,
    /// Selection outline: dedicated fat-line pass (vanilla `glLineWidth(2)`).
    selection: crate::selection_box::Renderer,
    weather: crate::weather::Renderer,
    gui: crate::gui_renderer::GuiRenderer,
    /// Native main-menu panorama (offscreen cube + blur passes).
    panorama: crate::panorama::Renderer,
    /// Vanilla post-effect passes (nausea, mob vision) applied scene→surface.
    post: crate::post::Post,
    /// Environment textures version currently uploaded to the sky renderer.
    env_version: Option<u64>,
    /// The (handle, `upload_version`) pair the terrain bind group samples, so a
    /// new or re-uploaded atlas texture re-binds without per-frame rebuilds.
    atlas_bound: Option<(u32, u64)>,
    /// Per-handle renderer for FBO lanes — draws replay into `fbo_targets`
    /// through the ordinary GUI pipeline with the attachment's dims.
    fbo_renderers: FxHashMap<u32, crate::gui_renderer::GuiRenderer>,
    /// Render targets behind FBO texture handles; the draws sampling the
    /// attachment resolve these views through `EntityRenderer::external`.
    fbo_targets: FxHashMap<u32, FboTarget>,
}

/// An FBO lane's render target: colour view the attachment samples plus a
/// depth buffer matching the main path's format.
struct FboTarget {
    /// Kept alive for `view`; draws sample it through `external`'s copy.
    _texture: wgpu::Texture,
    view: wgpu::TextureView,
    _depth: wgpu::Texture,
    depth_view: wgpu::TextureView,
    dims: (u32, u32),
}

#[derive(Default)]
struct Stats {
    performance: Performance,
    performance_log: Option<performance::Report>,
    drawn: usize,
    /// CPU texture pixels released after upload (see `TextureCache::release_uploaded`).
    texture_bytes_freed: u64,
    feed: FeedCounts,
    feed_logged: Option<Instant>,
    /// Lightmap entries (block 0 / sky 0, block 0 / sky 15, block 15 / sky 15) and fog, for the log.
    lightmap_probe: [u32; 3],
    fog: [f32; 3],
    /// Resolved terrain fog state (published snapshot or fallback), for the log.
    fog_state: crate::fog::Fog,

}

/// Records received since the last feed log line.
#[derive(Default, PartialEq)]
struct FeedCounts {
    sections: u32,
    overrides: u32,
    set_blocks: u32,
    states: u32,
    unloads: u32,
    resets: u32,
    /// Section light resends (vanilla relight notifies every write) — these
    /// mark dirty on any nibble difference, so they can feed a steady queue.
    light: u32,
    asset_roots: usize,
    /// Entity capture records (lists, frames, list calls) this period.
    entity_records: u32,
}

impl FeedCounts {
    fn count(&mut self, update: &Update) {
        match update {
            Update::Section(..) => self.sections += 1,
            Update::Overrides(_, cells) => self.overrides += cells.len() as u32,
            Update::CellQuads(_, cells) => self.overrides += cells.len() as u32,
            Update::LightOverrides(_, cells) => self.overrides += cells.len() as u32,
            Update::SetBlock(..) => self.set_blocks += 1,
            Update::Light(..) => self.light += 1,
            Update::StateDef(..) | Update::StateFile(..) => self.states += 1,
            Update::UnloadChunk(..) => self.unloads += 1,
            Update::Reset | Update::UnloadWorld => self.resets += 1,
            Update::AssetRoots(roots) => self.asset_roots = roots.len(),
            Update::Biome(..) | Update::ChunkBiomes(..) | Update::ColumnColors(..) | Update::Tints(..) | Update::Probe(..) | Update::AmbientOcclusion(..) | Update::TerrainSampler(..) | Update::WorldFlags(..) => {}
            Update::GlList(..) | Update::GlListReset(..) | Update::FrameBegin(..) | Update::FrameEnd | Update::ListCall(..)
| Update::ListCallSame(..) | Update::ListCallModelview(..) | Update::CallOwner(..) | Update::EntityShadow(..) | Update::EntityShadowRepeat(..) | Update::EntityLeash(..) | Update::FirstPerson(..) | Update::MatrixModelPoseSame { .. } | Update::MatrixModelPoseRepeat { .. } | Update::MatrixModelPoseRepeatBatch(..) | Update::MatrixModelPoseSharedMaterial { .. } | Update::MatrixModelPoseSharedParts { .. } | Update::MatrixModelPoseNodeDelta { .. } | Update::MatrixModelPosePlace { .. } | Update::MatrixModelPoseMovedNodeDelta { .. } | Update::GuiSegment { .. } | Update::Nameplate(..) | Update::PostEffect(..)
            | Update::EntityTexture(..) | Update::EntityTextureData(..) | Update::EntityTextureDelete(..) | Update::EntityTextureRegion(..)
            | Update::EntityModel(..) | Update::MatrixModelPose(..) | Update::ResourceTexture(..) | Update::AtlasLayout(..) | Update::AtlasSprite(..) | Update::EntityFire(..) | Update::SelectionBox(..)
            | Update::GuiDraw(..) | Update::GuiDrawSame(..) | Update::GuiClear(..) | Update::Weather(..)
            | Update::GuiText(..) | Update::FontMetrics(..) | Update::Particles(..) | Update::GuiPanorama(..) | Update::GuiRects(..)
            | Update::FboTexture { .. } | Update::FboBegin(..) | Update::FboEnd | Update::ModelFile(..)
            | Update::BlockDamage(..) | Update::AssetFile(..) | Update::AssetFileData(..) => self.entity_records += 1,
        }
    }
}

/// Per-bucket drain timing accumulated across the frame's windows (main +
/// late drain). Five buckets keep the match cheap: terrain records
/// (sections/overrides/setblock/unloads), texture payloads (readback
/// chunks, file textures, atlas), and the rest of the entity lane.
#[derive(Default)]
struct DrainTimes {
    buckets: [(Duration, u32); 5],
}

impl DrainTimes {
    const NAMES: [&'static str; 5] = ["terrain", "textures", "entity", "gl", "other"];

    fn add(&mut self, bucket: usize, elapsed: Duration) {
        let entry = &mut self.buckets[bucket];
        entry.0 += elapsed;
        entry.1 += 1;
    }

    /// "terrain 320.1/412r, textures 40.2/17r" — the two biggest buckets.
    fn summary(&self) -> String {
        let mut order: Vec<(usize, Duration)> = self.buckets.iter().enumerate()
            .filter(|(_, (d, _))| !d.is_zero())
            .map(|(i, (d, _))| (i, *d))
            .collect();
        order.sort_by_key(|&(_, d)| std::cmp::Reverse(d));
        order.iter().take(2)
            .map(|&(i, _)| format!("{} {:.1}/{}r", Self::NAMES[i], self.buckets[i].0.as_secs_f64() * 1000.0, self.buckets[i].1))
            .collect::<Vec<_>>().join(", ")
    }
}

fn drain_bucket(update: &Update) -> usize {
    match update {
        Update::Section(..) | Update::Overrides(..) | Update::CellQuads(..) | Update::LightOverrides(..)
        | Update::SetBlock(..) | Update::UnloadChunk(..) | Update::Biome(..) | Update::ChunkBiomes(..)
        | Update::ColumnColors(..) | Update::Tints(..) | Update::Light(..) | Update::Probe(..)
        | Update::AmbientOcclusion(..) | Update::TerrainSampler(..) | Update::WorldFlags(..)
        | Update::StateDef(..) | Update::StateFile(..) => 0,
        Update::EntityTexture(..) | Update::EntityTextureData(..) | Update::EntityTextureDelete(..)
        | Update::EntityTextureRegion(..) | Update::ResourceTexture(..) | Update::AtlasLayout(..)
        | Update::AtlasSprite(..) => 1,
        Update::AssetRoots(..) | Update::Reset | Update::UnloadWorld => 4,
        _ => 2,
    }
}

#[derive(Default)]
struct App {
    gpu: Option<Gpu>,
    world: World,
    meshes: FxHashMap<IVec3, GpuMesh>,
    entities: Entities,
    dirty: FxHashSet<IVec3>,
    deferred_mesh: DeferredMesh,
    /// Scratch for the sections one world update marks dirty.
    marked: FxHashSet<IVec3>,
    /// Scratch for the sections one drain removes — retained across frames so
    /// unload bursts don't re-grow a fresh Vec every call.
    removed: Vec<IVec3>,
    /// Production: the world mirror lives on its own thread, which meshes
    /// asynchronously (`world` above then stays empty). `None` keeps the
    /// synchronous inline path (tests, or if the thread can't start).
    world_thread: Option<crate::world_thread::WorldThread>,
    /// Meshes received from the world thread, waiting for the upload budget.
    /// `Arc` because the world-thread cache shares one mesh across positions.
    ready: FxHashMap<IVec3, Arc<crate::world::Mesh>>,
    /// World-thread state mirrored here: dirty sections still to mesh, the
    /// environment textures, sampler states and the last occlusion-safety answer.
    world_pending: usize,
    /// Of `world_pending`, how many sit parked waiting on neighbourhood
    /// completeness (vs. in the open queue).
    world_deferred: usize,
    /// Section count reported by the world thread (its own mirror count is
    /// always zero in threaded mode).
    world_sections: usize,
    world_env: Option<([Option<Arc<Image>>; 3], u64)>,
    world_samplers: [Option<crate::terrain_sampling::SamplerState>; 4],
    occlusion_safe: bool,
    /// Asset files Java shipped via `TAG_ASSET_FILE(_DATA)` — the render-side
    /// store `asset_bytes` reads (textures, weather, panorama, model files).
    asset_files: FxHashMap<String, Arc<Vec<u8>>>,
    /// Declared-but-incomplete asset files assembling from data chunks:
    /// `(buffer, bytes received)`.
    pending_asset_files: FxHashMap<String, (Vec<u8>, u32)>,
    /// Sprite pixels Java sent for atlas sprites without a loadable PNG.
    atlas_sprites: FxHashMap<String, crate::atlas::SpriteOverride>,
    /// `TAG_MODEL_FILE` records waiting for the flat `TAG_ENTITY_MODEL`
    /// definition they pair with (emitted adjacently, matched by mesh set).
    pending_model_files: Vec<crate::model_bake::ModelFile>,
    /// Model file records that arrived before the atlas layout — baked when
    /// it lands (Java gates emission on having sent the layout, so this is a
    /// cold-start ordering path only).
    deferred_model_bakes: Vec<crate::model_bake::ModelFile>,
    /// `TAG_STATE_FILE` records waiting on the atlas layout — the bake needs
    /// sprite rects for UVs.
    deferred_state_files: Vec<(u32, crate::world::StateFileInfo)>,
    /// `TAG_RESOURCE_TEXTURE` records whose asset file hadn't landed yet —
    /// the file ships as its own records and can arrive after the texture
    /// record that names it (or be re-sent after a transient Java read miss).
    /// Retried as the store fills so a late file still uploads.
    deferred_resource_textures: FxHashMap<u32, String>,
    /// Per-part state bakes `(path, x, y, uvlock)` — shared across states;
    /// cleared on reset and on a new atlas layout (UVs bake rect coords in).
    state_bake_cache: FxHashMap<crate::model_bake::StatePart, std::rc::Rc<Vec<crate::world::StateQuad>>>,
    /// Sprite frame-0 pixels for `spriteOpaque` — override or PNG per name.
    state_sprite_px: FxHashMap<String, Option<std::rc::Rc<(Vec<u8>, u32, u32)>>>,
    /// Render-side `world.renders` mirror for the damage overlay — the real
    /// one lives on the world thread when that runs (populated per `StateDef`).
    damage_renders: Vec<Option<crate::world::Render>>,

    /// In-flight atlas compose: `(id, sprite count, receiver)`. Composing
    /// stitches ~1500 sprites with per-sprite PNG reads + mip chains —
    /// hundreds of ms — so it runs on a worker; the previous atlas stays
    /// bound until the result lands.
    atlas_job: Option<(u32, usize, std::sync::mpsc::Receiver<(Option<crate::entity_textures::Texture>, Vec<crate::atlas::SpriteAnim>)>)>,
    /// Where the current frame's feed time went, per record bucket — the
    /// slow-frame line names the top contributor so a feed spike says what
    /// it contained instead of just "feed".
    drain_times: DrainTimes,
    stats: Stats,
    arena_reclaim: ArenaReclaim,
    pace: Pace,
    /// Armed by `Update::Reset`/`UnloadWorld` (the entities layer normalizes
    /// both to Reset). While set, `frame()` keeps draining and remeshing but
    /// presents only frames with new content — loading screens, fresh GUI
    /// frames, or terrain — never a bare fog-coloured void, mirroring vanilla
    /// whose blocked render thread simply holds the last framebuffer.
    transition: Option<Instant>,
    /// The armed transition is an unload-to-menu: no world is coming, so the
    /// reveal is a fresh GUI frame rather than terrain.
    transition_menu: bool,
    /// `entities.sequence` of the last presented frame; a larger published
    /// sequence means a new GUI frame is ready to show during a transition.
    presented_seq: u64,
    /// Rate-limit timestamp for the slow-frame attribution log.
    spike_log: Option<Instant>,
    /// Minimum time before the next slow-frame line.
    spike_gap: Duration,
    /// Native loading screen state (see `loading.rs`).
    loading: crate::loading::Screen,
    /// GUI draw states defined by `TAG_GUI_STATE_DEF`, for `TAG_GUI_REF` records.
    gui_states: protocol::GuiStates,
}

/// Window/event thread state. The winit loop only handles OS events and Java's
/// window commands; rendering runs on its own thread ([`render_main`]), so
/// Windows' modal move/resize loop — which runs on the window's thread — never
/// stalls presentation or the feed drain.
#[derive(Default)]
struct WindowApp {
    window: Option<Arc<Window>>,
    failed: bool,
    /// Last reported cursor position, for `CursorMoved` deltas.
    last_cursor: Option<(f32, f32)>,
    /// Cursor grab (`CursorGrabMode::Locked`) — device deltas feed look movement.
    grabbed: bool,
    /// When the (hidden) window was created; `None` once it has been shown.
    hidden_since: Option<Instant>,
    /// Java placed the window before it was shown, so it isn't centred.
    positioned: bool,
}

/// Event thread → render thread: the newest window size (`w << 32 | h`), 0 = none pending.
static PENDING_SIZE: std::sync::atomic::AtomicU64 = std::sync::atomic::AtomicU64::new(0);
/// Set by the device-lost callback: nothing can be drawn or presented any more.
static DEVICE_LOST: std::sync::atomic::AtomicBool = std::sync::atomic::AtomicBool::new(false);
/// Event thread → render thread: VSync request (0 none, 1 off, 2 on).
static PENDING_VSYNC: std::sync::atomic::AtomicU8 = std::sync::atomic::AtomicU8::new(0);
/// The render thread could not start; the event loop exits.
static RENDER_FAILED: AtomicBool = AtomicBool::new(false);
/// Event thread → render thread: the window has been shown; until then nothing is presented.
static WINDOW_SHOWN: AtomicBool = AtomicBool::new(false);

/// The window is created hidden and shown when Java creates its game window
/// (`CMD_SHOW`), like Cleanroom's own window appearing under its pre-splash.
/// Should that command never come, it is shown anyway after this long.
const SHOW_FALLBACK: Duration = Duration::from_secs(30);

/// How often the event loop wakes without OS events, for Java's window commands.
const COMMAND_POLL: Duration = Duration::from_millis(1);

/// How long the idle event loop sleeps between checks for new Java data.
const IDLE_SLEEP: Duration = Duration::from_micros(200);

/// Redraw pacing: the window presents when Java published a new frame (unread
/// feed bytes), instead of re-rendering identical frames as fast as the GPU allows. The `uncapped` debug flag restores free-running
/// presents for throughput benchmarking.
#[derive(Default)]
struct Pace {
    uncapped: bool,
    polled: Option<Instant>,
    /// Whether anything has been drawn yet (the first frame always draws).
    presented: bool,
}

impl Pace {
    /// Reads the debug flag at most once a second (it hits the environment and disk).
    fn refresh(&mut self, now: Instant) {
        if self.polled.is_none_or(|at| now.saturating_duration_since(at) >= Duration::from_secs(1)) {
            self.polled = Some(now);
            self.uncapped = debug_enabled("uncapped");
        }
    }

    fn should_redraw(&self, fresh: bool) -> bool {
        self.uncapped || fresh || !self.presented
    }
}

#[derive(Default)]
struct ArenaReclaim(Option<Instant>);

impl ArenaReclaim {
    fn update(&mut self, update: &Update, now: Instant) {
        match update {
            Update::UnloadWorld => self.0 = Some(now),
            Update::Reset | Update::AssetRoots(_) | Update::Section(..) => self.0 = None,
            _ => {}
        }
    }

    fn due(&mut self, now: Instant) -> bool {
        if self.0.is_some_and(|reset| now.saturating_duration_since(reset) >= Duration::from_secs(2)) {
            self.0 = None;
            return true;
        }
        false
    }
}

/// Render thread: owns the GPU and every piece of renderer state. Polls the feed
/// and presents on its own, independent of the window thread's event loop.
fn render_main(window: Arc<Window>, parts: SurfaceParts) {
    let gpu = match Gpu::new(window, parts) {
        Ok(gpu) => gpu,
        Err(err) => {
            set_error(format!("renderer init failed: {err}"));
            RENDER_FAILED.store(true, Ordering::Release);
            return;
        }
    };
    log::info!(target: "rustvulkan", "debug window up: {}", gpu.adapter_name());
    let mut app = App { gpu: Some(gpu), ..App::default() };
    match crate::world_thread::WorldThread::spawn() {
        Ok(thread) => app.world_thread = Some(thread),
        Err(err) => log::warn!(target: "rustvulkan", "world thread unavailable ({err}); meshing inline"),
    }
    while !SHUTDOWN.load(Ordering::Acquire) {
        app.tick();
    }
    log::info!(target: "rustvulkan", "render loop stopped");
}

/// Runs the debug window's event loop until it is closed or `rv_shutdown` is called.
pub fn run() {
    let mut builder = EventLoop::builder();
    #[cfg(windows)]
    {
        use winit::platform::windows::EventLoopBuilderExtWindows;
        builder.with_any_thread(true);
    }
    let event_loop = match builder.build() {
        Ok(event_loop) => event_loop,
        Err(err) => return set_error(format!("event loop: {err}")),
    };
    let mut app = WindowApp::default();
    if let Err(err) = event_loop.run_app(&mut app) {
        set_error(format!("event loop stopped with an error: {err}"));
    }
}

/// SDL button numbering for lwjgly's `toLwjglButton`: 1 left, 2 middle, 3 right,
/// 4/5 the X buttons, `Other(n)` beyond.
fn sdl_button(button: winit::event::MouseButton) -> Option<i32> {
    use winit::event::MouseButton as B;
    Some(match button {
        B::Left => 1,
        B::Middle => 2,
        B::Right => 3,
        B::Back => 4,
        B::Forward => 5,
        B::Other(n) => 6 + n as i32,
    })
}

/// The `character` a key press carries under `LegacyInputQueues` rules: a Ctrl
/// control char, else the layout char when text input is off, else 0 (the text
/// event supplies it). When winit attaches `text` to the event it wins inside
/// `input::key_event`.
fn input_key_character(event: &winit::event::KeyEvent, scancode: i32) -> u16 {
    if event.state != ElementState::Pressed {
        return 0;
    }
    let keys = &input::INPUT.key_states;
    let ctrl = keys[224 >> 6].load(Ordering::Relaxed) >> (224 & 63) & 1 != 0
        || keys[228 >> 6].load(Ordering::Relaxed) >> (228 & 63) & 1 != 0;
    if ctrl {
        let c = input::ctrl_character(scancode);
        if c != 0 {
            return c;
        }
    }
    if input::INPUT.flags.load(Ordering::Relaxed) & input::F_TEXT_INPUT != 0 {
        return 0;
    }
    if let Key::Character(s) = &event.logical_key {
        return s.encode_utf16().next().unwrap_or(0);
    }
    0
}

impl ApplicationHandler for WindowApp {
    fn resumed(&mut self, event_loop: &ActiveEventLoop) {
        if self.window.is_some() || self.failed {
            return;
        }
        let attributes = WindowAttributes::default()
            .with_title("Rust Vulkan (debug view)")
            .with_inner_size(PhysicalSize::new(1280, 720))
            .with_fullscreen(debug_flag("borderless").then_some(Fullscreen::Borderless(None)))
            .with_active(false)
            .with_visible(false);
        let window = match event_loop.create_window(attributes) {
            Ok(window) => Arc::new(window),
            Err(err) => {
                self.failed = true;
                set_error(format!("renderer init failed: create_window: {err}"));
                event_loop.exit();
                return;
            }
        };
        let parts = match SurfaceParts::new(&window) {
            Ok(parts) => parts,
            Err(err) => {
                self.failed = true;
                set_error(format!("renderer init failed: {err}"));
                event_loop.exit();
                return;
            }
        };
        let render_window = window.clone();
        if let Err(err) = std::thread::Builder::new().name("rustvulkan-gpu".into())
            .spawn(move || render_main(render_window, parts))
        {
            self.failed = true;
            set_error(format!("could not spawn the GPU thread: {err}"));
            event_loop.exit();
            return;
        }
        input::window_up();
        input::state_flag(input::F_RESIZABLE, true);
        if let Some(monitor) = window.current_monitor() {
            input::publish_video_modes(&monitor);
        }
        input::publish_refresh(window.current_monitor());
        let size = window.inner_size();
        input::resized(size.width, size.height);
        input::focused(window.has_focus());
        if let Ok(pos) = window.outer_position() {
            input::moved(pos.x, pos.y);
        }
        self.window = Some(window);
        self.hidden_since = Some(Instant::now());
    }

    fn window_event(&mut self, _event_loop: &ActiveEventLoop, _id: WindowId, event: WindowEvent) {
        match event {
            WindowEvent::CloseRequested => {
                input::close_requested();
                // The game decides whether a close means quit; rv_shutdown
                // arrives once Java actually stops.
            }
            WindowEvent::Resized(size) => {
                input::resized(size.width, size.height);
                // The render thread reconfigures the surface on its next pass.
                PENDING_SIZE.store(u64::from(size.width) << 32 | u64::from(size.height), Ordering::Release);
            }
            WindowEvent::Moved(pos) => {
                input::moved(pos.x, pos.y);
                if let Some(window) = &self.window {
                    input::publish_refresh(window.current_monitor());
                }
            }
            WindowEvent::Focused(on) => input::focused(on),
            WindowEvent::CursorEntered { .. } => input::inside(true),
            WindowEvent::CursorLeft { .. } => input::inside(false),
            WindowEvent::CursorMoved { position, .. } => {
                let (x, y) = (position.x as f32, position.y as f32);
                let (px, py) = self.last_cursor.unwrap_or((x, y));
                input::mouse_motion(x, y, x - px, y - py);
                self.last_cursor = Some((x, y));
            }
            WindowEvent::MouseInput { state, button, .. } => {
                if let Some(id) = sdl_button(button) {
                    let (x, y) = self.last_cursor.unwrap_or((0.0, 0.0));
                    input::mouse_button(id, state == ElementState::Pressed, x, y);
                }
            }
            WindowEvent::MouseWheel { delta, .. } => {
                let amount = match delta {
                    MouseScrollDelta::LineDelta(_, y) => y,
                    MouseScrollDelta::PixelDelta(p) => (p.y / 120.0) as f32,
                };
                input::mouse_wheel(amount);
            }
            WindowEvent::KeyboardInput { event, .. } => {
                let pressed = event.state == ElementState::Pressed;
                let scancode = match event.physical_key {
                    PhysicalKey::Code(code) => input::sdl_scancode(code),
                    PhysicalKey::Unidentified(_) => 0,
                };
                let text = event.text.as_deref().filter(|_| pressed);
                let character = input_key_character(&event, scancode);
                input::key_event(scancode, character, text, pressed, event.repeat);
            }
            // Presentation runs on the render thread, not in response to paints.
            _ => {}
        }
    }

    /// Raw device motion for the locked-cursor (grabbed) path: `CursorMoved`
    /// freezes under `CursorGrabMode::Locked`, so deltas ride device events.
    fn device_event(&mut self, _event_loop: &ActiveEventLoop, _id: DeviceId, event: DeviceEvent) {
        if let DeviceEvent::MouseMotion { delta: (dx, dy) } = event
            && self.grabbed
        {
            input::grabbed_motion(dx as f32, dy as f32);
        }
    }

    fn about_to_wait(&mut self, event_loop: &ActiveEventLoop) {
        if SHUTDOWN.load(Ordering::Acquire) || RENDER_FAILED.load(Ordering::Acquire) {
            event_loop.exit();
            return;
        }
        self.apply_commands();
        // Block on OS events (no latency for input), but wake regularly for
        // Java's window commands, which arrive through shared memory.
        event_loop.set_control_flow(ControlFlow::WaitUntil(Instant::now() + COMMAND_POLL));
    }
}

impl App {
    /// One render-thread pass: apply window changes from the event thread, then
    /// present if Java published a frame (or the loading screen is due).
    fn tick(&mut self) {
        let size = PENDING_SIZE.swap(0, Ordering::Acquire);
        let vsync = PENDING_VSYNC.swap(0, Ordering::Acquire);
        let Some(gpu) = self.gpu.as_mut() else {
            return;
        };
        // A reconfigured surface has no image until the next present: redraw it
        // even when Java has nothing new (menus, pause, the loading screen).
        let resized = size != 0;
        if resized {
            gpu.resize(PhysicalSize::new((size >> 32) as u32, size as u32));
        }
        if vsync != 0 {
            // The frame loop reconciles present_mode from `vsync` each frame.
            gpu.vsync = vsync == 2;
        }
        self.pace.refresh(Instant::now());
        let block = feed::block();
        // Java flushes the ring once per finished game frame (FRAME_END is always
        // written), so unread bytes mean exactly one new frame. The camera is not a
        // trigger: it is published mid-frame, before that frame's entity data lands.
        let fresh = resized || block.write.load(Ordering::Acquire) != block.read.load(Ordering::Acquire)
            || (crate::loading::active() && self.loading.due(Instant::now(), self.asset_files.len()));
        if self.pace.should_redraw(fresh) || crate::screenshot::pending() {
            self.frame();
        } else {
            // Nothing new from Java (menus, pause, or between game frames): hold the
            // last image and poll again shortly instead of spinning a core.
            std::thread::sleep(IDLE_SLEEP);
        }
    }
}

impl WindowApp {
    /// Puts the client area on `rect` (`[x, y, w, h]`, the game window's own
    /// client rect, so ours appears exactly where Cleanroom's would — under its
    /// pre-splash), or centres the window on its monitor without one.
    fn place(window: &Window, rect: Option<[i32; 4]>) {
        if let Some([x, y, w, h]) = rect {
            let _ = window.request_inner_size(PhysicalSize::new(w as u32, h as u32));
            let (frame_x, frame_y) = match (window.inner_position(), window.outer_position()) {
                (Ok(inner), Ok(outer)) => (inner.x - outer.x, inner.y - outer.y),
                _ => (0, 0),
            };
            window.set_outer_position(winit::dpi::PhysicalPosition::new(x - frame_x, y - frame_y));
        } else if let Some(monitor) = window.primary_monitor().or_else(|| window.current_monitor()) {
            let (at, size, outer) = (monitor.position(), monitor.size(), window.outer_size());
            window.set_outer_position(winit::dpi::PhysicalPosition::new(
                at.x + (size.width as i32 - outer.width as i32) / 2,
                at.y + (size.height as i32 - outer.height as i32) / 2,
            ));
        }
    }

    /// Java → Rust window commands (grab, title, size, icon, ...): drained from
    /// the shared command ring once per loop, applied straight to the winit
    /// window. `grabbed` mirrors the lock state so `device_event` routes raw
    /// motion.
    fn apply_commands(&mut self) {
        let Some(window) = self.window.clone() else {
            return;
        };
        let mut grabbed = None;
        let mut cursor_pos = None;
        let mut show = None;
        let mut positioned = false;
        input::drain_commands(|cmd| match cmd {
            input::Command::Grab(on) => {
                grabbed = Some(on);
                let mode = if on { CursorGrabMode::Locked } else { CursorGrabMode::None };
                if window.set_cursor_grab(mode).is_err() && on {
                    let _ = window.set_cursor_grab(CursorGrabMode::Confined);
                }
                window.set_cursor_visible(!on);
                input::state_flag(input::F_GRABBED, on);
                if on {
                    // Re-grab resets the accumulators like SDL's relative mode —
                    // motion buffered while ungrabbed must not snap the camera.
                    input::clear_deltas();
                }
            }
            input::Command::CursorVisible(on) => window.set_cursor_visible(on),
            input::Command::CursorPos(x, y) => {
                let _ = window.set_cursor_position(winit::dpi::PhysicalPosition::new(
                    x as f64, y as f64,
                ));
                // The warp's synthetic CursorMoved must yield a zero delta.
                cursor_pos = Some((x, y));
            }
            input::Command::TextInput(on) => {
                window.set_ime_allowed(on);
                input::text_input_active(on);
            }
            input::Command::Title(len) => {
                let bytes = input::title_bytes(len as usize);
                let end = bytes.iter().position(|&b| b == 0).unwrap_or(bytes.len());
                window.set_title(std::str::from_utf8(&bytes[..end]).unwrap_or("Rust Vulkan"));
            }
            input::Command::Size(w, h) => {
                let _ = window.request_inner_size(PhysicalSize::new(w.max(1) as u32, h.max(1) as u32));
            }
            input::Command::Pos(x, y) => {
                window.set_outer_position(winit::dpi::PhysicalPosition::new(x, y));
                positioned = true;
            }
            input::Command::Fullscreen(on) => {
                window.set_fullscreen(on.then(|| Fullscreen::Borderless(window.current_monitor())));
                input::state_flag(input::F_FULLSCREEN, on);
            }
            input::Command::Resizable(on) => {
                window.set_resizable(on);
                input::state_flag(input::F_RESIZABLE, on);
            }
            input::Command::Icon(count, dims, len, seq) => {
                let pixels = input::icon_bytes(len as usize);
                let mut at = 0usize;
                let mut best: Option<(Icon, u64)> = None;
                for i in 0..(count as usize).min(4) {
                    let (w, h) = (dims[i * 2], dims[i * 2 + 1]);
                    let bytes = (w as usize) * (h as usize) * 4;
                    if w == 0 || h == 0 || at + bytes > pixels.len() {
                        break;
                    }
                    if let Ok(candidate) = Icon::from_rgba(pixels[at..at + bytes].to_vec(), w, h) {
                        let area = w as u64 * h as u64;
                        // Largest image wins, like Display.setIcon picking the best fit.
                        if best.as_ref().is_none_or(|(_, a)| area > *a) {
                            best = Some((candidate, area));
                        }
                    }
                    at += bytes;
                }
                if let Some((icon, _)) = best {
                    window.set_window_icon(Some(icon));
                }
                input::icon_done(seq);
            }
            input::Command::Vsync(on) => {
                // The render thread picks it up next pass and reconciles present_mode.
                PENDING_VSYNC.store(if on { 2 } else { 1 }, Ordering::Release);
            }
            input::Command::Show(rect) => show = Some(rect),
        });
        if let Some(on) = grabbed {
            self.grabbed = on;
        }
        if let Some(pos) = cursor_pos {
            self.last_cursor = Some(pos);
        }
        self.positioned |= positioned;
        if let Some(since) = self.hidden_since
            && (show.is_some() || since.elapsed() >= SHOW_FALLBACK)
        {
            self.hidden_since = None;
            if show.is_some_and(|r| r[2] <= 0 || r[3] <= 0) {
                // A zero-sized show acknowledgement means another output owner (the
                // Java-owned probe) is using the game window: do not uncover this one.
                log::info!("window show suppressed by game window bridge");
            } else {
                if !self.positioned && window.fullscreen().is_none() {
                    Self::place(&window, show.filter(|r| r[2] > 0 && r[3] > 0));
                }
                window.set_visible(true);
                WINDOW_SHOWN.store(true, Ordering::Release);
                log::info!("window shown ({})", if show.is_some() { "game window created" } else { "fallback timeout" });
            }
        }
    }
}

/// What an armed world transition should do with the newest state — evaluated
/// once before acquiring a surface frame and again inside the acquired
/// closure, since the feed re-drains there and may pull in a frame the gate
/// would never have let through (a clear-only gap, or a real-camera frame
/// whose terrain hasn't arrived: either presents the fog-coloured void).
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
enum TransitionGate {
    /// The transition ended (terrain coverage, or the backstop timeout).
    Done,
    /// This frame may present; the transition stays armed for the next one.
    Present,
    /// Keep the last presented image.
    Hold,
}

impl App {
    fn frame(&mut self) {
        let started = Instant::now();
        self.drain_times = DrainTimes::default();
        self.stats.performance.begin_frame(started);
        let camera = self.drain_feed();
        // After the drain: asset files and a real frame are both consumed — the
        // splash reads shipped textures, and `finish()` in the drain keeps it
        // from overwriting the Java frame that just arrived.
        if crate::loading::active()
            && let Some(size) = self.gpu.as_ref().map(|gpu| [gpu.config.width, gpu.config.height])
        {
            for update in self.loading.frame(size, &self.asset_files) {
                self.entities.apply_received(update, started);
            }
        }
        {
            // DIAG probe (temporary): live camera block vs the entity frame's
            // captured camera — a large split means stale entity frames.
            static CAM_PROBE: std::sync::atomic::AtomicU64 = std::sync::atomic::AtomicU64::new(0);
            let split = (camera.pos - self.entities.camera.eye).length();
            if split > 1.0 {
                let now = std::time::SystemTime::now()
                    .duration_since(std::time::UNIX_EPOCH).unwrap_or_default().as_secs();
                if CAM_PROBE.swap(now, Ordering::Relaxed) != now {
                    log::info!(target: "rustvulkan",
                        "camprobe split={:.2} live={:?} frame={:?}", split, camera.pos, self.entities.camera.eye);
                }
            }
        }
        if !crate::loading::active() {
            // Loading is over: free its images and textures (once).
            for update in self.loading.release() {
                self.entities.apply_received(update, started);
            }
        }
        let fed = Instant::now();
        let lightmap = crate::lightmap::colors(&camera.lightmap_params);
        self.stats.lightmap_probe = [lightmap[0], lightmap[15 * 16], lightmap[255]];
        self.stats.fog = camera.fog;
        self.stats.fog_state = camera.terrain_fog();

        if self.transition.is_some() {
            self.remesh(camera);
            match self.transition_gate(&camera) {
                TransitionGate::Done => self.transition = None,
                TransitionGate::Present => {}
                TransitionGate::Hold => return,
            }
        }

        let Some(gpu) = self.gpu.as_mut() else {
            return;
        };
        if self.arena_reclaim.due(Instant::now()) && self.meshes.is_empty()
            && gpu.terrain_batch.as_mut().is_some_and(|batch| batch.trim(&gpu.device, &gpu.queue))
        {
            gpu.visibility.invalidate();
            gpu.batch_dirty = true;
            gpu.batch_ready = false;
            gpu.translucent_batch_ready = false;
        }
        if let Some(timing) = &mut gpu.timing {
            timing.collect(&gpu.device, |sample| {
                self.stats.performance.window.gpu.record(sample.draw);
                if let Some(encoder) = sample.encoder {
                    self.stats.performance.window.gpu_encoder.record(encoder);
                }
                if let Some(through) = sample.through_present {
                    self.stats.performance.window.gpu_through_present.record(through);
                }
                if let Some(tail) = sample.after_encoder {
                    self.stats.performance.window.gpu_after_encoder.record(tail);
                }
            });
        }
        if let Some(batch) = &mut gpu.terrain_batch {
            batch.poll_uploads(&gpu.device);
        }
        let acquisition_started = Instant::now();
        let acquired = gpu.acquire();
        let acquisition_phase = acquisition_started.elapsed();
        let mut prepared = Instant::now();
        let mut meshed = Instant::now();
        let mut gated = Instant::now();
        let mut pre_mesh = Instant::now();
        let mut late_feed = Duration::ZERO;
        let result = render_acquired(acquired, |frame| {
            // Acquisition can block while Java publishes another frame. Consume it before
            // deriving visibility, sorting, uniforms, or entity camera rebasing.
            let refresh_started = Instant::now();
            let camera = self.drain_feed();
            late_feed = refresh_started.elapsed();
            let lightmap = crate::lightmap::colors(&camera.lightmap_params);
            self.stats.lightmap_probe = [lightmap[0], lightmap[15 * 16], lightmap[255]];
            self.stats.fog = camera.fog;
            self.stats.fog_state = camera.terrain_fog();
            let threaded = self.world_thread.is_some();
            let gpu = self.gpu.as_mut().unwrap();
            // Precipitation textures come from the asset pipeline on first need
            // (resource-pack aware through the same root list as every other asset).
            if self.entities.weather.is_some() && !gpu.weather.textures_ready() {
                for (snow, path) in [(false, "assets/minecraft/textures/environment/rain.png"),
                    (true, "assets/minecraft/textures/environment/snow.png")] {
                    if let Some(image) = asset_image(&self.world, &self.asset_files, threaded, path) {
                        gpu.weather.set_texture(&gpu.device, &gpu.queue, snow, &image);
                    }
                }
            }
            if self.entities.panorama.is_some() && gpu.panorama.wants_faces(&self.entities.panorama_faces) {
                let faces = self.entities.panorama_faces.iter()
                    .map(|location| asset_image(&self.world, &self.asset_files, threaded,
                        &crate::panorama::resource_path(location)))
                    .collect();
                gpu.panorama.set_faces(&gpu.device, &gpu.queue, &self.entities.panorama_faces, faces);
            }
            {
                let (env, version) = match &self.world_env {
                    Some((env, version)) => (env.clone(), *version),
                    None => self.world.env_snapshot(),
                };
                if gpu.env_version != Some(version) {
                    gpu.env_version = Some(version);
                    gpu.sky.set_textures(&gpu.device, &gpu.queue, &env);
                }
            }
            pre_mesh = Instant::now();
            self.remesh(camera);
            meshed = Instant::now();
            // Java kept publishing while acquire blocked — the gate evaluated
            // a frame that may no longer be the one being drawn. Re-check
            // against the post-drain state: a real-camera frame whose terrain
            // hasn't arrived, or a dead clear-only frame, still holds the last
            // image rather than presenting the fog-coloured void.
            match self.transition_gate(&camera) {
                TransitionGate::Done => self.transition = None,
                TransitionGate::Present => {}
                TransitionGate::Hold => {
                    prepared = Instant::now();
                    // Vulkan cannot un-acquire an image: dropping it unpresented
                    // leaks the swapchain slot until acquire starves entirely.
                    // Keep it — the next frame draws into it and presents it.
                    self.gpu.as_mut().unwrap().stashed = Some(frame.texture);
                    return DrawResult { outcome: DrawOutcome::Skipped(SkipReason::Held), acquire: frame.acquire };
                }
            }
            gated = Instant::now();
            let gpu = self.gpu.as_mut().unwrap();
            gpu.resort(&camera, &mut self.meshes);
            // The occlusion eye guard only runs when it can change anything.
            let settled = if threaded {
                self.world_pending == 0 && self.ready.is_empty()
            } else {
                self.dirty.is_empty()
            };
            let aspect = gpu.config.width as f32 / gpu.config.height as f32;
            let query = (settled && gpu.occlusion_enabled && gpu.occlusion.can_occlude())
                .then(|| occlusion_camera(&camera, aspect))
                .flatten();
            let eye = match (&self.world_thread, query) {
                // The world thread answers for the next frame; until then, fail open.
                (Some(thread), query) => {
                    thread.send(crate::world_thread::ToWorld::Eye {
                        eye: camera.pos.as_vec3() / 16.0,
                        occlusion: query.map(|(_, min, max)| (min, max)),
                    });
                    query.and_then(|(eye, _, _)| self.occlusion_safe.then_some(eye))
                }
                (None, query) => query.and_then(|(eye, min, max)| self.world.occlusion_camera_safe(min, max).then_some(eye)),
            };
            let occlusion = OcclusionInput { eye, settled };
            prepared = Instant::now();
            gpu.sync_terrain_samplers(if threaded { self.world_samplers } else { self.world.terrain_samplers() });
        gpu.draw(&camera, &mut self.meshes, &self.entities, frame, &mut self.stats.performance.window, occlusion)
        });
        let finished = Instant::now();
        // Textures the GPU now holds don't need their CPU pixels any more.
        if let Some(gpu) = self.gpu.as_ref() {
            let freed = self.entities.textures.release_uploaded(|id| gpu.entities.has_texture(id));
            self.stats.texture_bytes_freed += freed as u64;
            if freed >= 1 << 20 && debug_enabled("stats") {
                log::info!(target: "rustvulkan", "released {:.1} MiB of uploaded texture pixels ({:.1} MiB total)",
                    freed as f64 / (1024.0 * 1024.0), self.stats.texture_bytes_freed as f64 / (1024.0 * 1024.0));
            }
        }
        self.pace.presented = true;
        if let DrawOutcome::Presented { .. } = result.outcome
            && let Some(snapshot) = self.entities.published.as_ref()
        {
            self.presented_seq = snapshot.sequence;
        }
        self.stats.drawn = match result.outcome {
            DrawOutcome::Presented { drawn } => drawn,
            DrawOutcome::Skipped(_) => 0,
        };
        // One-off stall attribution: a slow frame logs which phase ate the
        // time so spikes name their culprit instead of the window max alone.
        let wall = finished - started;
        // Bounded: the gap between lines doubles (2 s up to 5 min) while stalls
        // keep coming and resets after ten quiet minutes, so a window left
        // minimised or a permanently slow scene can't grow the log.
        if self.spike_log.is_some_and(|at| at.elapsed() >= Duration::from_secs(600)) {
            self.spike_gap = Duration::from_secs(2);
        }
        if wall >= Duration::from_millis(40)
            && self.spike_log.is_none_or(|at| at.elapsed() >= self.spike_gap)
        {
            self.spike_log = Some(finished);
            self.spike_gap = (self.spike_gap.max(Duration::from_secs(1)) * 2).min(Duration::from_secs(30));
            let drain_summary = self.drain_times.summary();
            log::info!(target: "rustvulkan",
                "slow frame {:.1}ms: feed {:.1} (+late {:.1}), prepare {:.1} (remesh {:.1}, post {:.1}), draw+submit {:.1} (acquire {:.1}), drawn {}{}{}",
                wall.as_secs_f64() * 1000.0, (fed - started).as_secs_f64() * 1000.0,
                late_feed.as_secs_f64() * 1000.0,
                (prepared - fed).saturating_sub(acquisition_phase).saturating_sub(late_feed).as_secs_f64() * 1000.0,
                (meshed - pre_mesh).as_secs_f64() * 1000.0,
                (prepared - gated).saturating_sub(late_feed).as_secs_f64() * 1000.0,
                (finished - prepared).as_secs_f64() * 1000.0,
                acquisition_phase.as_secs_f64() * 1000.0, self.stats.drawn,
                match result.outcome {
                    DrawOutcome::Skipped(reason) => format!(", not presented: {reason:?}"),
                    DrawOutcome::Presented { .. } => String::new(),
                },
                if drain_summary.is_empty() { String::new() } else { format!(", feed: {drain_summary}") });
        }
        self.stats.performance.record(finished, result, FrameTimes {
            feed: fed - started + late_feed,
            prepare: (prepared - fed).saturating_sub(acquisition_phase).saturating_sub(late_feed),
            draw: finished - prepared + acquisition_phase,
        }, self.entities.published);
        self.report();
    }

    /// Whether the armed transition should let the newest state present.
    /// `frame()` consults this before acquiring, and the acquired closure
    /// again after its late feed drain — the frame actually drawn is the one
    /// that must pass, not the one the first drain saw.
    fn transition_gate(&self, camera: &Camera) -> TransitionGate {
        let Some(since) = self.transition else {
            return TransitionGate::Done;
        };
        let elapsed = since.elapsed();
        // A frame carries new GUI content when a frame completed since the
        // last present AND it draws something besides the framebuffer
        // clear — a clear-only frame is the fog-coloured void itself.
        let fresh_gui = self.entities.published.is_some_and(|s| s.sequence > self.presented_seq)
            && self.entities.gui.iter().any(|c| !matches!(c, crate::gui::Command::Clear(_)));
        if self.transition_menu {
            // Unload-to-menu: no world is coming — present new menu/loading
            // frames, skip the dead gaps where vanilla just holds the
            // framebuffer.
            if elapsed > Duration::from_secs(10) {
                return TransitionGate::Done;
            }
            return if !fresh_gui && !crate::loading::active() {
                TransitionGate::Hold
            } else {
                TransitionGate::Present
            };
        }
        // World join/respawn: the loading screen owns the window while Java's
        // render thread is blocked; hold it until the eye's neighbourhood has
        // real geometry instead of revealing the fog-coloured void, then
        // stream normally.
        let (settled, streamed) = if self.world_thread.is_some() {
            (self.world_pending == 0 && self.ready.is_empty(), self.world_sections > 0)
        } else {
            (self.dirty.is_empty(), self.world.section_count() > 0)
        };
        let eye = (camera.pos / 16.0).floor().as_ivec3();
        // 60 is the most the bar ever needs — stop counting there instead of
        // scanning the whole (~20k-section) mesh map on every held frame.
        let near = self.meshes.iter().filter(|(pos, mesh)| {
            (mesh.opaque.is_some() || mesh.translucent.is_some())
                && (*pos - eye).abs().max_element() <= 4
        }).take(60).count();
        // `pending` is briefly zero right after the reset, before the stream
        // delivers sections — only trust a settled pipeline once the mirror
        // proves the world actually streamed (`streamed`), or the grace would
        // reveal a void that simply hasn't loaded yet. The reveal bar is
        // local coverage: inside 64 blocks the first presented frame should
        // look like terrain; anything beyond fog range pops in exactly like
        // vanilla streaming. While the stream backlog is deep the bar rises
        // to real neighbourhood coverage — ten sections is enough when the
        // pipeline is nearly dry, but during a join flood revealing that early
        // shows a mostly-empty view at the stream's ~flush rate; the flood
        // drains below the window quickly once the neighbourhood fills, and
        // the same settle/timeout escapes cover cave spawns where nearby
        // sections are legitimately air.
        let pending = if self.world_thread.is_some() {
            self.world_pending + self.ready.len()
        } else {
            self.dirty.len()
        };
        let near_bar = if pending > 512 { 60 } else { 10 };
        let reveal = near >= near_bar || (settled && streamed && elapsed > Duration::from_millis(1500));
        if reveal || elapsed > Duration::from_secs(10) {
            return TransitionGate::Done;
        }
        // No-world frames use the default camera (`eye == ZERO`:
        // `getRenderViewEntity` is null) — loading and menu screens — and may
        // present mid-transition. A real-camera frame belongs to a world and
        // waits for actual terrain coverage.
        let no_world = self.entities.camera.eye == DVec3::ZERO;
        if !crate::loading::active() && !(fresh_gui && no_world) {
            TransitionGate::Hold
        } else {
            TransitionGate::Present
        }
    }

    fn drain_feed(&mut self) -> Camera {
        let block = feed::block();
        let mut drain = feed::Drain::new(block);
        let (corrupt, invalid) = self.drain_window(&mut drain);
        block.read.store(drain.commit(), Ordering::Release);
        feed::bump(&block.corrupt, corrupt);
        feed::bump(&block.invalid, invalid);
        CAMERA.read()
    }

    /// Applies every record in `drain` independently: decode rejects are counted
    /// (Java watches `invalid` and resends state-bearing records), framing errors
    /// likewise (`corrupt` triggers Java's full resend). Returns the counts so the
    /// caller can publish them after committing the read cursor.
    fn drain_window(&mut self, drain: &mut feed::Drain) -> (u64, u64) {
        let (mut corrupt, mut invalid) = (0, 0);
        let mut logged = 0u32;
        let start = drain.cursor;
        let mut removed = std::mem::take(&mut self.removed);
        let now = Instant::now();
        self.gui_states.report(now);
        // Frame coalescing: when Java publishes faster than presents, the ring
        // holds several whole frames — every one before the last complete frame
        // is superseded: its per-frame lane records would be cleared by the
        // next `FrameBegin` before ever drawing. Pre-scan counts the completed
        // frames; inside a superseded frame only retained-state records apply
        // (`coalesce_droppable` skips the rest), and its `FrameEnd` commit is
        // deferred to the last frame's (accumulators drain at either).
        let mut ends = 0u64;
        let mut scan = drain.clone();
        while let Some(record) = scan.next() {
            if let Ok((protocol::TAG_FRAME_END, _)) = record {
                ends += 1;
            }
        }
        let mut ends_seen = 0u64;
        // A frame begun before this window may still be open — it counts as
        // superseded when a frame completes after it.
        let mut superseded = self.entities.pending_camera.is_some() && ends >= 2;
        // While a GUI segment is open its commands are captured for retained
        // replay — dropping them would corrupt the kept segment, so the
        // droppable set applies only outside segment definitions. The authority
        // is `gui_segment_start`, which spans drain windows — a window-local
        // flag dropped shield mid-segment and stored truncated kept sets.
        while let Some(record) = drain.next() {
            match record {
                Ok((tag, payload)) => {
                    self.stats.performance.window.records += 1;
                    if !protocol::known_tag(tag) {
                        // Forward compatibility: a newer writer's records are
                        // skipped by framing, never counted or logged.
                        continue;
                    }
                    // GUI state dedup: definitions are stored, references expand
                    // back into the record they stand for.
                    let expanded;
                    let (tag, payload) = if protocol::GuiStates::handles(tag) {
                        match self.gui_states.expand(tag, payload) {
                            Ok(None) => continue,
                            Ok(Some((inner, bytes))) => {
                                expanded = bytes;
                                (inner, expanded.as_slice())
                            }
                            Err(err) => {
                                self.stats.performance.window.invalid += 1;
                                invalid += 1;
                                if logged < 8 {
                                    logged += 1;
                                    set_error(format!("dropped feed record tag {tag}: {err}"));
                                }
                                continue;
                            }
                        }
                    } else {
                        (tag, payload)
                    };
                    if tag == protocol::TAG_FRAME {
                        superseded = ends - ends_seen >= 2;
                    } else if tag == protocol::TAG_FRAME_END {
                        ends_seen += 1;
                        if superseded {
                            superseded = false;
                            // A complete frame was received — keep the sequence
                            // (the snapshots/game-fps metric counts it) — but
                            // skip the lane work: the last frame's `FrameEnd`
                            // drains the retained accumulators it built.
                            self.entities.pending_camera = None;
                            self.entities.sequence = self.entities.sequence.wrapping_add(1);
                            self.entities.published = Some(Snapshot { sequence: self.entities.sequence, received: now });
                            self.stats.performance.window.coalesced += 1;
                            self.stats.performance.window.snapshots += 1;
                            continue;
                        }
                    } else if superseded && !self.entities.gui_segment_start.is_some()
                        && protocol::coalesce_droppable(tag)
                    {
                        self.stats.performance.window.coalesced += 1;
                        continue;
                    }
                    match protocol::decode_record(tag, payload) {
                        Ok(update) => {
                            // Lifecycle records get named when slow: the "other"
                            // bucket covers reset/unload/asset-roots and a spike
                            // needs to say which.
                            let lifecycle = match &update {
                                Update::Reset => "reset",
                                Update::UnloadWorld => "unload-world",
                                Update::AssetRoots(_) => "asset-roots",
                                _ => "",
                            };
                            let bucket = drain_bucket(&update);
                            let t = Instant::now();
                            if superseded && matches!(update, Update::EntityShadow(_)) {
                                if let Update::EntityShadow(shadow) = update {
                                    self.entities.cache_shadow(shadow);
                                }
                            } else {
                                self.apply_update(update, now, &mut removed);
                            }
                            let elapsed = t.elapsed();
                            self.drain_times.add(bucket, elapsed);
                            if !lifecycle.is_empty() && elapsed >= Duration::from_millis(8) {
                                log::info!(target: "rustvulkan", "slow {lifecycle} record: {:.1}ms", elapsed.as_secs_f64() * 1000.0);
                            }
                        }
                        Err(err) => {
                            self.stats.performance.window.invalid += 1;
                            invalid += 1;
                            if logged < 8 {
                                logged += 1;
                                set_error(format!("dropped feed record tag {tag}: {err}"));
                            }
                        }
                    }
                }
                Err(err) => {
                    self.stats.performance.window.corrupt += 1;
                    corrupt += 1;
                    if logged < 8 {
                        logged += 1;
                        set_error(format!("feed ring corrupt ({err}); awaiting Java resend"));
                    }
                }
            }
        }
        self.stats.performance.window.bytes += drain.commit() - start;
        self.retry_deferred_textures();
        self.finish_drain(&mut removed);
        removed.clear();
        self.removed = removed;
        (corrupt, invalid)
    }

    /// Test hook: feed one v2 stream through the ring-drain path.
    #[cfg(test)]
    fn feed_records(&mut self, bytes: &[u8]) {
        let cap = bytes.len().max(64);
        let mut data = vec![0u8; cap];
        data[..bytes.len()].copy_from_slice(bytes);
        let mut drain = feed::Drain::window(&data, cap, 0, bytes.len() as u64);
        self.drain_window(&mut drain);
        assert_eq!(drain.commit(), bytes.len() as u64, "test stream fully consumed");
    }

    /// Retries `ResourceTexture` decodes whose asset files have landed since
    /// the last drain — the store fills record-by-record behind the records
    /// that name its paths, so a miss at apply time is usually transient.
    fn retry_deferred_textures(&mut self) {
        if self.deferred_resource_textures.is_empty() {
            return;
        }
        let threaded = self.world_thread.is_some();
        for (id, path) in std::mem::take(&mut self.deferred_resource_textures) {
            if let Some(image) = asset_image(&self.world, &self.asset_files, threaded, &path)
                && let Ok(mut texture) = crate::entity_textures::Texture::new(image.width, image.height, 0)
            {
                texture.rgba = image.rgba;
                self.entities.textures.begin_file(id, &path, texture);
                log::info!(target: "rustvulkan", "entity texture {id} loaded directly from {path}");
            } else if !asset_staged(&self.world, &self.asset_files, threaded, &path) {
                // Still unstaged → keep retrying; staged-but-bad already errored.
                self.deferred_resource_textures.insert(id, path);
            }
        }
    }

    fn apply_update(&mut self, update: Update, now: Instant, removed: &mut Vec<IVec3>) {
        if matches!(update, Update::FrameBegin(_)) {
            crate::loading::finish();
        }
        self.arena_reclaim.update(&update, now);
        if let Update::AssetRoots(roots) = &update {
            log::info!(target: "rustvulkan", "asset roots: {} roots, {} files staged", roots.len(), self.asset_files.len());
            // A new resource set — every shipped file is stale until Java
            // resends it (it does, right after this record, dedup cleared).
            self.asset_files.clear();
            self.pending_asset_files.clear();
            if let Some(gpu) = self.gpu.as_mut() {
                gpu.panorama.clear_faces();
            }
        }
        self.stats.feed.count(&update);
        if let Update::ResourceTexture(id, path) = &update {
            if self.entities.textures.has_file(*id, path) {
                return;
            }
            // File not staged yet → defer and retry as the store fills (records
            // can outrun their AssetFile); staged but undecodable → a real error.
            let staged = asset_staged(&self.world, &self.asset_files, self.world_thread.is_some(), path);
            if let Some(image) = asset_image(&self.world, &self.asset_files, self.world_thread.is_some(), path)
                && let Ok(mut texture) = crate::entity_textures::Texture::new(image.width, image.height, 0)
            {
                texture.rgba = image.rgba;
                self.entities.textures.begin_file(*id, path, texture);
                self.deferred_resource_textures.remove(id);
                log::info!(target: "rustvulkan", "entity texture {id} loaded directly from {path}");
            } else if staged {
                set_error(format!("could not load entity texture {path}"));
            } else if self.deferred_resource_textures.insert(*id, path.clone()).is_none() {
                log::info!(target: "rustvulkan", "entity texture {id} waiting on {path}");
            }
            return;
        }
        if let Update::AtlasSprite(name, sprite) = update {
            // Kept until replaced: the layout that follows stitches from these.
            self.atlas_sprites.insert(name, sprite);
            return;
        }
        if let Update::ModelFile(file) = update {
            // Pairs with the flat `TAG_ENTITY_MODEL` definition that follows —
            // baked on match (or deferred while the atlas layout is absent).
            self.pending_model_files.push(file);
            return;
        }
        let mut update = update;
        if let Update::StateFile(id, file) = update {
            // Bakes into the identical `StateDef` the quad path sends; defers
            // while the atlas layout is absent (UVs need sprite rects).
            if self.entities.atlas_rects.is_empty() {
                self.deferred_state_files.push((id, file));
                return;
            }
            update = Update::StateDef(id, self.bake_state_file(&file));
        }
        if let Update::EntityModel(model) = &update
            && let Some(pos) = self.pending_model_files.iter().position(|file| {
                // Pair bijectively: every file mesh is a part, and every
                // part mesh came from the file — an all-empty-node model
                // must not steal a stashed record.
                !file.pairs.is_empty()
                    && file.pairs.iter().all(|&(_, m)| model.parts.iter().any(|p| p.mesh == m))
                    && model.parts.iter().all(|p| p.mesh == 0 || file.pairs.iter().any(|&(_, m)| m == p.mesh))
            })
        {
            let file = self.pending_model_files.remove(pos);
            self.bake_model_file(file);
        }
        if let Update::AtlasLayout(id, layout) = &update {
            self.entities.atlas_handle = Some(*id);
            self.entities.atlas_rects = layout.sprites.iter()
                .map(|s| (s.name.clone(), crate::atlas::Rect {
                    u0: s.x as f32 / layout.width as f32,
                    v0: s.y as f32 / layout.height as f32,
                    u1: (s.x + s.width) as f32 / layout.width as f32,
                    v1: (s.y + s.height) as f32 / layout.height as f32,
                }))
                .collect();
            self.entities.atlas_px = layout.sprites.iter().map(|s| (s.name.clone(), (s.width, s.height))).collect();
            for file in std::mem::take(&mut self.deferred_model_bakes) {
                self.bake_model_file(file);
            }
            // A new layout replaces rects and pixels: rebake everything.
            self.state_bake_cache.clear();
            self.state_sprite_px.clear();
            for (id, file) in std::mem::take(&mut self.deferred_state_files) {
                self.apply_update(Update::StateFile(id, file), now, removed);
            }
            if layout.sprites.is_empty() {
                // Marker form: only "this handle is the blocks atlas" — the
                // pixels arrive through the plain texture readback path.
                return;
            }
            // Composing stitches ~1500 sprites with per-sprite file reads +
            // PNG decodes + mip chains — hundreds of ms, which would stall the
            // drain. With asset roots a worker owns it and `finish_drain`
            // publishes the result; the previous atlas stays bound until then
            // (at join the transition gate holds the reveal anyway). No roots
            // (tests) composes inline off the world's reader.
            if !self.asset_files.is_empty() {
                let files = self.asset_files.clone();
                let overrides = self.atlas_sprites.clone();
                let sprites = layout.sprites.len();
                let layout = layout.clone();
                let (tx, rx) = std::sync::mpsc::channel();
                if std::thread::Builder::new().name("atlas-compose".into()).spawn(move || {
                    let mut animated = Vec::new();
                    let texture = crate::atlas::compose_layout(&layout, &overrides,
                        |path| files.get(path).map(|bytes| (**bytes).clone()), &mut animated);
                    let _ = tx.send((texture, animated));
                }).is_ok() {
                    self.atlas_job = Some((*id, sprites, rx));
                    return;
                }
            }
            let threaded = self.world_thread.is_some();
            let mut animated = Vec::new();
            let texture = crate::atlas::compose_layout(layout, &self.atlas_sprites, |path| {
                asset_bytes(&self.world, &self.asset_files, threaded, path)
            }, &mut animated);
            if let Some(texture) = texture {
                log::info!(target: "rustvulkan", "atlas {id}: stitched {} sprites at {}x{} ({} levels, {} animated, {} from sent pixels)",
                    layout.sprites.len(), layout.width, layout.height,
                    crate::entity_textures::levels(layout.flags), animated.len(),
                    layout.sprites.iter().filter(|s| self.atlas_sprites.get(&s.name)
                        .is_some_and(|sent| sent.width == s.width && sent.height == s.height)).count());
                self.entities.textures.begin(*id, texture);
                self.entities.textures.set_animations(*id, animated);
            } else {
                set_error(format!("could not compose atlas layout {}x{}", layout.width, layout.height));
            }
            return;
        }
        if let Update::StateDef(id, info) = &update {
            // The damage overlay's quad mirror: `world.renders` lives on the
            // world thread when one runs, so a render-side copy rides the defs.
            let id = *id as usize;
            if self.damage_renders.len() <= id {
                self.damage_renders.resize(id + 1, None);
            }
            self.damage_renders[id] = crate::world::render_for(info);
        }
        if let Update::BlockDamage(damages) = update {
            // The crack record rides the entity lane: state defs (just applied
            // above) supply the quads, the frame camera the modelview, and the
            // calls land in `pending` before the entity records that follow.
            if self.entities.pending_fbo.is_none()
                && let Some(camera) = self.entities.pending_camera
            {
                for (list, mut call) in crate::block_damage::expand(&damages, &self.damage_renders, &self.entities.atlas_rects, &camera) {
                    call.list = self.entities.intern_generated(list);
                    self.entities.pending.push(EntityDraw::Call(std::rc::Rc::new(call)));
                }
            }
            return;
        }
        let menu_exit = matches!(update, Update::UnloadWorld);
        let previous_sequence = self.entities.sequence;
        // Large collections freed on reset are bundled and dropped on a
        // spawned thread: thousands of GpuMesh buffers, queued world meshes
        // and deferred CPU meshes otherwise deallocate serially inside the
        // drain (the 35-90ms "other" feed spike at join/leave).
        let mut dealloc: Vec<Box<dyn std::any::Any + Send>> = Vec::new();
        if let Some(update) = self.entities.apply_received(update, now) {
            let reset = matches!(update, Update::Reset | Update::UnloadWorld);
            if reset {
                self.transition = Some(now);
                self.transition_menu = menu_exit;
                self.pending_model_files.clear();
                self.deferred_model_bakes.clear();
                self.deferred_state_files.clear();
                self.state_bake_cache.clear();
                self.state_sprite_px.clear();
                self.damage_renders.clear();
                // An in-flight compose belongs to the old world's atlas;
                // dropping the receiver discards its result on arrival.
                self.atlas_job = None;
            }
            if reset || matches!(update, Update::AssetRoots(_)) {
                dealloc.push(Box::new(self.deferred_mesh.invalidate()));
            }
            // Asset files assemble chunk-by-chunk into the render-side store;
            // the record still forwards to the world mirror below (it keeps
            // its own copy — the render side reads `world`'s in inline mode).
            match &update {
                Update::AssetFile(path, total) => {
                    self.pending_asset_files.insert(path.clone(), (vec![0; *total as usize], 0));
                    self.asset_files.remove(path);
                }
                Update::AssetFileData(path, offset, data) => {
                    if let Some((buffer, received)) = self.pending_asset_files.get_mut(path) {
                        let end = *offset as usize + data.len();
                        if end <= buffer.len() {
                            buffer[*offset as usize..end].copy_from_slice(data);
                            *received += data.len() as u32;
                            if *received as usize == buffer.len() {
                                let (buffer, _) = self.pending_asset_files.remove(path).unwrap();
                                self.asset_files.insert(path.clone(), Arc::new(buffer));
                            }
                        } else {
                            self.pending_asset_files.remove(path);
                        }
                    }
                }
                _ => {}
            }
            if let Some(thread) = &self.world_thread {
                // The world lives on its thread: forward, keep only what the
                // render side needs (its own asset reader, cleared queues).
                if reset {
                    let dropped = self.ready.len();
                    dealloc.push(Box::new(std::mem::take(&mut self.ready)));
                    thread.consumed(dropped);
                }
                thread.send(crate::world_thread::ToWorld::Update(update));
            } else {
            // Prebuilt meshes stay valid unless this update re-dirties their
            // section (the world marks every section a change can affect), so
            // chunk streaming doesn't throw away meshes built ahead.
            let removed_before = removed.len();
            let mut marked = std::mem::take(&mut self.marked);
            self.world.apply(update, &mut marked, removed);
            for pos in marked.iter().chain(&removed[removed_before..]) {
                self.deferred_mesh.discard(*pos);
            }
            // The world's own dirty bookkeeping: a reset clears the set, an
            // unload drops the sections it removed.
            if reset {
                self.dirty.clear();
            }
            for pos in &removed[removed_before..] {
                self.dirty.remove(pos);
            }
            self.dirty.extend(marked.drain());
            self.marked = marked;
            }
            if reset {
                // Sections emptied before the reset aren't in `removed`;
                // drop every GPU mesh + occlusion record, not just survivors.
                dealloc.push(Box::new(std::mem::take(&mut self.meshes)));
                if let Some(gpu) = self.gpu.as_mut() {
                    dealloc.push(Box::new(std::mem::take(&mut gpu.occlusion)));
                    dealloc.push(Box::new(std::mem::take(&mut gpu.mesh_gen)));
                    gpu.visibility.invalidate();
                    gpu.translucent_order.invalidate();
                    gpu.batch_dirty = true;
                }
            }
        }
        if !dealloc.is_empty() {
            std::thread::spawn(move || drop(dealloc));
        }
        if self.entities.sequence != previous_sequence {
            self.stats.performance.window.snapshots += 1;
        }
    }

    /// Bakes a `TAG_MODEL_FILE` record into the mesh ids Java allocated —
    /// fed through `pending_lists`, so the flat `TAG_ENTITY_MODEL` that
    /// referenced them sees ordinary lists. Deferred (once) while the atlas
    /// layout hasn't landed, since face UVs map through sprite rects.
    fn bake_model_file(&mut self, file: crate::model_bake::ModelFile) {
        if self.entities.atlas_rects.is_empty() {
            self.deferred_model_bakes.push(file);
            return;
        }
        let threaded = self.world_thread.is_some();
        let mut read = |path: &str| asset_bytes(&self.world, &self.asset_files, threaded, path);
        match crate::model_bake::bake(&file.path, &mut read, &self.entities.atlas_rects, &self.entities.atlas_px) {
            Ok(groups) => {
                for list in crate::model_bake::group_lists(&groups, &file.pairs) {
                    self.entities.pending_lists.insert(list.id, vec![list]);
                }
            }
            Err(err) => set_error(format!("model file {}: {err}", file.path)),
        }
    }

    /// Bakes a `TAG_STATE_FILE`'s parts into the `StateDef` the world mirror
    /// consumes — an empty quad list on failure, matching `bake()` returning
    /// null on the quad path (the def still carries flags/tint/sprites).
    fn bake_state_file(&mut self, file: &crate::world::StateFileInfo) -> crate::world::StateInfo {
        let mut quads: Vec<crate::world::StateQuad> = Vec::new();
        let mut failed = None;
        for part in &file.parts {
            let baked = match self.state_bake_cache.get(part) {
                Some(hit) => Some(hit.clone()),
                None => {
                    let threaded = self.world_thread.is_some();
                    let mut io = StateSpriteIo {
                        world: &self.world,
                        files: &self.asset_files,
                        overrides: &self.atlas_sprites,
                        dims: &self.entities.atlas_px,
                        threaded,
                        cache: &mut self.state_sprite_px,
                    };
                    match crate::model_bake::bake_state(
                        std::slice::from_ref(part),
                        &mut io,
                        &self.entities.atlas_rects,
                        &self.entities.atlas_px,
                    ) {
                        Ok(q) => {
                            let rc = std::rc::Rc::new(q);
                            self.state_bake_cache.insert(part.clone(), rc.clone());
                            Some(rc)
                        }
                        Err(err) => {
                            failed = Some(format!("{}: {err}", part.path));
                            None
                        }
                    }
                }
            };
            match baked {
                Some(q) => quads.extend_from_slice(&q),
                None => {
                    // A part Java could not have pre-validated (asset IO,
                    // corrupt JSON) — the whole state fails like a missing
                    // model rather than drawing half its geometry.
                    if let Some(err) = failed {
                        log::warn!(target: "rustvulkan", "state file bake failed: {err}");
                    }
                    quads = Vec::new();
                    break;
                }
            }
        }
        crate::world::StateInfo {
            flags: file.flags,
            map_color: file.map_color,
            tint: file.tint,
            tint_kinds: file.tint_kinds,
            model: file.model.clone(),
            quads: std::sync::Arc::new(quads),
            sprites: file.sprites.as_slice().into(),
        }
    }

    fn finish_drain(&mut self, removed: &mut Vec<IVec3>) {
        // A finished atlas compose publishes here — as far as the drain is
        // concerned it's one texture record; draws bind the previous atlas
        // until this lands.
        let mut composed = None;
        let mut dead = false;
        if let Some((_, _, rx)) = &self.atlas_job {
            match rx.try_recv() {
                Ok(result) => composed = Some(result),
                Err(std::sync::mpsc::TryRecvError::Empty) => {}
                Err(std::sync::mpsc::TryRecvError::Disconnected) => dead = true,
            }
        }
        if dead {
            self.atlas_job = None;
            set_error("atlas compose worker finished without a result".into());
        }
        if let Some((texture, animated)) = composed
            && let Some((id, sprites, _)) = self.atlas_job.take()
        {
            match texture {
                Some(texture) => {
                    log::info!(target: "rustvulkan", "atlas {id}: stitched {sprites} sprites at {}x{} ({} levels, {} animated)",
                        texture.width, texture.height,
                        crate::entity_textures::levels(texture.flags), animated.len());
                    self.entities.textures.begin(id, texture);
                    self.entities.textures.set_animations(id, animated);
                }
                None => set_error("could not compose atlas layout".into()),
            }
        }
        for pos in removed.drain(..) {
            let had_mesh = self.meshes.remove(&pos).is_some();
            if let Some(gpu) = self.gpu.as_mut() {
                gpu.occlusion.remove(pos);
                if had_mesh {
                    gpu.visibility.invalidate();
                }
            }
        }
        // A reset's scattered state: free a few chunks per drain instead of
        // the whole structure's deallocations in one frame.
        let trash_deadline = Instant::now() + Duration::from_millis(2);
        while let Some(item) = self.entities.trash.pop_front() {
            drop(item);
            if self.entities.trash.is_empty() || Instant::now() >= trash_deadline {
                break;
            }
        }
        if let Some(gpu) = self.gpu.as_mut() {
            for id in self.entities.dirty_lists.drain() {
                gpu.entities.invalidate(id);
                gpu.gui.invalidate_list(id);
            }
            for id in self.entities.textures.dirty.drain() {
                gpu.entities.invalidate_texture(id);
                gpu.gui.invalidate();
            }
            // Rust-side atlas animation: writes current frames into the CPU
            // copies and queues the regions the loop below uploads.
            self.entities.textures.animate(Instant::now());
            for region in self.entities.textures.regions.drain(..) {
                gpu.entities.patch_texture(&gpu.queue, &region,
                    self.entities.textures.ready.get(&region.id));
            }
        }
    }

    /// World-thread mode: takes in everything the world thread produced, then
    /// uploads received meshes nearest first within the per-frame budget. The
    /// render thread never meshes or waits here.
    fn receive_world(&mut self, camera: Camera) {
        let Some(thread) = &self.world_thread else {
            return;
        };
        // The eye must keep tracking the camera even while a transition holds
        // every present: dirty sections are meshed nearest-first against it,
        // and a stale eye (the thread starts at the origin) meshes the
        // player's own neighbourhood last.
        thread.send(crate::world_thread::ToWorld::Eye {
            eye: camera.pos.as_vec3() / 16.0,
            occlusion: None,
        });
        let Some(gpu) = self.gpu.as_mut() else {
            return;
        };
        if gpu.mesher.is_none() && !gpu.gpu_off_notified {
            gpu.gpu_off_notified = true;
            thread.send(crate::world_thread::ToWorld::GpuOff);
        }
        use crate::world_thread::FromWorld;
        let mut consumed = 0;
        while let Some(message) = thread.try_recv() {
            match message {
                FromWorld::Mesh(pos, mesh) => {
                    *gpu.mesh_gen.entry(pos).or_default() += 1;
                    if self.ready.insert(pos, mesh).is_some() {
                        consumed += 1; // superseded by the newer mesh
                    }
                }
                FromWorld::GpuDefs(table, has_sky, ao) => {
                    if let Some(mesher) = gpu.mesher.as_mut() {
                        mesher.set_states(&gpu.device, &gpu.queue, &table);
                        mesher.set_env(&gpu.queue, has_sky, ao);
                    }
                }
                FromWorld::GpuSection(pos, slot, extras) => {
                    if let Some(mesher) = gpu.mesher.as_mut() {
                        mesher.put_section(&gpu.device, &gpu.queue, pos, Some(&slot), extras);
                    }
                }
                FromWorld::GpuMesh(pos, occlusion, tints) => {
                    let epoch = gpu.mesh_gen.entry(pos).or_default();
                    *epoch += 1;
                    if let Some(mesher) = gpu.mesher.as_mut() {
                        mesher.enqueue(pos, occlusion, tints, *epoch);
                    }
                    consumed += 1;
                }
                FromWorld::Removed(pos) => {
                    if self.ready.remove(&pos).is_some() {
                        consumed += 1;
                    }
                    gpu.mesh_gen.remove(&pos);
                    if let Some(mesher) = gpu.mesher.as_mut() {
                        mesher.remove_section(pos);
                    }
                    gpu.occlusion.remove(pos);
                    if self.meshes.remove(&pos).is_some() {
                        gpu.visibility.invalidate();
                    }
                }
                FromWorld::Reset => {
                    // Meshes of the old world that arrived before this point.
                    // GPU buffers + CPU vertex data die on a helper thread —
                    // freeing them here cost 10+ms inside prepare.
                    consumed += self.ready.len();
                    let trash = (std::mem::take(&mut self.ready), std::mem::take(&mut self.meshes),
                        std::mem::take(&mut gpu.occlusion), std::mem::take(&mut gpu.mesh_gen));
                    std::thread::spawn(move || drop(trash));
                    if let Some(mesher) = gpu.mesher.as_mut() {
                        mesher.clear();
                    }
                    gpu.visibility.invalidate();
                    gpu.translucent_order.invalidate();
                    gpu.batch_dirty = true;
                }
                FromWorld::Env(env, version) => self.world_env = Some((env, version)),
                FromWorld::Samplers(samplers) => self.world_samplers = samplers,
                FromWorld::OcclusionSafe(safe) => self.occlusion_safe = safe,
                FromWorld::Pending(count, deferred, sections) => {
                    self.world_pending = count;
                    self.world_deferred = deferred;
                    self.world_sections = sections;
                }
            }
        }
        // Collect finished GPU meshes and decline-list sections back to the
        // world thread for a CPU rebuild.
        if let Some(mesher) = gpu.mesher.as_mut() {
            mesher.flush_slots(&gpu.queue);
            let out = mesher.frame(&gpu.device, &gpu.queue);
            for mo in out.meshes {
                if gpu.mesh_gen.get(&mo.pos).copied() != Some(mo.epoch) {
                    continue; // superseded by a newer mesh send while in flight
                }
                gpu.occlusion.set(mo.pos, mo.occlusion);
                if mo.opaque.is_empty() && mo.translucent.is_empty() {
                    if self.meshes.remove(&mo.pos).is_some() {
                        gpu.visibility.invalidate();
                    }
                } else {
                    let previous = self.meshes.remove(&mo.pos);
                    self.meshes.insert(mo.pos, gpu.upload_packed(mo, previous));
                }
            }
            for pos in out.remesh {
                thread.send(crate::world_thread::ToWorld::Remesh(pos));
            }
        }
        if !self.ready.is_empty() {
            let eye = camera.pos.as_vec3() / 16.0;
            let mut order: Vec<IVec3> = self.ready.keys().copied().collect();
            // Upload order is nearest-first, but a full sort of a deep backlog ran
            // O(n log n) every frame: partition the nearest window in O(n) (the
            // same trick the world thread's own queue uses), then sort just it.
            const ORDER_WINDOW: usize = 512;
            let window = ORDER_WINDOW.min(order.len());
            order.select_nth_unstable_by(window - 1, |a, b| {
                a.as_vec3().distance_squared(eye).total_cmp(&b.as_vec3().distance_squared(eye))
            });
            order.truncate(window);
            order.sort_by(|a, b| a.as_vec3().distance_squared(eye).total_cmp(&b.as_vec3().distance_squared(eye)));
            let start = Instant::now();
            // A held transition frame has nothing else to draw: give uploads a
            // frame-sized slice and no byte cap so freshly meshed sections
            // reach `meshes` while the gate is still holding. A deep backlog
            // outside a transition gets the open byte budget too — the time
            // cap still bounds the frame's upload work.
            let deep = self.world_pending + self.ready.len() > ORDER_WINDOW;
            let (cap, mut budget) = if self.transition.is_some() {
                (Duration::from_millis(50), crate::terrain_upload::MeshBudget::unlimited())
            } else if deep {
                (MESH_BUDGET, crate::terrain_upload::MeshBudget::unlimited())
            } else {
                (MESH_BUDGET, crate::terrain_upload::MeshBudget::default())
            };
            for pos in order {
                if start.elapsed() > cap {
                    break;
                }
                let mesh = &self.ready[&pos];
                let vertices = (mesh.opaque.len() as u64 * 4) + mesh.translucent.len() as u64;
                let bytes = vertices * (size_of::<Vertex>() as u64 + 6);
                let previous = self.meshes.get(&pos).and_then(|m| m.opaque.as_ref()).and_then(OpaqueMesh::allocation);
                if gpu.terrain_batch.as_ref().is_some_and(|batch| !batch.can_upload(mesh.opaque.len(), previous))
                    || !budget.admit(bytes)
                {
                    gpu.mesh_deferrals += 1;
                    break;
                }
                let mesh = self.ready.remove(&pos).unwrap();
                consumed += 1;
                gpu.occlusion.set(pos, mesh.occlusion);
                if mesh.is_empty() {
                    if self.meshes.remove(&pos).is_some() {
                        gpu.visibility.invalidate();
                    }
                } else {
                    let previous = self.meshes.remove(&pos);
                    self.meshes.insert(pos, gpu.upload(&mesh, previous));
                }
            }
            gpu.mesh_upload_peak = gpu.mesh_upload_peak.max(budget.bytes());
        }
        thread.consumed(consumed);
    }

    /// Rebuilds dirty section meshes, nearest first, within the per-frame budget.
    fn remesh(&mut self, camera: Camera) {
        if self.world_thread.is_some() {
            self.receive_world(camera);
            return;
        }
        let Some(gpu) = self.gpu.as_mut() else {
            return;
        };
        if self.dirty.is_empty() {
            return;
        }
        let eye = camera.pos.as_vec3() / 16.0;
        let mut order: Vec<IVec3> = self.dirty.iter().copied().collect();
        order.sort_by(|a, b| a.as_vec3().distance_squared(eye).total_cmp(&b.as_vec3().distance_squared(eye)));
        let start = Instant::now();
        let mut budget = crate::terrain_upload::MeshBudget::default();
        // Batches of the nearest dirty sections mesh in parallel on worker
        // threads; uploads stay here (the GPU objects belong to this thread)
        // and keep the nearest-first order, upload budget and deferral rules.
        let batch_size = mesh_workers() * 4;
        let mut next = 0;
        'batches: while next < order.len() && start.elapsed() <= MESH_BUDGET {
            let mut batch = Vec::with_capacity(batch_size);
            while next < order.len() && batch.len() < batch_size {
                let pos = order[next];
                next += 1;
                if !self.world.contains(pos) {
                    self.dirty.remove(&pos);
                    let had_mesh = self.meshes.remove(&pos).is_some();
                    gpu.occlusion.remove(pos);
                    if had_mesh {
                        gpu.visibility.invalidate();
                    }
                    continue;
                }
                batch.push(pos);
            }
            let missing: Vec<IVec3> = batch.iter().copied().filter(|&pos| !self.deferred_mesh.contains(pos)).collect();
            let mut built: FxHashMap<IVec3, crate::world::Mesh> =
                missing.iter().copied().zip(mesh_parallel(&self.world, &missing)).collect();
            for (i, &pos) in batch.iter().enumerate() {
                let Some(mesh) = self.deferred_mesh.take(pos).or_else(|| built.remove(&pos)) else {
                    continue;
                };
                let vertices = (mesh.opaque.len() as u64 * 4) + mesh.translucent.len() as u64;
                let bytes = vertices * (size_of::<Vertex>() as u64 + 6);
                let previous = self.meshes.get(&pos).and_then(|m| m.opaque.as_ref()).and_then(OpaqueMesh::allocation);
                if gpu.terrain_batch.as_ref().is_some_and(|batch| !batch.can_upload(mesh.opaque.len(), previous))
                    || !budget.admit(bytes)
                {
                    // Out of upload budget: this mesh and the rest of the batch
                    // wait for the next frame instead of being rebuilt.
                    gpu.mesh_deferrals += 1;
                    self.deferred_mesh.store(pos, mesh);
                    for rest in &batch[i + 1..] {
                        if let Some(mesh) = built.remove(rest) {
                            self.deferred_mesh.store(*rest, mesh);
                        }
                    }
                    break 'batches;
                }
                self.dirty.remove(&pos);
                gpu.occlusion.set(pos, mesh.occlusion);
                if mesh.is_empty() {
                    if self.meshes.remove(&pos).is_some() {
                        gpu.visibility.invalidate();
                    }
                } else {
                    let previous = self.meshes.remove(&pos);
                    self.meshes.insert(pos, gpu.upload(&mesh, previous));
                }
            }
        }
        gpu.mesh_upload_peak = gpu.mesh_upload_peak.max(budget.bytes());
    }

    fn report(&mut self) {
        let now = Instant::now();
        if let Some(report) = self.stats.performance.report(now, self.entities.published) {
            if let Some(gpu) = &self.gpu {
                let pending = if self.world_thread.is_some() { self.world_pending + self.ready.len() } else { self.dirty.len() };
                gpu.window.set_title(&report.title(self.stats.drawn, self.meshes.len(), pending));
            }
            if let Some(combined) = &mut self.stats.performance_log {
                combined.merge(report);
            } else {
                self.stats.performance_log = Some(report);
            }
            if self.stats.performance_log.as_ref().is_some_and(|r| r.elapsed >= FEED_LOG_INTERVAL) {
                let combined = self.stats.performance_log.take().unwrap();
                if debug_enabled("stats")
                    && let Some(gpu) = &mut self.gpu {
                    log::info!(target: "rustvulkan", "{combined}; surface {}x{}, configured {:?}, requested latency {}, borderless {}, front-to-back {}; post effect/outlines {}/{}; opaque last-frame sections/API calls {}/{}, translucent sections/API calls {}/{}, batching {}; remesh peak estimated bytes/deferrals {}/{}; deferred CPU mesh bytes/hits {}/{}; {}", gpu.config.width, gpu.config.height, gpu.config.present_mode, gpu.config.desired_maximum_frame_latency, matches!(gpu.window.fullscreen(), Some(Fullscreen::Borderless(_))), gpu.sort_opaque, self.entities.post_effect, self.entities.frame_outline.len(), gpu.opaque_sections, gpu.opaque_calls, gpu.translucent_sections, gpu.translucent_calls, gpu.batch_opaque && gpu.batched_pipeline.is_some(), gpu.mesh_upload_peak, gpu.mesh_deferrals, self.deferred_mesh.bytes(), self.deferred_mesh.hits, gpu.terrain_batch.as_ref().map_or_else(|| "arena unavailable".into(), TerrainBatch::diagnostics));
                    log::info!(target: "rustvulkan", "{}; culled opaque/translucent {}/{}", gpu.occlusion.diagnostics(), gpu.visibility.culled.0, gpu.visibility.culled.1);
                    log::info!(target: "rustvulkan", "{}; {}", gpu.entities.diagnostics(), gpu.gui.diagnostics());
                    if let Some(report) = gpu.acquire_profiler.report() {
                        log::info!(target: "rustvulkan", "{report}");
                    }
                }
            }
        }
        let logged = *self.stats.feed_logged.get_or_insert(now);
        if now - logged >= FEED_LOG_INTERVAL && self.stats.feed != FeedCounts::default() {
            let f = std::mem::take(&mut self.stats.feed);
            self.stats.feed_logged = Some(now);
            if debug_enabled("stats") {
                let (mut sections, states, bytes) = self.world.stats();
                if self.world_thread.is_some() {
                    sections = self.world_sections;
                }
                let pending = if self.world_thread.is_some() { self.world_pending + self.ready.len() } else { self.dirty.len() };
                let tf = self.stats.fog_state;
                log::info!(
                    target: "rustvulkan",
                    "feed: +{} sections, +{} actual-state cells, +{} set-blocks, +{} states, +{} unloads, {} resets, +{} light, {} pending ({} parked) | mirror: {sections} sections ({} KiB), {states} states, {} meshes | fog mode {} {:.2}..{:.2} d{:.3} rgb {:.2},{:.2},{:.2} lm {:08x}/{:08x}/{:08x}",
                    f.sections, f.overrides, f.set_blocks, f.states, f.unloads, f.resets, f.light, pending, self.world_deferred, bytes / 1024, self.meshes.len(),
                    tf.params[0], tf.params[1], tf.params[2], tf.params[3], tf.color[0], tf.color[1], tf.color[2],
                    self.stats.lightmap_probe[0], self.stats.lightmap_probe[1], self.stats.lightmap_probe[2]
                );
                log::info!(
                    target: "rustvulkan",
                    "entities: {} lists known, {} textures ({:.1} MiB CPU pixels released after upload), {} list calls ({} first-person), {} pose repeats missed, {} shadow repeats missed, pose draw cache {}/{} hits/misses, +{} records",
                    self.entities.lists.len(), self.entities.textures.ready.len(),
                    self.stats.texture_bytes_freed as f64 / (1024.0 * 1024.0),
                    self.entities.frame.len(),
                    self.entities.frame.iter().filter(|c| c.state.flags & crate::entity_state::HAND != 0).count(),
                    std::mem::take(&mut self.entities.pose_misses),
                    std::mem::take(&mut self.entities.shadow_misses),
                    std::mem::take(&mut self.entities.pose_draw_hits),
                    std::mem::take(&mut self.entities.pose_draw_misses),
                    f.entity_records
                );
                if let Some(call) = self.entities.frame.first()
                    && debug_enabled("entityprobe")
                {
                    let mv = Mat4::from_cols_array(&call.modelview);
                    let cap = self.entities.camera;
                    log::info!(
                        target: "rustvulkan",
                        "entity probe: capture cam yaw {:.1} pitch {:.1} eye {:.2?}; first call eye-space pos {:.2?} color {:.2?} lm {:.0?} det {:.2}",
                        cap.yaw, cap.pitch, cap.eye, mv.w_axis.truncate(), call.color, call.lightmap, glam::Mat3::from_mat4(mv).determinant()
                    );
                }
            }
        }
    }
}

/// The instance and window surface, created on the window's thread: winit only
/// hands out the native window handle there (Windows), while everything after
/// it — adapter, device, swapchain configure, presents — runs on the render thread.
struct SurfaceParts {
    instance: wgpu::Instance,
    surface: wgpu::Surface<'static>,
}

impl SurfaceParts {
    fn new(window: &Arc<Window>) -> Result<Self, String> {
        let instance = wgpu::Instance::new(wgpu::InstanceDescriptor {
            backends: if debug_flag("dx12") { wgpu::Backends::DX12 } else { wgpu::Backends::VULKAN },
            ..wgpu::InstanceDescriptor::new_without_display_handle()
        });
        let surface = instance
            .create_surface(window.clone())
            .map_err(|e| format!("create_surface: {e}"))?;
        Ok(Self { instance, surface })
    }
}

impl Drop for Gpu {
    /// A held transition can leave an acquired image stashed at shutdown. Fields
    /// drop in declaration order — `surface` before `stashed` — and destroying the
    /// swapchain under a live `SurfaceTexture` panics in wgpu, so release it first.
    fn drop(&mut self) {
        self.stashed = None;
    }
}

impl Gpu {
    fn new(window: Arc<Window>, parts: SurfaceParts) -> Result<Self, String> {
        let SurfaceParts { instance, surface } = parts;
        let adapter = pollster::block_on(instance.request_adapter(&wgpu::RequestAdapterOptions {
            power_preference: wgpu::PowerPreference::HighPerformance,
            compatible_surface: Some(&surface),
            ..Default::default()
        }))
        .map_err(|e| format!("request_adapter: {e}"))?;
        let info = adapter.get_info();
        log::info!(target: "rustvulkan", "adapter {:?}: {} (driver {} {})", info.backend, info.name, info.driver, info.driver_info);
        let batch_supported = terrain_batch::supported(adapter.features(), adapter.get_downlevel_capabilities().flags);
        let batch_features = if batch_supported { terrain_batch::FEATURES } else { wgpu::Features::empty() };
        let timing_disabled = debug_flag("nogputiming");
        let timing_features = crate::gpu_timing::requested_features(adapter.features(), timing_disabled);
        if timing_disabled {
            log::info!(target: "rustvulkan", "GPU timing disabled by nogputiming (restart required to change)");
        }
        let (device, queue) = pollster::block_on(adapter.request_device(&wgpu::DeviceDescriptor {
            label: Some("rustvulkan"),
            required_features: wgpu::Features::IMMEDIATES | batch_features | timing_features,
            required_limits: wgpu::Limits {
                max_immediate_size: 16,
                max_buffer_size: adapter.limits().max_buffer_size,
                // The GPU mesher's section store is a single storage binding —
                // worth ~48k sections when the adapter allows it (≈800MB).
                max_storage_buffer_binding_size: adapter.limits().max_storage_buffer_binding_size,
                // The mesher binds 10 storage buffers + 1 uniform per stage.
                max_storage_buffers_per_shader_stage: adapter.limits().max_storage_buffers_per_shader_stage,
                ..Default::default()
            },
            ..Default::default()
        }))
        .map_err(|e| format!("request_device: {e}"))?;
        // wgpu's default handler panics; log and keep going instead.
        device.on_uncaptured_error(Arc::new(|err| set_error(format!("wgpu device error: {err}"))));
        // wgpu reports a lost device only through this callback; errors caused
        // by the loss are otherwise swallowed and the surface just goes dead.
        device.set_device_lost_callback(|reason, message| {
            DEVICE_LOST.store(true, Ordering::Release);
            set_error(format!("GPU device lost ({reason:?}): {message}. Rendering has stopped; restart the game."));
        });

        let size = window.inner_size();
        crate::camera::set_surface_size(size.width, size.height);
        let mut config = surface
            .get_default_config(&adapter, size.width.max(1), size.height.max(1))
            .ok_or("surface not supported by adapter")?;
        // Vanilla blends raw 0..1 values with no sRGB encoding; a non-sRGB swapchain does the same.
        let caps = surface.get_capabilities(&adapter);
        if let Some(&linear) = caps.formats.iter().find(|f| !f.is_srgb()) {
            config.format = linear;
        }
        log::info!(target: "rustvulkan", "surface format {:?} (offered {:?})", config.format, caps.formats);
        // Uncapped by default so the debug view shows the renderer's real frame rate
        // (Immediate, or Mailbox where tearing isn't supported); RUSTVULKAN_VSYNC=1 caps it.
        let vsync = std::env::var("RUSTVULKAN_VSYNC").is_ok_and(|v| v == "1" || v.eq_ignore_ascii_case("true"));
        config.present_mode = present_mode(vsync, debug_flag("mailbox"), &caps.present_modes);
        // F2 screenshots copy the presented image (screenshot.rs) where the surface allows it.
        let frame_copy = caps.usages.contains(wgpu::TextureUsages::COPY_SRC);
        if frame_copy {
            config.usage |= wgpu::TextureUsages::COPY_SRC;
        }
        config.desired_maximum_frame_latency = requested_frame_latency(debug_flag("latency1"), debug_flag("latency2"), debug_flag("latency3"));
        log::info!(target: "rustvulkan", "present mode: {:?}, supported {:?}, requested maximum frame latency {}", config.present_mode, caps.present_modes, config.desired_maximum_frame_latency);
        surface.configure(&device, &config);
        let depth = create_depth(&device, &config);

        let shader = device.create_shader_module(wgpu::ShaderModuleDescriptor {
            label: Some("terrain"),
            source: wgpu::ShaderSource::Wgsl(SHADER.into()),
        });
        let globals = device.create_buffer(&wgpu::BufferDescriptor {
            label: Some("globals"),
            size: size_of::<Globals>() as u64,
            usage: wgpu::BufferUsages::UNIFORM | wgpu::BufferUsages::COPY_DST,
            mapped_at_creation: false,
        });
        let bind_layout = terrain_bind_layout(&device);
        // Per-layer terrain samplers from the captured GL state (BASE until published).
        // The `mips` debug token forces the full chain on mippable layers; the entity
        // fire atlas keeps its own sampler policy.
        let force_mips = debug_flag("mips");
        let terrain_states: [_; 4] = std::array::from_fn(|layer| {
            crate::terrain_sampling::SamplerState::BASE.effective(force_mips, layer)
        });
        let terrain_samplers: [_; 4] = std::array::from_fn(|layer| {
            device.create_sampler(&terrain_states[layer].descriptor(0))
        });
        // The entity fire atlas with mipmaps: GL_NEAREST_MIPMAP_LINEAR / GL_NEAREST.
        let sampler = device.create_sampler(&wgpu::SamplerDescriptor {
            label: Some("atlas"),
            mag_filter: wgpu::FilterMode::Nearest,
            min_filter: wgpu::FilterMode::Nearest,
            mipmap_filter: wgpu::MipmapFilterMode::Linear,
            lod_max_clamp: if force_mips { 32.0 } else { 0.0 },
            ..Default::default()
        });
        let (_, placeholder) = create_atlas_texture(&device, &queue, 1, &[vec![255; 4]]);
        // Vanilla's lightmap texture: linear filtering, clamped (EntityRenderer.enableLightmap).
        let lightmap = device.create_texture(&wgpu::TextureDescriptor {
            label: Some("lightmap"),
            size: wgpu::Extent3d { width: 16, height: 16, depth_or_array_layers: 1 },
            mip_level_count: 1,
            sample_count: 1,
            dimension: wgpu::TextureDimension::D2,
            // lightmapColors are 0xAARRGGBB ints: little-endian bytes B, G, R, A.
            format: wgpu::TextureFormat::Bgra8Unorm,
            usage: wgpu::TextureUsages::TEXTURE_BINDING | wgpu::TextureUsages::COPY_DST,
            view_formats: &[],
        });
        let lightmap_view = lightmap.create_view(&Default::default());
        let lightmap_sampler = device.create_sampler(&wgpu::SamplerDescriptor {
            label: Some("lightmap"),
            mag_filter: wgpu::FilterMode::Linear,
            min_filter: wgpu::FilterMode::Linear,
            ..Default::default()
        });
        let bind_group = create_bind_group(&device, &bind_layout, &globals, &placeholder, &terrain_samplers, &lightmap_view, &lightmap_sampler);
        let layout = device.create_pipeline_layout(&wgpu::PipelineLayoutDescriptor {
            label: Some("terrain"),
            bind_group_layouts: &[Some(&bind_layout)],
            immediate_size: 16,
        });
        let terrain = |label: &str, blend: Option<wgpu::BlendState>, depth_write: bool, cull: Option<wgpu::Face>, layout: &wgpu::PipelineLayout, entry: &str| {
            device.create_render_pipeline(&wgpu::RenderPipelineDescriptor {
                label: Some(label),
                layout: Some(layout),
                vertex: wgpu::VertexState {
                    module: &shader,
                    entry_point: Some(entry),
                    compilation_options: Default::default(),
                    buffers: &[Some(wgpu::VertexBufferLayout {
                        array_stride: size_of::<crate::world::GpuVertex>() as u64,
                        step_mode: wgpu::VertexStepMode::Vertex,
                        attributes: &crate::world::GPU_VERTEX_ATTRIBUTES,
                    }), (entry == "vs_batched").then_some(wgpu::VertexBufferLayout {
                        array_stride: 16, step_mode: wgpu::VertexStepMode::Instance,
                        attributes: &wgpu::vertex_attr_array![4 => Float32x4],
                    })],
                },
                primitive: wgpu::PrimitiveState { cull_mode: cull, ..Default::default() },
                depth_stencil: Some(wgpu::DepthStencilState {
                    format: DEPTH_FORMAT,
                    depth_write_enabled: Some(depth_write),
                    // GL_LEQUAL in reverse-Z: coplanar later quads win (grass side overlay over its base).
                    depth_compare: Some(wgpu::CompareFunction::GreaterEqual),
                    stencil: Default::default(),
                    bias: Default::default(),
                }),
                multisample: Default::default(),
                fragment: Some(wgpu::FragmentState {
                    module: &shader,
                    entry_point: Some("fs_main"),
                    compilation_options: Default::default(),
                    targets: &[Some(wgpu::ColorTargetState { format: config.format, blend, write_mask: wgpu::ColorWrites::ALL })],
                }),
                multiview_mask: None,
                cache: None,
            })
        };
        let pipeline = terrain("terrain", None, true, Some(wgpu::Face::Back), &layout, "vs_main");
        // The translucent layer: blended (SRC_ALPHA, ONE_MINUS_SRC_ALPHA, ONE, ZERO), depthMask(false).
        let translucent = terrain(
            "translucent",
            Some(wgpu::BlendState {
                color: wgpu::BlendComponent {
                    src_factor: wgpu::BlendFactor::SrcAlpha,
                    dst_factor: wgpu::BlendFactor::OneMinusSrcAlpha,
                    operation: wgpu::BlendOperation::Add,
                },
                alpha: wgpu::BlendComponent { src_factor: wgpu::BlendFactor::One, dst_factor: wgpu::BlendFactor::Zero, operation: wgpu::BlendOperation::Add },
            }),
            false,
            Some(wgpu::Face::Back),
            &layout,
            "vs_main",
        );
        let terrain_batch = Some(TerrainBatch::new(&device, batch_supported));
        let batched_pipeline = batch_supported.then(|| {
            terrain("batched terrain", None, true, Some(wgpu::Face::Back), &layout, "vs_batched")
        });
        let batched_translucent = batch_supported.then(|| {
            terrain("batched translucent", Some(wgpu::BlendState {
                color: wgpu::BlendComponent {
                    src_factor: wgpu::BlendFactor::SrcAlpha,
                    dst_factor: wgpu::BlendFactor::OneMinusSrcAlpha,
                    operation: wgpu::BlendOperation::Add,
                },
                alpha: wgpu::BlendComponent { src_factor: wgpu::BlendFactor::One, dst_factor: wgpu::BlendFactor::Zero, operation: wgpu::BlendOperation::Add },
            }), false, Some(wgpu::Face::Back), &layout, "vs_batched")
        });
        log::info!(target: "rustvulkan", "shared opaque terrain arena enabled; indirect drawing available: {batch_supported}");

        let sky = SkyRenderer::new(&device, &queue, config.format, DEPTH_FORMAT);
        let mut entities = EntityRenderer::new(&device, &queue, config.format, DEPTH_FORMAT, &lightmap_view, &lightmap_sampler);
        let panorama = crate::panorama::Renderer::new(&device);
        entities.set_external_texture(crate::panorama::TEXTURE, panorama.output());
        let selection = crate::selection_box::Renderer::new(&device, config.format, DEPTH_FORMAT);
        let weather = crate::weather::Renderer::new(&device, config.format, DEPTH_FORMAT, &lightmap_view, &lightmap_sampler);
        let gui = crate::gui_renderer::GuiRenderer::new(&device, entities.texture_layout(), config.format, DEPTH_FORMAT);
        let timing = crate::gpu_timing::GpuTiming::new(&device, &queue);
        log::info!(target: "rustvulkan", "sampled GPU draw-pass timestamps available: {}; draw-encoder timestamps: {}",
            timing.is_some(), device.features().contains(wgpu::Features::TIMESTAMP_QUERY_INSIDE_ENCODERS));
        log::info!(target: "rustvulkan", "acquisition split profiling compiled: {}; enable with profileacquire (diagnostic build timings include tracing overhead)", crate::acquire_profile::AVAILABLE);
        let post = crate::post::Post::new(&device, config.format);
        // Compute-mesh sections when the storage binding fits a worthwhile slot
        // store; the world thread keeps unsupported sections on the CPU path.
        let mesher = crate::gpu_mesh::GpuMesher::new(&device);
        Ok(Self {
            mesher,
            mesh_gen: FxHashMap::default(),
            gpu_off_notified: false,
            terrain_batch, batched_pipeline, batched_translucent, batch_opaque: !debug_flag("directterrain"),
            was_batching: false, translucent_batch_ready: false, pending_meshes: Arc::new(AtomicU32::new(0)),
            opaque_calls: 0, opaque_sections: 0, translucent_calls: 0, translucent_sections: 0,
            mesh_upload_peak: 0, mesh_deferrals: 0,
            visibility: Visibility::default(), occlusion: crate::occlusion::Cache::default(), occlusion_enabled: !debug_flag("noocclusion"), batch_dirty: true, batch_ready: false, uploaded_globals: None, uploaded_lightmap: None,
            translucent_order: TranslucentOrder::default(),
            timing, sort_opaque: !debug_flag("unsorted"), debug_polled: Instant::now(),
            profile_acquire: debug_flag("profileacquire"), profile_encode: debug_flag("profileencode"), acquire_profiler: acquire_profiler(),
            vsync, present_modes: caps.present_modes,
            window,
            game_framebuffer: [0, 0],
            surface,
            frame_copy,
            stashed: None,
            acquire_timeouts: 0,
            reconfigured_at: None,
            rebuild_failures: 0,
            hidden: false,
            device,
            queue,
            config,
            depth,
            pipeline,
            translucent,
            globals,
            bind_layout,
            bind_group,
            sampler,
            force_mips,
            terrain_states,
            terrain_samplers,
            terrain_available_level: 0,
            samplers_built_for: 0,
            atlas_view: None,
            lightmap,
            lightmap_view,
            lightmap_sampler,
            sky,
            entities,
            selection,
            weather,
            gui,
            panorama,
            post,
            env_version: None,
            atlas_bound: None,
            fbo_renderers: FxHashMap::default(),
            fbo_targets: FxHashMap::default(),
        })
    }

    /// Binds a texture view as the terrain atlas — the composed copy of
    /// vanilla's blocks atlas (or the readback fallback), shared with entity
    /// draws. Rebuilds the terrain bind group and the entity fire's atlas
    /// group; mip count goes to the layer samplers for their LOD clamps.
    fn bind_terrain_atlas(&mut self, view: &wgpu::TextureView, levels: u32, rects: &FxHashMap<String, crate::atlas::Rect>) {
        self.terrain_available_level = levels.saturating_sub(1);
        let zero = crate::atlas::Rect { u0: 0.0, v0: 0.0, u1: 0.0, v1: 0.0 };
        let fire_rects = ["minecraft:blocks/fire_layer_0", "minecraft:blocks/fire_layer_1"]
            .map(|name| rects.get(name).copied().unwrap_or(zero));
        self.entities.set_block_atlas(&self.device, &self.queue, view, &self.sampler, fire_rects);
        self.bind_group = create_bind_group(
            &self.device,
            &self.bind_layout,
            &self.globals,
            view,
            &self.terrain_samplers,
            &self.lightmap_view,
            &self.lightmap_sampler,
        );
        self.atlas_view = Some(view.clone());
        if debug_enabled("stats") {
            log::info!(target: "rustvulkan", "terrain atlas bound ({} mip levels)", levels);
        }
    }

    /// Syncs per-layer samplers with the latest published GL state. Recreates only
    /// the slots whose effective state or atlas level count changed; a changed set
    /// rebinds the terrain group without touching atlas upload or mesh data.
    fn sync_terrain_samplers(&mut self, states: [Option<crate::terrain_sampling::SamplerState>; 4]) {
        let desired: [_; 4] = std::array::from_fn(|i| {
            states[i].unwrap_or(crate::terrain_sampling::SamplerState::BASE).effective(self.force_mips, i)
        });
        // lod_bias rides in Globals, not the VkSampler: compare with it zeroed so a
        // bias-only change updates uniforms without touching samplers or the group.
        let level_changed = self.samplers_built_for != self.terrain_available_level;
        let mut changed = level_changed;
        let sampler_state = |s: crate::terrain_sampling::SamplerState| crate::terrain_sampling::SamplerState { lod_bias: 0.0, ..s };
        for ((desired, old), slot) in desired.iter().zip(self.terrain_states.iter()).zip(self.terrain_samplers.iter_mut()) {
            if level_changed || sampler_state(*desired) != sampler_state(*old) {
                *slot = self.device.create_sampler(&desired.descriptor(self.terrain_available_level));
                changed = true;
            }
        }
        self.terrain_states = desired;
        if changed {
            self.samplers_built_for = self.terrain_available_level;
            if let Some(view) = &self.atlas_view {
                self.bind_group = create_bind_group(
                    &self.device, &self.bind_layout, &self.globals, view,
                    &self.terrain_samplers, &self.lightmap_view, &self.lightmap_sampler,
                );
            }
        }
    }

    fn adapter_name(&self) -> String {
        format!("{:?} surface, {}x{}", self.config.format, self.config.width, self.config.height)
    }

    /// Reconfigure the swapchain. A stashed acquire must drop first — wgpu
    /// panics on a live `SurfaceTexture` — and its slot dies with the old
    /// swapchain anyway.
    fn configure(&mut self) {
        self.stashed = None;
        self.surface.configure(&self.device, &self.config);
    }

    fn resize(&mut self, size: PhysicalSize<u32>) {
        if size.width == 0 || size.height == 0 {
            return;
        }
        self.config.width = size.width;
        self.config.height = size.height;
        self.configure();
        self.depth = create_depth(&self.device, &self.config);
        crate::camera::set_surface_size(size.width, size.height);
    }

    fn upload(&mut self, mesh: &crate::world::Mesh, previous: Option<GpuMesh>) -> GpuMesh {
        self.visibility.invalidate();
        if !mesh.translucent.is_empty() {
            self.translucent_order.invalidate();
        }
        let (previous, previous_translucent) = previous.map(|old| {
            let opaque = match old.opaque {
                Some(OpaqueMesh::Pooled(a)) => Some(a),
                Some(OpaqueMesh::Pending(_, a, _)) => a,
                _ => None,
            };
            let translucent = old.translucent.and_then(|t| match t.storage {
                TranslucentDraw::Pooled(a) => Some(a),
                TranslucentDraw::Pending(a, _) => a,
                TranslucentDraw::Individual(..) => None,
            });
            (opaque, translucent)
        }).unwrap_or_default();
        let opaque = (!mesh.opaque.is_empty()).then(|| {
            // Batch path: stay CPU-side until the section is actually drawn —
            // never-rendered sections never consume arena space or buffers.
            if self.batching_active() {
                return OpaqueMesh::Pending(crate::world::pack_quads(&mesh.opaque), previous, 0);
            }
            self.individual_opaque(&crate::world::pack_quads(&mesh.opaque))
        });
        let translucent = (!mesh.translucent.is_empty()).then(|| {
            let quads = mesh.translucent.as_chunks::<4>().0;
            let centers: Vec<Vec3> = quads
                .iter()
                .map(|q| q.iter().map(|v| Vec3::from(v.pos)).sum::<Vec3>() / 4.0)
                .collect();
            let quads = crate::world::pack_quads(quads);
            let storage = if self.batching_active() {
                TranslucentDraw::Pending(previous_translucent, 0)
            } else {
                self.individual_translucent(&quads)
            };
            TranslucentMesh { storage, quads, centers, sorted_for: None }
        });
        let pending = matches!(opaque, Some(OpaqueMesh::Pending(..)))
            || translucent.as_ref().is_some_and(|t| matches!(t.storage, TranslucentDraw::Pending(..)));
        GpuMesh { opaque, translucent, pending: pending.then(|| self.pending_guard()) }
    }

    /// `upload` for compute-meshed sections: the quad streams are already
    /// packed `GpuVertex`es; translucent centres decode back from the packed
    /// positions (sorting only needs block precision).
    fn upload_packed(&mut self, out: crate::gpu_mesh::MeshOut, previous: Option<GpuMesh>) -> GpuMesh {
        self.visibility.invalidate();
        if !out.translucent.is_empty() {
            self.translucent_order.invalidate();
        }
        let (previous, previous_translucent) = previous.map(|old| {
            let opaque = match old.opaque {
                Some(OpaqueMesh::Pooled(a)) => Some(a),
                Some(OpaqueMesh::Pending(_, a, _)) => a,
                _ => None,
            };
            let translucent = old.translucent.and_then(|t| match t.storage {
                TranslucentDraw::Pooled(a) => Some(a),
                TranslucentDraw::Pending(a, _) => a,
                TranslucentDraw::Individual(..) => None,
            });
            (opaque, translucent)
        }).unwrap_or_default();
        let opaque = (!out.opaque.is_empty()).then(|| {
            if self.batching_active() {
                return OpaqueMesh::Pending(out.opaque, previous, 0);
            }
            self.individual_opaque(&out.opaque)
        });
        let translucent = (!out.translucent.is_empty()).then(|| {
            let decode = |v: &crate::world::GpuVertex| Vec3::new(
                f32::from(v.pos[0]) / 2048.0 - 8.0,
                f32::from(v.pos[1]) / 2048.0 - 8.0,
                f32::from(v.pos[2]) / 2048.0 - 8.0,
            );
            let centers: Vec<Vec3> = out.translucent
                .iter()
                .map(|q| q.iter().map(decode).sum::<Vec3>() / 4.0)
                .collect();
            let storage = if self.batching_active() {
                TranslucentDraw::Pending(previous_translucent, 0)
            } else {
                self.individual_translucent(&out.translucent)
            };
            TranslucentMesh { storage, quads: out.translucent, centers, sorted_for: None }
        });
        let pending = matches!(opaque, Some(OpaqueMesh::Pending(..)))
            || translucent.as_ref().is_some_and(|t| matches!(t.storage, TranslucentDraw::Pending(..)));
        GpuMesh { opaque, translucent, pending: pending.then(|| self.pending_guard()) }
    }

    /// Whether arena/indirect terrain drawing is active this frame.
    fn batching_active(&self) -> bool {
        self.terrain_batch.is_some() && self.batch_opaque && self.batched_pipeline.is_some()
    }

    fn individual_opaque(&self, vertices: &[[crate::world::GpuVertex; 4]]) -> OpaqueMesh {
        let indices = terrain_batch::quad_indices(vertices.len() as u32);
        let buffer = |label: &str, bytes: &[u8], usage: wgpu::BufferUsages| {
            self.device.create_buffer_init(&wgpu::util::BufferInitDescriptor { label: Some(label), contents: bytes, usage })
        };
        OpaqueMesh::Individual(
            buffer("section vertices", bytemuck::cast_slice(vertices), wgpu::BufferUsages::VERTEX),
            buffer("section indices", bytemuck::cast_slice(&indices), wgpu::BufferUsages::INDEX),
            indices.len() as u32,
        )
    }

    /// A guard for a `Pending` mesh layer: bumps the shared pending count and
    /// releases it whenever the mesh drops, in whichever way it dies.
    fn pending_guard(&self) -> PendingGuard {
        self.pending_meshes.fetch_add(1, Ordering::Relaxed);
        PendingGuard(self.pending_meshes.clone())
    }

    /// Per-section translucent buffers for the non-batched path. The vertex
    /// buffer is COPY_DST: resorts rewrite the quad order in place.
    fn individual_translucent(&self, quads: &[[crate::world::GpuVertex; 4]]) -> TranslucentDraw {
        let indices = terrain_batch::quad_indices(quads.len() as u32);
        let buffer = |label: &str, bytes: &[u8], usage: wgpu::BufferUsages| {
            self.device.create_buffer_init(&wgpu::util::BufferInitDescriptor { label: Some(label), contents: bytes, usage })
        };
        TranslucentDraw::Individual(
            buffer("translucent vertices", bytemuck::cast_slice(quads),
                wgpu::BufferUsages::VERTEX | wgpu::BufferUsages::COPY_DST),
            buffer("translucent indices", bytemuck::cast_slice(&indices), wgpu::BufferUsages::INDEX),
            indices.len() as u32,
        )
    }

    /// `RenderGlobal.renderBlockLayer`'s resort: once the camera has moved more than a block,
    /// re-sort the nearest (up to 15) translucent sections' quads farthest first, by squared
    /// distance from the camera to each quad's centre (`BufferBuilder.sortVertexData`).
    /// The sort rewrites vertex order, not indices: pooled sections keep using the shared
    /// canonical index buffer, so both individual and arena meshes reorder the same way.
    fn resort(&mut self, camera: &Camera, meshes: &mut FxHashMap<IVec3, GpuMesh>) {
        let stale = self.translucent_order.prepare(camera.pos,
            meshes.iter().filter_map(|(pos, m)| m.translucent.as_ref()
                .filter(|t| !matches!(t.storage, TranslucentDraw::Pending(..)))
                .map(|t| (*pos, t.sorted_for))));
        for (_, pos) in stale {
            let Some(t) = meshes.get_mut(&pos).and_then(|m| m.translucent.as_mut()) else {
                continue;
            };
            let eye = (camera.pos - pos.as_dvec3() * 16.0).as_vec3();
            let mut order: Vec<u32> = (0..t.centers.len() as u32).collect();
            order.sort_by(|&a, &b| {
                let (da, db) = (t.centers[a as usize].distance_squared(eye), t.centers[b as usize].distance_squared(eye));
                db.total_cmp(&da)
            });
            let sorted: Vec<[crate::world::GpuVertex; 4]> = order.iter().map(|&i| t.quads[i as usize]).collect();
            let wrote = match &t.storage {
                TranslucentDraw::Pooled(a) => self.terrain_batch.as_mut().is_some_and(|batch| {
                    batch.write_vertices(&self.device, &self.queue, a, &sorted)
                }),
                TranslucentDraw::Individual(vertices, ..) => {
                    self.queue.write_buffer(vertices, 0, bytemuck::cast_slice(&sorted));
                    true
                }
                TranslucentDraw::Pending(..) => false,
            };
            if wrote {
                t.sorted_for = Some(camera.pos);
            }
        }
    }

    fn acquire(&mut self) -> Result<AcquiredFrame, DrawResult> {
        let skip = |reason| Err(DrawResult { outcome: DrawOutcome::Skipped(reason), acquire: Duration::ZERO });
        if DEVICE_LOST.load(Ordering::Acquire) {
            return skip(SkipReason::Lost);
        }
        // A minimised window has no client area and nothing to present to.
        // Acquiring there fails as "outdated" every frame, and answering each
        // failure with a swapchain rebuild ran thousands of rebuilds an hour
        // until the driver gave up — so leave the surface alone until the
        // window is back, then rebuild it once.
        let size = self.window.inner_size();
        if size.width == 0 || size.height == 0 || self.window.is_minimized() == Some(true)
            || !WINDOW_SHOWN.load(Ordering::Acquire)
        {
            self.hidden = true;
            return skip(SkipReason::Occluded);
        }
        if std::mem::take(&mut self.hidden) {
            self.configure();
        }
        if self.debug_polled.elapsed() >= Duration::from_secs(1) {
            self.debug_polled = Instant::now();
            self.batch_opaque = !debug_enabled("directterrain");
            self.profile_acquire = debug_enabled("profileacquire");
            self.profile_encode = debug_enabled("profileencode");
            self.occlusion_enabled = !debug_enabled("noocclusion");
            let enabled = !debug_enabled("unsorted");
            if enabled != self.sort_opaque {
                self.sort_opaque = enabled;
                log::info!(target: "rustvulkan", "opaque front-to-back ordering: {enabled}");
            }
            let borderless = debug_enabled("borderless");
            if borderless != matches!(self.window.fullscreen(), Some(Fullscreen::Borderless(_))) {
                self.window.set_fullscreen(borderless.then(|| Fullscreen::Borderless(self.window.current_monitor())));
                log::info!(target: "rustvulkan", "borderless debug window: {borderless}");
            }
            let mode = present_mode(self.vsync, debug_enabled("mailbox"), &self.present_modes);
            let latency = requested_frame_latency(debug_enabled("latency1"), debug_enabled("latency2"), debug_enabled("latency3"));
            if mode != self.config.present_mode || latency != self.config.desired_maximum_frame_latency {
                self.config.present_mode = mode;
                self.config.desired_maximum_frame_latency = latency;
                self.configure();
                log::info!(target: "rustvulkan", "present mode {mode:?}, requested maximum frame latency {latency}");
            }
        }
        let (acquired, acquire) = self.acquire_profiler.measure(self.profile_acquire, || {
            match self.stashed.take() {
                Some(texture) => Ok(texture),
                None => performance::acquired(self.surface.get_current_texture()),
            }
        });
        let frame = match acquired {
            Ok(frame) => {
                self.acquire_timeouts = 0;
                self.rebuild_failures = 0;
                frame
            }
            Err(reason) => {
                if matches!(reason, SkipReason::Outdated | SkipReason::Lost) {
                    // One rebuild normally fixes it. When it doesn't (the
                    // surface can't present right now), retry at a doubling
                    // interval up to a second instead of every frame.
                    self.acquire_timeouts = 0;
                    let wait = Duration::from_millis(16u64 << self.rebuild_failures.min(6));
                    if self.reconfigured_at.is_none_or(|at| at.elapsed() >= wait) {
                        self.reconfigured_at = Some(Instant::now());
                        self.rebuild_failures += 1;
                        self.configure();
                    }
                } else if matches!(reason, SkipReason::Timeout) {
                    self.acquire_timeouts += 1;
                    // Acquired-but-unpresented images never re-enter the pool and
                    // the displayed one is only freed by the next present, so a
                    // starved swapchain cannot recover by itself — recreate it
                    // after a few consecutive timeouts instead of freezing.
                    if self.acquire_timeouts >= 4 {
                        self.configure();
                        self.acquire_timeouts = 0;
                    }
                } else if matches!(reason, SkipReason::Validation) {
                    // The surface lost its configuration (display sleep, a
                    // failed reconfigure while minimised): configure it again,
                    // at most once a second so a surface that can't be
                    // configured yet doesn't spin.
                    self.acquire_timeouts = 0;
                    if self.reconfigured_at.is_none_or(|at| at.elapsed() >= Duration::from_secs(1)) {
                        self.reconfigured_at = Some(Instant::now());
                        self.configure();
                    }
                } else {
                    self.acquire_timeouts = 0;
                }
                return Err(DrawResult { outcome: DrawOutcome::Skipped(reason), acquire });
            }
        };
        Ok(AcquiredFrame { texture: frame, acquire })
    }

    /// Draws one frame; returns how many section meshes survived culling.
    /// Lazily allocates (or re-allocates on a resize) the render target behind
    /// an FBO texture handle and registers its view under `external`, so draws
    /// sampling the attachment resolve the target like any uploaded texture.
    fn ensure_fbo_target(&mut self, handle: u32, dims: (u32, u32)) {
        if self.fbo_targets.get(&handle).is_some_and(|t| t.dims == dims) {
            return;
        }
        let size = wgpu::Extent3d { width: dims.0, height: dims.1, depth_or_array_layers: 1 };
        let texture = self.device.create_texture(&wgpu::TextureDescriptor {
            label: Some("fbo"),
            size,
            mip_level_count: 1,
            sample_count: 1,
            dimension: wgpu::TextureDimension::D2,
            format: FBO_FORMAT,
            usage: wgpu::TextureUsages::RENDER_ATTACHMENT | wgpu::TextureUsages::TEXTURE_BINDING,
            view_formats: &[],
        });
        let view = texture.create_view(&Default::default());
        let depth = self.device.create_texture(&wgpu::TextureDescriptor {
            label: Some("fbo-depth"),
            size,
            mip_level_count: 1,
            sample_count: 1,
            dimension: wgpu::TextureDimension::D2,
            format: DEPTH_FORMAT,
            usage: wgpu::TextureUsages::RENDER_ATTACHMENT,
            view_formats: &[],
        });
        let depth_view = depth.create_view(&Default::default());
        self.entities.set_external_texture(handle, &texture);
        self.fbo_targets.insert(handle, FboTarget { _texture: texture, view, _depth: depth, depth_view, dims });
        log::info!(target: "rustvulkan", "fbo target {}: {}x{} render target allocated", handle, dims.0, dims.1);
    }

    fn draw(&mut self, camera: &Camera, meshes: &mut FxHashMap<IVec3, GpuMesh>, captured: &Entities, acquired: AcquiredFrame, profile: &mut performance::Window, occlusion: OcclusionInput) -> DrawResult {
        let AcquiredFrame { texture: frame, acquire } = acquired;
        let preparation_started = Instant::now();
        let aspect = self.config.width as f32 / self.config.height as f32;
        let view_proj = view_projection(camera, aspect);
        let terrain_view = TerrainView {
            eye: camera.pos, projection: view_proj, distance: camera.view_distance, sorted: self.sort_opaque,
        };
        if self.occlusion.prepare(occlusion.eye, camera.view_distance, self.occlusion_enabled, occlusion.settled) {
            self.visibility.invalidate();
        }
        let cull_started = Instant::now();
        self.batch_dirty |= self.visibility.prepare_culled(terrain_view,
            meshes.iter().map(|(pos, mesh)| (*pos, mesh.opaque.is_some(), mesh.translucent.is_some())),
            self.batch_opaque && self.batched_pipeline.is_some(), |pos| self.occlusion.visible(pos));
        let culled = cull_started.elapsed();
        let view = frame.texture.create_view(&Default::default());
        let [fr, fg, fb] = camera.fog;
        let lightmap = crate::lightmap::colors(&camera.lightmap_params);
        if self.uploaded_lightmap.as_ref() != Some(&lightmap) {
            self.queue.write_texture(
                self.lightmap.as_image_copy(),
                bytemuck::cast_slice(&lightmap),
                wgpu::TexelCopyBufferLayout { offset: 0, bytes_per_row: Some(64), rows_per_image: Some(16) },
                wgpu::Extent3d { width: 16, height: 16, depth_or_array_layers: 1 },
            );
            self.uploaded_lightmap = Some(lightmap);
        }
        let origin = batch_origin(camera.pos);
        let local_eye = if self.batch_opaque && self.batched_pipeline.is_some() { (camera.pos - origin).as_vec3() } else { Vec3::ZERO };
        let globals = Globals {
            view_proj: view_proj.to_cols_array_2d(), view: camera.view.to_cols_array_2d(),
            fog: camera.terrain_fog(), batch_camera: [local_eye.x, local_eye.y, local_eye.z, 0.0],
            lod_bias: self.terrain_states.map(|s| s.lod_bias),
        };
        if self.uploaded_globals != Some(globals) {
            self.queue.write_buffer(&self.globals, 0, bytemuck::bytes_of(&globals));
            self.uploaded_globals = Some(globals);
        }
        self.sky.prepare(&self.queue, camera, view_proj);
        let projection = projection_matrix(camera, aspect);
        // Re-base the captured modelviews (relative to the camera at capture) onto this frame's camera.
        let rebase = camera_rebase(camera, &captured.camera);
        // Entities fog in this frame's projection, independent of pose re-basing.
        self.entities.set_fog(&self.queue, projection, camera.terrain_fog());
        self.entities.set_lighting_view(captured.camera.view);
        let entity_started = Instant::now();
        // Entities (and shadow/leash/nameplate calls, all world-anchored)
        // rooted in unreachable sections skip preparing and drawing. cam2world
        // recovers each call's model-origin section: the modelview lands in the
        // captured eye frame, rebase carries it into this camera, and the view
        // inverse takes it back to world space.
        let occlude = self.occlusion_enabled
            .then(|| (camera.view.inverse() * rebase, &self.occlusion));
        self.entities.prepare_frame(&self.device, &self.queue, &captured.lists, &captured.frame, &captured.frame_outline,
            crate::entities::FrameKey {
                snapshot: captured.published.map(|snapshot| snapshot.sequence), projection, rebase,
                viewport: [self.config.width, self.config.height],
            }, &captured.textures, occlude);
        let entity_prepared = entity_started.elapsed();
        if captured.hand_fov > 0.0 {
            self.entities.set_hand_projection(&self.queue,
                rh::proj::directx::perspective_infinite_reverse(captured.hand_fov.to_radians(), aspect, 0.05));
        }
        // The blocks atlas is an entity texture now (layout-stitched or
        // readback): bind its view for terrain once `prepare` has uploaded it;
        // `upload_version` catches re-uploads (F3+T) under the same handle.
        if let Some(id) = captured.atlas_handle {
            let key = (id, self.entities.upload_version());
            if self.atlas_bound != Some(key)
                && let Some(view) = self.entities.gpu_texture_view(id).cloned()
            {
                let levels = captured.textures.ready.get(&id)
                    .map(|t| crate::entity_textures::levels(t.flags))
                    .unwrap_or(1);
                self.bind_terrain_atlas(&view, levels, &captured.atlas_rects);
                self.atlas_bound = Some(key);
            }
        }
        // Declare every FBO target before any lane validates texture bindings:
        // draws sampling an FBO's colour attachment resolve it through the
        // external registration `ensure_fbo_target` installs, and the lane loop
        // below allocates too late for first-frame samplers (missing texture).
        for (&handle, &dims) in &captured.fbo_dims {
            self.ensure_fbo_target(handle, dims);
        }
        let gui_started = Instant::now();
        self.gui.prepare(&self.device, &self.queue, &mut self.entities, &captured.lists, &captured.gui,
            captured.font_metrics.as_ref(),
            captured.published.map(|snapshot| snapshot.sequence), [self.config.width, self.config.height]);
        let gui_prepared = gui_started.elapsed();
        // Mirror the game's framebuffer size once per change; user resizes after
        // that are respected until the game size changes again.
        if let Some(fb) = captured.gui.iter().rev().find_map(|command| match command {
            crate::gui::Command::Draw(draw) => Some(draw.framebuffer),
            crate::gui::Command::Text(draw, _) => Some(draw.framebuffer),
            crate::gui::Command::Clear(clear) => Some(clear.framebuffer),
        }) {
            if fb != self.game_framebuffer && (320..=16384).contains(&fb[0]) && (240..=16384).contains(&fb[1]) {
                // Probe: a stray FBO-dims record flipping this mid-play would
                // visibly jump the window — log every change while hunting it.
                log::info!(target: "rustvulkan", "game framebuffer {}x{} -> {}x{}", self.game_framebuffer[0], self.game_framebuffer[1], fb[0], fb[1]);
                self.game_framebuffer = fb;
                if fb != [self.config.width, self.config.height] {
                    let _ = self.window.request_inner_size(PhysicalSize::new(fb[0], fb[1]));
                }
            }
        }
        let batching = self.batching_active();
        if self.was_batching && !batching {
            // Batched drawing was switched off at runtime: pending sections
            // would never promote, so convert them to individual buffers now.
            for mesh in meshes.values_mut() {
                if let Some(OpaqueMesh::Pending(vertices, ..)) = mesh.opaque.take() {
                    mesh.opaque = Some(self.individual_opaque(&vertices));
                }
                if let Some(t) = mesh.translucent.as_mut()
                    && let TranslucentDraw::Pending(..) = t.storage
                {
                    t.storage = self.individual_translucent(&t.quads);
                }
                mesh.pending = None;
            }
            self.batch_ready = false;
            self.translucent_batch_ready = false;
        }
        self.was_batching = batching;
        if batching {
            // Promote newly-visible pending sections into the arena before the
            // draw list is built; arena-full failures degrade to per-section
            // buffers exactly like the upload-time path. Runs every frame: a
            // section entering the view must promote even when the batch draw
            // list itself is not dirty.
            let mut promoted = false;
            // Sweep only while pending sections exist — the guard count covers
            // non-visible ones too, so a section becoming visible later still
            // promotes instead of drawing a hole.
            if self.pending_meshes.load(Ordering::Relaxed) != 0 {
            // Promotions are arena uploads: bound their bytes like the remesh
            // budget. The visibility lists are nearest-first, so an exhausted
            // budget defers the farthest pending sections — they stay Pending
            // (not a staging fault, so no retry counting) and promote next
            // frame instead of landing a burst of staging writes in one frame.
            let mut budget = crate::terrain_upload::MeshBudget::default();
            let opaque_vis = std::mem::take(&mut self.visibility.opaque);
            for &(_, pos, _) in &opaque_vis {
                let Some(mesh) = meshes.get_mut(&pos) else { continue };
                let Some(OpaqueMesh::Pending(pending, ..)) = &mesh.opaque else {
                    continue;
                };
                let bytes = (pending.len() as u64 * 4) * (size_of::<Vertex>() as u64 + 6);
                if !budget.admit(bytes) {
                    break;
                }
                let Some(OpaqueMesh::Pending(vertices, previous, retries)) = mesh.opaque.take() else {
                    continue;
                };
                mesh.opaque = Some(match self.terrain_batch.as_mut() {
                    // Staging is momentarily busy: stay pending and retry next
                    // frame — but bound the hole: after PENDING_FRAMES of this
                    // section being visible-but-unpromoted, dedicate buffers.
                    Some(batch) if !batch.staging_failed() && !batch.can_upload(vertices.len(), previous.as_ref()) => {
                        if retries >= PENDING_FRAMES { self.individual_opaque(&vertices) } else { OpaqueMesh::Pending(vertices, previous, retries + 1) }
                    }
                    Some(batch) => match batch.upload(&self.device, &self.queue, &vertices, previous) {
                        Some(allocation) => {
                            promoted = true;
                            OpaqueMesh::Pooled(allocation)
                        }
                        None => self.individual_opaque(&vertices),
                    },
                    None => self.individual_opaque(&vertices),
                });
                if !has_pending(mesh) {
                    mesh.pending = None;
                }
            }
            self.visibility.opaque = opaque_vis;
            let translucent_vis = std::mem::take(&mut self.visibility.translucent);
            for &(_, pos, _) in &translucent_vis {
                let Some(m) = meshes.get_mut(&pos) else { continue };
                let Some(t) = m.translucent.as_mut() else { continue };
                if !matches!(t.storage, TranslucentDraw::Pending(..)) {
                    continue;
                }
                let bytes = (t.quads.len() as u64 * 4) * (size_of::<Vertex>() as u64 + 6);
                if !budget.admit(bytes) {
                    break;
                }
                let TranslucentDraw::Pending(previous, retries) = std::mem::replace(&mut t.storage, TranslucentDraw::Pending(None, 0)) else {
                    continue;
                };
                t.storage = match self.terrain_batch.as_mut() {
                    Some(batch) if !batch.staging_failed() && !batch.can_upload(t.quads.len(), previous.as_ref()) => {
                        if retries >= PENDING_FRAMES { self.individual_translucent(&t.quads) } else { TranslucentDraw::Pending(previous, retries + 1) }
                    }
                    Some(batch) => match batch.upload(&self.device, &self.queue, &t.quads, previous) {
                        Some(allocation) => TranslucentDraw::Pooled(allocation),
                        None => self.individual_translucent(&t.quads),
                    },
                    None => self.individual_translucent(&t.quads),
                };
                if !has_pending(m) {
                    m.pending = None;
                }
            }
            self.visibility.translucent = translucent_vis;
            }
            self.batch_dirty |= promoted;
            if self.batch_dirty {
                self.batch_ready = self.terrain_batch.as_mut().is_some_and(|batch| {
                batch.prepare(&self.device, &self.queue, self.visibility.opaque.iter().map(|(_, pos, _)| {
                    let offset = (pos.as_dvec3() * 16.0 - origin).as_vec3();
                    (meshes[pos].opaque.as_ref().and_then(OpaqueMesh::allocation), [offset.x, offset.y, offset.z, 0.0])
                }))
            });
                self.batch_dirty = false;
            }
            // The translucent command list follows the frame's farthest-first
            // section order, so it rebuilds every frame rather than on dirty.
            self.translucent_batch_ready = self.terrain_batch.as_mut().is_some_and(|batch| {
                batch.prepare_translucent(&self.device, &self.queue, self.visibility.translucent.iter().map(|(_, pos, _)| {
                    let offset = (pos.as_dvec3() * 16.0 - origin).as_vec3();
                    (meshes[pos].translucent.as_ref().and_then(TranslucentMesh::allocation), [offset.x, offset.y, offset.z, 0.0])
                }))
            });
        }
        let batch_ready = batching && self.batch_ready;
        let translucent_ready = batching && self.translucent_batch_ready && self.batched_translucent.is_some();
        self.opaque_calls = 0;
        self.opaque_sections = self.visibility.opaque.len();
        self.translucent_sections = self.visibility.translucent.len();
        let drawn = self.opaque_sections;
        let encoding_started = Instant::now();
        profile.draw_phases[0].record(encoding_started.duration_since(preparation_started));
        profile.draw_phases[4].record(culled);
        profile.draw_phases[5].record(entity_prepared);
        profile.draw_phases[6].record(gui_prepared);
        let mut encoder = self.device.create_command_encoder(&Default::default());
        let timing_slot = self.timing.as_mut().and_then(|timing| timing.begin());
        if let Some(slot) = timing_slot {
            self.timing.as_ref().unwrap().start_encoder(&mut encoder, slot);
        }
        // The panorama's offscreen passes must land before the GUI quad samples them.
        if let Some(params) = captured.panorama {
            self.panorama.render(&self.queue, &mut encoder, params);
        }
        // FBO lanes replay before any surface pass: draws sampling the colour
        // attachment resolve its render-target view through `external`. Load
        // ops persist content across frames like the GL attachment does — the
        // lane's own `Command::Clear` records do the clearing.
        for (handle, commands) in &captured.fbo_gui {
            let Some(&dims) = captured.fbo_dims.get(handle) else { continue };
            self.ensure_fbo_target(*handle, dims);
            let renderer = self.fbo_renderers.entry(*handle).or_insert_with(|| {
                let mut r = crate::gui_renderer::GuiRenderer::new(&self.device,
                    self.entities.texture_layout(), FBO_FORMAT, DEPTH_FORMAT);
                // The attachment samples like a GL FBO texture: bottom-left
                // origin, so the lane stores flipped content (see `fbo`).
                r.set_fbo_target();
                r
            });
            renderer.prepare(&self.device, &self.queue, &mut self.entities, &captured.lists,
                commands, captured.font_metrics.as_ref(),
                captured.published.map(|snapshot| snapshot.sequence), [dims.0, dims.1]);
            let target = self.fbo_targets.get(handle).unwrap();
            let mut pass = encoder.begin_render_pass(&wgpu::RenderPassDescriptor {
                label: Some("fbo"),
                color_attachments: &[Some(wgpu::RenderPassColorAttachment {
                    view: &target.view,
                    depth_slice: None,
                    resolve_target: None,
                    ops: wgpu::Operations { load: wgpu::LoadOp::Load, store: wgpu::StoreOp::Store },
                })],
                depth_stencil_attachment: Some(wgpu::RenderPassDepthStencilAttachment {
                    view: &target.depth_view,
                    stencil_ops: Some(wgpu::Operations { load: wgpu::LoadOp::Load, store: wgpu::StoreOp::Store }),
                    depth_ops: Some(wgpu::Operations { load: wgpu::LoadOp::Load, store: wgpu::StoreOp::Store }),
                }),
                ..Default::default()
            });
            renderer.draw(&mut pass, &self.entities);
        }
        // Handles whose FBO declaration went away (texture deleted) retire with it.
        self.fbo_targets.retain(|handle, _| {
            let keep = captured.fbo_dims.contains_key(handle);
            if !keep {
                self.entities.remove_external_texture(*handle);
            }
            keep
        });
        self.fbo_renderers.retain(|handle, _| captured.fbo_dims.contains_key(handle));
        // A nonzero post effect or a glowing-entity outline redirects the scene
        // into the post texture so the composite can apply it afterwards.
        let has_outline = !captured.frame_outline.is_empty();
        let redirect = captured.post_effect != 0 || has_outline;
        let target = if redirect {
            self.post.scene_view(&self.device, self.config.width, self.config.height)
        } else {
            &view
        };
        let mut seg = EncodeClock::new(self.profile_encode);
        {
            let mut pass = encoder.begin_render_pass(&wgpu::RenderPassDescriptor {
                label: Some("terrain"),
                timestamp_writes: timing_slot.map(|slot| self.timing.as_ref().unwrap().writes(slot)),
                color_attachments: &[Some(wgpu::RenderPassColorAttachment {
                    view: target,
                    depth_slice: None,
                    resolve_target: None,
                    ops: wgpu::Operations {
                        load: wgpu::LoadOp::Clear(wgpu::Color {
                            r: f64::from(fr),
                            g: f64::from(fg),
                            b: f64::from(fb),
                            a: 1.0,
                        }),
                        store: wgpu::StoreOp::Store,
                    },
                })],
                depth_stencil_attachment: Some(wgpu::RenderPassDepthStencilAttachment {
                    view: &self.depth,
                    stencil_ops: Some(wgpu::Operations {
                        load: wgpu::LoadOp::Clear(0), store: wgpu::StoreOp::Store,
                    }),
                    depth_ops: Some(wgpu::Operations {
                        load: wgpu::LoadOp::Clear(0.0),
                        store: wgpu::StoreOp::Discard,
                    }),
                }),
                ..Default::default()
            });
            // renderWorldPass order: sky, terrain, then clouds (below y 128; above, after the
            // translucent pass, which doesn't exist yet).
            self.sky.draw_sky(&mut pass);
            seg.mark(0, profile);
            pass.set_pipeline(&self.pipeline);
            pass.set_bind_group(0, &self.bind_group, &[]);
            let mut i = 0;
            let mut using_batch = false;
            let mut arena_bound = false;
            while i < self.visibility.opaque.len() {
                if batch_ready && let Some(end) = self.terrain_batch.as_ref().unwrap().pooled_end(i) {
                    if !using_batch {
                        pass.set_pipeline(self.batched_pipeline.as_ref().unwrap());
                        using_batch = true;
                    }
                    self.terrain_batch.as_ref().unwrap().draw(&mut pass, i as u32..end as u32);
                    i = end;
                    arena_bound = true;
                } else {
                    let (_, pos, _) = &self.visibility.opaque[i];
                    let mesh = meshes[pos].opaque.as_ref().unwrap();
                    if using_batch {
                        pass.set_pipeline(&self.pipeline);
                        using_batch = false;
                    }
                    // The culled list stores secOrigin minus the cull-time
                    // eye — up to a block stale inside the deadband — while
                    // view_proj tracks the live camera. Recompute the offset
                    // against this present's eye so terrain can't trail it.
                    let offset = (pos.as_dvec3() * 16.0 - camera.pos).as_vec3();
                    pass.set_immediates(0, bytemuck::bytes_of(&[offset.x, offset.y, offset.z, 0.0f32]));
                    mesh.draw(&mut pass, self.terrain_batch.as_ref(), &mut arena_bound);
                    i += 1;
                }
                self.opaque_calls += 1;
            }
            seg.mark(1, profile);
            // Entities (captured display lists) after the opaque terrain, like renderEntities.
            self.entities.draw(&mut pass);
            seg.mark(2, profile);
            // drawSelectionBox runs between renderEntities and the translucent layer.
            if let Some(selection) = captured.selection {
                self.selection.draw(&mut pass, &self.queue, selection, captured.camera,
                    projection * rebase, [self.config.width, self.config.height]);
            }
            // renderRainSnow runs in the same depth-masked window, after the box.
            if let Some(weather) = &captured.weather {
                self.weather.draw(&mut pass, &self.queue, weather, &captured.camera,
                    projection * rebase, camera.terrain_fog());
            }
            // renderWorldPass: clouds before the translucent layer below y 128, after it above.
            let above_clouds = camera.pos.y >= 128.0;
            if !above_clouds {
                self.sky.draw_clouds(&mut pass);
            }
            seg.mark(3, profile);
            // Translucent sections farthest first, each with its quads sorted back to front.
            // Pooled runs go out as one indirect call; the command order is the draw order.
            pass.set_pipeline(&self.translucent);
            pass.set_bind_group(0, &self.bind_group, &[]);
            let mut i = 0;
            let mut using_batch = false;
            let mut arena_bound = false;
            self.translucent_calls = 0;
            while i < self.visibility.translucent.len() {
                if translucent_ready && let Some(end) = self.terrain_batch.as_ref().unwrap().pooled_end_translucent(i) {
                    if !using_batch {
                        pass.set_pipeline(self.batched_translucent.as_ref().unwrap());
                        using_batch = true;
                    }
                    self.terrain_batch.as_ref().unwrap().draw_translucent(&mut pass, i as u32..end as u32);
                    i = end;
                    arena_bound = true;
                } else {
                    let (_, pos, _) = &self.visibility.translucent[i];
                    let t = meshes[pos].translucent.as_ref().unwrap();
                    if using_batch {
                        pass.set_pipeline(&self.translucent);
                        using_batch = false;
                    }
                    let offset = (pos.as_dvec3() * 16.0 - camera.pos).as_vec3();
                    pass.set_immediates(0, bytemuck::bytes_of(&[offset.x, offset.y, offset.z, 0.0f32]));
                    t.draw(&mut pass, self.terrain_batch.as_ref(), &mut arena_bound);
                    i += 1;
                }
                self.translucent_calls += 1;
            }
            if above_clouds {
                self.sky.draw_clouds(&mut pass);
            }
            seg.mark(4, profile);
            // renderHand: after the whole world, before the overlay GUI.
            self.entities.draw_hand(&mut pass);
            self.gui.draw(&mut pass, &self.entities);
            seg.mark(5, profile);
        }
        if has_outline {
            // Glowing-entity silhouettes into the mask: flat team colour on
            // black, depth-tested among themselves like the vanilla outline fb.
            let mask = self.post.mask_view();
            let mut mask_pass = encoder.begin_render_pass(&wgpu::RenderPassDescriptor {
                label: Some("outline mask"),
                color_attachments: &[Some(wgpu::RenderPassColorAttachment {
                    view: mask,
                    resolve_target: None,
                    depth_slice: None,
                    ops: wgpu::Operations {
                        load: wgpu::LoadOp::Clear(wgpu::Color::BLACK),
                        store: wgpu::StoreOp::Store,
                    },
                })],
                depth_stencil_attachment: Some(wgpu::RenderPassDepthStencilAttachment {
                    view: &self.depth,
                    depth_ops: Some(wgpu::Operations {
                        load: wgpu::LoadOp::Clear(0.0),
                        store: wgpu::StoreOp::Discard,
                    }),
                    stencil_ops: None,
                }),
                ..Default::default()
            });
            self.entities.draw_outline(&mut mask_pass);
        }
        if redirect {
            self.post.draw(&self.queue, &mut encoder, &view,
                captured.post_effect, has_outline);
        }
        let timing_tail = timing_slot.and_then(|slot| {
            self.timing.as_ref().unwrap().resolve(&self.device, &mut encoder, slot)
        });
        let shot = if self.frame_copy {
            crate::screenshot::encode(&self.device, &mut encoder, &frame.texture)
        } else {
            None
        };
        let commands = encoder.finish();
        seg.mark(6, profile);
        let submit_started = Instant::now();
        profile.draw_phases[1].record(submit_started - encoding_started);
        let uploads = self.terrain_batch.as_mut().and_then(TerrainBatch::finish_uploads);
        self.queue.submit(uploads.into_iter().chain([commands]).chain(timing_tail));
        profile.draw_phases[2].record(submit_started.elapsed());
        if let Some(slot) = timing_slot {
            self.timing.as_ref().unwrap().map(slot);
        }
        if let Some(shot) = shot {
            crate::screenshot::finish(&self.device, shot, self.config.format);
        }
        let present_started = Instant::now();
        self.window.pre_present_notify();
        self.queue.present(frame);
        profile.draw_phases[3].record(present_started.elapsed());
        DrawResult { outcome: DrawOutcome::Presented { drawn }, acquire }
    }
}

/// Opt-in per-section encode timer (`profileencode` debug token): each mark
/// records the CPU time since the previous mark into one `encode_parts` slot.
struct EncodeClock {
    on: bool,
    last: Instant,
}

impl EncodeClock {
    fn new(on: bool) -> Self {
        Self { on, last: Instant::now() }
    }

    fn mark(&mut self, part: usize, profile: &mut performance::Window) {
        if self.on {
            profile.encode_parts[part].record(self.last.elapsed());
            self.last = Instant::now();
        }
    }
}

fn create_atlas_texture(device: &wgpu::Device, queue: &wgpu::Queue, size: u32, levels: &[Vec<u8>]) -> (wgpu::Texture, wgpu::TextureView) {
    let extent = wgpu::Extent3d { width: size, height: size, depth_or_array_layers: 1 };
    let levels = &levels[..levels.len().min(size.ilog2() as usize + 1)];
    let texture = device.create_texture(&wgpu::TextureDescriptor {
        label: Some("atlas"),
        size: extent,
        mip_level_count: levels.len() as u32,
        sample_count: 1,
        dimension: wgpu::TextureDimension::D2,
        format: wgpu::TextureFormat::Rgba8Unorm,
        usage: wgpu::TextureUsages::TEXTURE_BINDING | wgpu::TextureUsages::COPY_DST,
        view_formats: &[],
    });
    for (level, rgba) in levels.iter().enumerate() {
        let s = size >> level;
        queue.write_texture(
            wgpu::TexelCopyTextureInfo { texture: &texture, mip_level: level as u32, origin: wgpu::Origin3d::ZERO, aspect: wgpu::TextureAspect::All },
            rgba,
            wgpu::TexelCopyBufferLayout { offset: 0, bytes_per_row: Some(4 * s), rows_per_image: Some(s) },
            wgpu::Extent3d { width: s, height: s, depth_or_array_layers: 1 },
        );
    }
    let view = texture.create_view(&Default::default());
    (texture, view)
}

/// Terrain shader bindings: 0 globals, 1 atlas, 2/5/6/7 per-layer samplers
/// (solid/cutout-mipped/cutout/translucent), 3 lightmap, 4 lightmap sampler.
pub(crate) fn terrain_bind_layout(device: &wgpu::Device) -> wgpu::BindGroupLayout {
    device.create_bind_group_layout(&wgpu::BindGroupLayoutDescriptor {
        label: Some("terrain"),
        entries: &[
            wgpu::BindGroupLayoutEntry {
                binding: 0,
                visibility: wgpu::ShaderStages::VERTEX_FRAGMENT,
                ty: wgpu::BindingType::Buffer {
                    ty: wgpu::BufferBindingType::Uniform,
                    has_dynamic_offset: false,
                    min_binding_size: None,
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
            wgpu::BindGroupLayoutEntry {
                binding: 3,
                visibility: wgpu::ShaderStages::FRAGMENT,
                ty: wgpu::BindingType::Texture {
                    sample_type: wgpu::TextureSampleType::Float { filterable: true },
                    view_dimension: wgpu::TextureViewDimension::D2,
                    multisampled: false,
                },
                count: None,
            },
            wgpu::BindGroupLayoutEntry {
                binding: 4,
                visibility: wgpu::ShaderStages::FRAGMENT,
                ty: wgpu::BindingType::Sampler(wgpu::SamplerBindingType::Filtering),
                count: None,
            },
            wgpu::BindGroupLayoutEntry {
                binding: 5,
                visibility: wgpu::ShaderStages::FRAGMENT,
                ty: wgpu::BindingType::Sampler(wgpu::SamplerBindingType::Filtering),
                count: None,
            },
            wgpu::BindGroupLayoutEntry {
                binding: 6,
                visibility: wgpu::ShaderStages::FRAGMENT,
                ty: wgpu::BindingType::Sampler(wgpu::SamplerBindingType::Filtering),
                count: None,
            },
            wgpu::BindGroupLayoutEntry {
                binding: 7,
                visibility: wgpu::ShaderStages::FRAGMENT,
                ty: wgpu::BindingType::Sampler(wgpu::SamplerBindingType::Filtering),
                count: None,
            },
        ],
    })
}

pub(crate) fn create_bind_group(
    device: &wgpu::Device,
    layout: &wgpu::BindGroupLayout,
    globals: &wgpu::Buffer,
    atlas: &wgpu::TextureView,
    samplers: &[wgpu::Sampler; 4],
    lightmap: &wgpu::TextureView,
    lightmap_sampler: &wgpu::Sampler,
) -> wgpu::BindGroup {
    device.create_bind_group(&wgpu::BindGroupDescriptor {
        label: Some("terrain"),
        layout,
        entries: &[
            wgpu::BindGroupEntry { binding: 0, resource: globals.as_entire_binding() },
            wgpu::BindGroupEntry { binding: 1, resource: wgpu::BindingResource::TextureView(atlas) },
            wgpu::BindGroupEntry { binding: 2, resource: wgpu::BindingResource::Sampler(&samplers[0]) },
            wgpu::BindGroupEntry { binding: 3, resource: wgpu::BindingResource::TextureView(lightmap) },
            wgpu::BindGroupEntry { binding: 4, resource: wgpu::BindingResource::Sampler(lightmap_sampler) },
            wgpu::BindGroupEntry { binding: 5, resource: wgpu::BindingResource::Sampler(&samplers[1]) },
            wgpu::BindGroupEntry { binding: 6, resource: wgpu::BindingResource::Sampler(&samplers[2]) },
            wgpu::BindGroupEntry { binding: 7, resource: wgpu::BindingResource::Sampler(&samplers[3]) },
        ],
    })
}

/// Debug switches: words in `RUSTVULKAN_DEBUG` or in `rustvulkan-debug.txt` in the game directory.
fn debug_flag(name: &str) -> bool {
    let on = debug_enabled(name);
    if on {
        log::info!(target: "rustvulkan", "debug flag {name} enabled");
    }
    on
}

fn present_mode(vsync: bool, mailbox: bool, supported: &[wgpu::PresentMode]) -> wgpu::PresentMode {
    if vsync {
        // AutoVsync resolves to FIFO_RELAXED when the adapter offers it, and
        // relaxed presents a late frame mid-scanout — visible as a tear under
        // fast camera motion. Vanilla's VSync is strict FIFO: late frames
        // queue instead of tearing.
        if supported.contains(&wgpu::PresentMode::Fifo) {
            wgpu::PresentMode::Fifo
        } else {
            wgpu::PresentMode::AutoVsync
        }
    } else if mailbox && supported.contains(&wgpu::PresentMode::Mailbox) {
        wgpu::PresentMode::Mailbox
    } else {
        wgpu::PresentMode::AutoNoVsync
    }
}

fn requested_frame_latency(low: bool, normal: bool, high: bool) -> u32 {
    if low { 1 } else if normal { 2 } else if high { 3 } else { 1 }
}

pub(crate) fn debug_enabled(name: &str) -> bool {
    std::env::var("RUSTVULKAN_DEBUG").unwrap_or_default().split_whitespace()
        .chain(std::fs::read_to_string("rustvulkan-debug.txt").unwrap_or_default().split_whitespace())
        .any(|flag| flag == name)
}

/// `acquire_profile::Profiler` is a unit struct without the `acquire-profile` feature;
/// `default()` there is a clippy `default_constructed_unit_structs` violation.
fn acquire_profiler() -> crate::acquire_profile::Profiler {
    #[cfg(feature = "acquire-profile")]
    {
        crate::acquire_profile::Profiler::default()
    }
    #[cfg(not(feature = "acquire-profile"))]
    {
        crate::acquire_profile::Profiler
    }
}

fn create_depth(device: &wgpu::Device, config: &wgpu::SurfaceConfiguration) -> wgpu::TextureView {
    device
        .create_texture(&wgpu::TextureDescriptor {
            label: Some("depth"),
            size: wgpu::Extent3d {
                width: config.width,
                height: config.height,
                depth_or_array_layers: 1,
            },
            mip_level_count: 1,
            sample_count: 1,
            dimension: wgpu::TextureDimension::D2,
            format: DEPTH_FORMAT,
            usage: wgpu::TextureUsages::RENDER_ATTACHMENT,
            view_formats: &[],
        })
        .create_view(&Default::default())
}

/// Minecraft camera → camera-relative view-projection (the eye sits at the origin).
/// Projection alone (eye space is GL's: camera at the origin, -Z forward, y up).
fn projection_matrix(camera: &Camera, aspect: f32) -> Mat4 {
    // wgpu clip space follows the DirectX convention (y up, depth 0..1), not raw Vulkan's.
    rh::proj::directx::perspective_infinite_reverse(camera.fov.to_radians(), aspect, 0.05)
}

fn view_projection(camera: &Camera, aspect: f32) -> Mat4 {
    projection_matrix(camera, aspect) * camera.view
}

fn camera_rebase(camera: &Camera, captured: &crate::FrameCamera) -> Mat4 {
    camera.view * Mat4::from_translation((captured.eye - camera.pos).as_vec3()) * captured.view.inverse()
}

/// Minecraft yaw/pitch (degrees) → unit look direction. Yaw 0 faces +Z, 90 faces -X;
/// positive pitch looks down.
#[cfg(test)]
fn forward(yaw: f32, pitch: f32) -> Vec3 {
    let (yaw, pitch) = (yaw.to_radians(), pitch.to_radians());
    Vec3::new(-yaw.sin() * pitch.cos(), -pitch.sin(), yaw.cos() * pitch.cos())
}

/// Left, right, bottom, top planes (the infinite reverse-Z projection has no useful far plane).
fn frustum_planes(m: &Mat4) -> [Vec4; 4] {
    let (r0, r1, r3) = (m.row(0), m.row(1), m.row(3));
    [r3 + r0, r3 - r0, r3 + r1, r3 - r1].map(|p| p / p.truncate().length())
}

fn sphere_visible(planes: &[Vec4; 4], center: Vec3) -> bool {
    planes.iter().all(|p| p.truncate().dot(center) + p.w >= -SECTION_RADIUS)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn pacing_redraws_on_new_data_or_first_frame_or_uncapped() {
        let mut pace = Pace::default();
        assert!(pace.should_redraw(false), "the first frame always draws");
        pace.presented = true;
        assert!(!pace.should_redraw(false), "no new data holds the last image");
        assert!(pace.should_redraw(true), "new Java data draws");
        pace.uncapped = true;
        assert!(pace.should_redraw(false), "uncapped free-runs");
    }

    /// One v2 feed record: `u32 tag, u32 len, u8 payload[len]`.
    fn framed(tag: u32, payload: &[u8]) -> Vec<u8> {
        let mut v = Vec::with_capacity(8 + payload.len());
        v.extend(tag.to_le_bytes());
        v.extend((payload.len() as u32).to_le_bytes());
        v.extend(payload);
        v
    }

    /// Same, from u32 words (most payload fields here are words).
    fn framed_words(tag: u32, words: &[u32]) -> Vec<u8> {
        framed(tag, &words.iter().flat_map(|w| w.to_le_bytes()).collect::<Vec<u8>>())
    }

    #[test]
    fn modelview_only_calls_replay_the_last_full_call_and_become_it() {
        let mut entities = Entities::default();
        let mut moved = [0.0f32; 16];
        moved[0] = 1.0;
        moved[5] = 1.0;
        moved[10] = 1.0;
        moved[15] = 1.0;
        moved[12] = 3.0;
        entities.apply(Update::FrameBegin(crate::FrameCamera::default()));
        entities.apply(Update::ListCall(crate::ListCall { list: 5, texture: 9, ..Default::default() }));
        entities.apply(Update::ListCallModelview(5, moved));
        entities.apply(Update::ListCallSame(5));
        entities.apply(Update::ListCallModelview(6, moved)); // no full call yet: dropped
        // Another entity sharing list 5 keeps its own last call.
        entities.apply(Update::CallOwner(7));
        entities.apply(Update::ListCall(crate::ListCall { list: 5, texture: 11, ..Default::default() }));
        entities.apply(Update::CallOwner(0));
        entities.apply(Update::ListCallSame(5));
        entities.apply(Update::FrameEnd);
        let calls: Vec<_> = entities.frame.iter().map(|call| (call.list, call.texture, call.modelview[12])).collect();
        // The MV record keeps everything else; SAME then repeats the moved call.
        assert_eq!(calls, [(5, 9, 0.0), (5, 9, 3.0), (5, 9, 3.0), (5, 11, 0.0), (5, 9, 3.0)]);
        entities.apply(Update::CallOwner(u32::MAX));
        assert!(entities.pending_call_same.is_empty(), "a cache reset drops every replay base");
    }

    #[test]
    fn generated_meshes_keep_their_handle_while_unchanged() {
        let mut entities = Entities::default();
        let frame = |entities: &mut Entities, x: f32| -> u32 {
            entities.apply(Update::FrameBegin(crate::FrameCamera::default()));
            let draw = crate::gui::Draw { framebuffer: [854, 480], viewport: [0, 0, 854, 480], ..Default::default() };
            let rect = crate::gui_rects::Rect { pos: [x, 0.0, x + 4.0, 4.0], z: 0.0, uv: [0.0; 4], colors: [u32::MAX; 2] };
            entities.apply(Update::GuiRects(Box::new(draw), crate::gui_rects::TEXTURED, vec![rect]));
            entities.apply(Update::FrameEnd);
            match entities.gui.last() {
                Some(crate::gui::Command::Draw(draw)) => draw.mesh,
                other => panic!("expected a draw, got {other:?}"),
            }
        };
        let first = frame(&mut entities, 0.0);
        entities.dirty_lists.clear();
        assert_eq!(frame(&mut entities, 0.0), first, "unchanged geometry reuses its handle");
        assert!(entities.dirty_lists.is_empty(), "and is not re-uploaded");
        let moved = frame(&mut entities, 8.0);
        assert_ne!(moved, first);
        assert!(entities.lists.contains_key(&moved) && !entities.lists.contains_key(&first),
            "the stale handle retires when its frame commits");
    }

    #[test]
    fn font_metrics_survive_reset_and_world_unload() {
        // The FontRenderer (and its metric arrays) outlives the world; Java
        // re-sends only on change, so dropping them on Reset would leave text
        // records unexpandable forever after.
        let mut entities = Entities::default();
        let metrics = Box::new(crate::gui_text::FontMetrics {
            char_width: [4; 256],
            glyph_width: Box::new([0u8; 65536]),
        });
        assert!(entities.apply(Update::FontMetrics(metrics)).is_none());
        assert!(entities.font_metrics.is_some());
        assert!(matches!(entities.apply(Update::Reset), Some(Update::Reset)));
        assert!(entities.font_metrics.is_some(), "metrics outlive a reset");
        assert!(matches!(entities.apply(Update::UnloadWorld), Some(Update::Reset)));
        assert!(entities.font_metrics.is_some(), "metrics outlive world unload");
    }

    #[test]
    fn translucent_sort_drains_backlog_before_skipping_unchanged_frames() {
        let mut order = TranslucentOrder::default();
        let mut sections: Vec<_> = (0..17).rev().map(|x| (IVec3::new(x, 0, 0), None)).collect();
        let first = order.prepare(DVec3::ZERO, sections.iter().copied());
        assert_eq!(first.iter().map(|(_, pos)| pos.x).collect::<Vec<_>>(), (0..15).collect::<Vec<_>>());
        assert!(order.settled.is_none());
        for (_, pos) in first {
            sections.iter_mut().find(|(key, _)| *key == pos).unwrap().1 = Some(DVec3::ZERO);
        }
        let second = order.prepare(DVec3::ZERO, sections.iter().copied());
        assert_eq!(second.iter().map(|(_, pos)| pos.x).collect::<Vec<_>>(), [15, 16]);
        assert_eq!(order.settled, Some(DVec3::ZERO));
        assert!(order.prepare(DVec3::ZERO, std::iter::from_fn(|| panic!("unchanged terrain was scanned"))).is_empty());
        order.invalidate();
        assert_eq!(order.prepare(DVec3::ZERO, [(IVec3::X, None)].into_iter()).len(), 1);
    }

    #[test]
    fn translucent_sort_threshold_remains_relative_to_each_sections_last_sort() {
        let mut order = TranslucentOrder::default();
        let sections = [(IVec3::ZERO, Some(DVec3::ZERO))];
        assert!(order.prepare(DVec3::X, sections.into_iter()).is_empty());
        assert_eq!(order.prepare(DVec3::X * 1.001, sections.into_iter()).len(), 1);
        assert_eq!(order.prepare(-DVec3::X * 1.001, sections.into_iter()).len(), 1);
        assert!(order.prepare(DVec3::X * 0.9, sections.into_iter()).is_empty());
    }

    #[test]
    fn cached_translucent_preparation_matches_full_scans_through_movement_and_remeshing() {
        let mut order = TranslucentOrder::default();
        let mut sections: Vec<(IVec3, Option<DVec3>)> = (0..32).map(|x| (IVec3::new(x, 0, 0), None)).collect();
        for frame in 0..150 {
            let eye = DVec3::X * f64::from(frame / 25 * 2);
            if frame % 7 == 0 {
                sections[0].1 = None;
                order.invalidate();
            }
            if frame % 19 == 0 {
                sections.pop();
            }
            if frame % 11 == 0 {
                sections.push((IVec3::new(100 + frame, 0, 0), None));
                order.invalidate();
            }
            let mut expected = Vec::new();
            for &(pos, sorted_for) in &sections {
                if sorted_for.is_none_or(|p| p.distance_squared(eye) > 1.0) {
                    expected.push(((pos.as_dvec3() * 16.0 + DVec3::splat(8.0)).distance_squared(eye), pos));
                }
            }
            expected.sort_by(|a, b| a.0.total_cmp(&b.0));
            expected.truncate(15);
            let actual = order.prepare(eye, sections.iter().copied());
            assert_eq!(actual, expected, "frame {frame}");
            for (_, pos) in actual {
                sections.iter_mut().find(|(key, _)| *key == pos).unwrap().1 = Some(eye);
            }
        }
    }

    #[test]
    fn deferred_mesh_reuses_storage_and_bounds_retained_capacity() {
        let mesh = crate::world::Mesh {
            occlusion: Default::default(),
            opaque: vec![[Vertex { pos: [0.0; 3], uv: [0.0; 2], color: [0; 4], light: [0; 4] }; 4]],
            translucent: Vec::new(),
        };
        let pointer = mesh.opaque.as_ptr();
        let mut cache = DeferredMesh::default();
        cache.store(IVec3::X, mesh);
        assert!(cache.take(IVec3::Y).is_none());
        assert_eq!(cache.hits, 0);
        assert_eq!(cache.bytes(), size_of::<[Vertex; 4]>());
        let mesh = cache.take(IVec3::X).unwrap();
        assert_eq!(mesh.opaque.as_ptr(), pointer);
        assert_eq!(cache.hits, 1);
        assert_eq!(cache.bytes(), 0);
        cache.store(IVec3::X, mesh);
        // Oversized meshes are refused; what's already held stays.
        cache.store(IVec3::Y, crate::world::Mesh {
            occlusion: Default::default(),
            opaque: Vec::with_capacity(MAX_DEFERRED_MESH_BYTES / size_of::<[Vertex; 4]>() + 1),
            translucent: Vec::new(),
        });
        assert!(!cache.contains(IVec3::Y) && cache.contains(IVec3::X));
        assert_eq!(cache.bytes(), size_of::<[Vertex; 4]>());
        // Replacing an entry with an oversized one drops it and frees its bytes.
        cache.store(IVec3::X, crate::world::Mesh {
            occlusion: Default::default(),
            opaque: Vec::new(),
            translucent: Vec::with_capacity(MAX_DEFERRED_MESH_BYTES / size_of::<Vertex>() + 1),
        });
        assert!(cache.pending.is_empty());
        assert_eq!(cache.bytes(), 0);
    }

    #[test]
    fn parallel_meshing_matches_serial_meshing_in_order() {
        use crate::world::{Blocks, StateInfo, flags};
        let mut world = World::default();
        let mut dirty = FxHashSet::default();
        let mut removed = Vec::new();
        world.apply(Update::StateDef(1, StateInfo {
            model: "minecraft:block/stone".into(), flags: flags::FULL_CUBE, ..Default::default()
        }), &mut dirty, &mut removed);
        let positions: Vec<IVec3> = (0..20).map(|i| IVec3::new(i * 2, 0, 0)).collect();
        for &pos in &positions {
            world.apply(Update::Section(pos, Blocks::Uniform(1)), &mut dirty, &mut removed);
        }
        let serial: Vec<_> = positions.iter().map(|&pos| world.mesh(pos)).collect();
        let parallel = mesh_parallel(&world, &positions);
        assert_eq!(parallel.len(), serial.len());
        for (a, b) in parallel.iter().zip(&serial) {
            assert_eq!(a.opaque.len(), b.opaque.len());
            assert_eq!(a.translucent.len(), b.translucent.len());
        }
        assert!(serial.iter().any(|mesh| !mesh.opaque.is_empty()), "the fixture actually meshes geometry");
    }

    #[test]
    fn terrain_feed_invalidates_deferred_meshes_but_entity_frames_do_not() {
        let mut app = App::default();
        app.deferred_mesh.store(IVec3::X, crate::world::Mesh::default());
        app.feed_records(&framed(protocol::TAG_FRAME_END, &[]));
        assert!(!app.deferred_mesh.pending.is_empty());
        // A section update far away keeps unrelated prebuilt meshes (chunk streaming).
        let far = IVec3::new(40, 0, 0);
        app.deferred_mesh.store(far, crate::world::Mesh::default());
        app.feed_records(&framed_words(protocol::TAG_UNIFORM_SECTION, &[0, 0, 0, 1]));
        assert!(app.deferred_mesh.contains(far) && !app.deferred_mesh.contains(IVec3::X));
        app.deferred_mesh.invalidate();
        // A changed section (an identical resend only remeshes itself).
        let section = framed_words(protocol::TAG_UNIFORM_SECTION, &[0, 0, 0, 2]);
        for bytes in [section, framed(protocol::TAG_RESET, &[]), framed(protocol::TAG_UNLOAD_WORLD, &[])] {
            app.deferred_mesh.store(IVec3::X, crate::world::Mesh::default());
            app.feed_records(&bytes);
            assert!(app.deferred_mesh.pending.is_empty());
        }
    }

    #[test]
    fn skipped_acquisitions_keep_feed_updates_without_running_gpu_preparation() {
        let mut app = App::default();
        for reason in [SkipReason::Timeout, SkipReason::Occluded, SkipReason::Lost, SkipReason::Outdated, SkipReason::Validation] {
            let bytes = framed_words(protocol::TAG_UNIFORM_SECTION, &[1, 0, 0, 1]);
            app.feed_records(&bytes);
            let dirty = app.dirty.clone();
            let skipped = DrawResult { outcome: DrawOutcome::Skipped(reason), acquire: Duration::from_millis(1) };
            for _ in 0..100 {
                let result = render_acquired::<()>(Err(skipped), |_| panic!("GPU preparation ran without a surface image"));
                assert!(matches!(result.outcome, DrawOutcome::Skipped(r) if r == reason));
            }
            assert!(app.world.contains(IVec3::X));
            assert_eq!(app.dirty, dirty);
        }
        let result = render_acquired(Ok(7), |drawn| DrawResult { outcome: DrawOutcome::Presented { drawn }, acquire: Duration::ZERO });
        assert!(matches!(result.outcome, DrawOutcome::Presented { drawn: 7 }));
    }

    #[test]
    fn transition_gate_presents_loading_frames_holds_voids_and_reveals_on_coverage() {
        let mut app = App::default();
        let camera = Camera::default();
        // Not armed: nothing to gate.
        assert_eq!(app.transition_gate(&camera), TransitionGate::Done);

        // World join, nothing published yet: hold — never a bare void.
        app.transition = Some(Instant::now());
        app.transition_menu = false;
        assert_eq!(app.transition_gate(&camera), TransitionGate::Hold);

        // The captured loading screen (default camera) may present mid-transition.
        app.entities.apply(Update::FrameBegin(crate::FrameCamera::default()));
        app.entities.apply(Update::GuiDraw(Box::new(crate::gui::Draw { mesh: 7, ..Default::default() })));
        app.entities.apply(Update::FrameEnd);
        assert_eq!(app.transition_gate(&camera), TransitionGate::Present);

        // A real-camera frame whose terrain hasn't arrived still holds.
        app.entities.apply(Update::FrameBegin(crate::FrameCamera::from_angles(DVec3::new(80.0, 70.0, 80.0), 0.0, 0.0)));
        app.entities.apply(Update::FrameEnd);
        assert_eq!(app.transition_gate(&camera), TransitionGate::Hold);

        // Ten meshed sections near the eye reveal the world.
        let vertex = crate::world::GpuVertex { pos: [0; 4], uv: [0; 2], color: [0; 4] };
        let mut placed = 0;
        'fill: for x in 0..4 {
            for z in 0..4 {
                app.meshes.insert(IVec3::new(x, 0, z), GpuMesh {
                    opaque: Some(OpaqueMesh::Pending(vec![[vertex; 4]], None, 0)),
                    translucent: None,
                    pending: None,
                });
                placed += 1;
                if placed >= 10 {
                    break 'fill;
                }
            }
        }
        assert_eq!(app.transition_gate(&camera), TransitionGate::Done);
    }

    /// A pending section that retains its previous arena lease still reports
    /// an allocation: the command list keeps drawing the stale-but-valid range
    /// instead of opening a hole while the replacement waits on staging.
    #[test]
    fn pending_mesh_exposes_its_retained_allocation() {
        let space = std::sync::Arc::new(std::sync::Mutex::new(crate::terrain_batch::Ranges::default()));
        let alloc = crate::terrain_batch::Allocation::reserve(&space, 16, 1024, None).unwrap();
        assert!(OpaqueMesh::Pending(Vec::new(), Some(alloc), 0).allocation().is_some());
        assert!(OpaqueMesh::Pending(Vec::new(), None, 0).allocation().is_none());
        let alloc = crate::terrain_batch::Allocation::reserve(&space, 8, 1024, None).unwrap();
        let t = TranslucentMesh { storage: TranslucentDraw::Pending(Some(alloc), 0), quads: Vec::new(), centers: Vec::new(), sorted_for: None };
        assert!(t.allocation().is_some());
    }

    /// A real TAG_ATLAS_LAYOUT wire record drains, decodes, composes and lands
    /// as a ready texture — the same path the game feed takes.
    #[test]
    fn atlas_layout_record_installs_a_texture() {
        let mut app = App::default();
        let mut record = Vec::new();
        // Payload: handle 10, 64x64, mipmapped+linear with 5 levels, 2 sprites.
        for v in [10u32, 64, 64, 64 | 128 | (4 << 8), 2] {
            record.extend(v.to_le_bytes());
        }
        for (name, x, y, w, h) in [("minecraft:blocks/stone", 0u32, 0u32, 16u32, 16u32), ("minecraft:blocks/dirt", 16, 0, 16, 16)] {
            record.extend((name.len() as u32).to_le_bytes());
            record.extend(name.as_bytes());
            for v in [x, y, w, h, 0] {
                record.extend(v.to_le_bytes());
            }
        }
        let update = protocol::decode_record(protocol::TAG_ATLAS_LAYOUT, &record)
            .expect("layout record decodes");
        assert!(matches!(update, Update::AtlasLayout(10, _)), "decoded variant");
        let mut frame = Vec::new();
        frame.extend(0u32.to_le_bytes());
        frame.extend(0f32.to_le_bytes());
        frame.extend(0f32.to_le_bytes());
        for v in [0f64; 3] {
            frame.extend(v.to_le_bytes());
        }
        for v in glam::Mat4::IDENTITY.to_cols_array() {
            frame.extend(v.to_le_bytes());
        }
        let mut stream = Vec::new();
        stream.extend(protocol::TAG_FRAME.to_le_bytes());
        stream.extend((frame.len() as u32).to_le_bytes());
        stream.extend(&frame);
        stream.extend(protocol::TAG_ATLAS_LAYOUT.to_le_bytes());
        stream.extend((record.len() as u32).to_le_bytes());
        stream.extend(&record);
        stream.extend(protocol::TAG_FRAME_END.to_le_bytes());
        stream.extend(0u32.to_le_bytes());
        app.feed_records(&stream);
        let texture = app.entities.textures.ready.get(&10);
        assert!(texture.is_some(), "layout texture committed");
        assert_eq!(texture.unwrap().rgba.len(), texture.unwrap().byte_len(), "all levels composed");
    }

    #[test]
    fn transition_gate_settle_grace_waits_for_a_streamed_world() {
        let mut app = App { transition: Some(Instant::now() - Duration::from_millis(1600)), ..Default::default() };
        // Settled (nothing dirty) and past the grace — but no section ever
        // streamed, so the pipeline is settled-empty, not settled-loaded: hold.
        assert_eq!(app.transition_gate(&Camera::default()), TransitionGate::Hold);
        let mut dirty = FxHashSet::default();
        let mut removed = Vec::new();
        app.world.apply(Update::Section(IVec3::ZERO, crate::world::Blocks::Uniform(1)), &mut dirty, &mut removed);
        // `app.dirty` (the settle signal) wasn't populated by this direct apply,
        // so settled is true and a streamed world passes the grace.
        assert_eq!(app.transition_gate(&Camera::default()), TransitionGate::Done);
    }

    #[test]
    fn transition_gate_menu_unload_only_presents_fresh_gui() {
        let mut app = App { transition: Some(Instant::now()), transition_menu: true, ..Default::default() };
        assert_eq!(app.transition_gate(&Camera::default()), TransitionGate::Hold);
        // A completed frame with a real draw presents (menu/loading content).
        app.entities.apply(Update::FrameBegin(crate::FrameCamera::default()));
        app.entities.apply(Update::GuiDraw(Box::new(crate::gui::Draw { mesh: 7, ..Default::default() })));
        app.entities.apply(Update::FrameEnd);
        assert_eq!(app.transition_gate(&Camera::default()), TransitionGate::Present);
        // A clear-only frame holds — it is the fog-coloured void.
        app.entities.apply(Update::FrameBegin(crate::FrameCamera::default()));
        app.entities.apply(Update::GuiClear(crate::gui::Clear {
            mask: 0x4000, color_mask: 15, depth_write: false,
            framebuffer: [854, 480], scissor_enabled: false, scissor: [0; 4],
            color: [0.5, 0.0, 0.0, 1.0], depth: 1.0,
        }));
        app.entities.apply(Update::FrameEnd);
        assert_eq!(app.transition_gate(&Camera::default()), TransitionGate::Hold);
    }

    #[test]
    fn entity_snapshot_identity_distinguishes_resets_without_reusing_serials() {
        for reset in [Update::Reset, Update::UnloadWorld] {
            let mut entities = Entities::default();
            entities.apply(Update::FrameBegin(crate::FrameCamera::default()));
            entities.apply(Update::ListCall(crate::ListCall::default()));
            entities.apply(Update::FrameEnd);
            assert_eq!(entities.published.map(|snapshot| snapshot.sequence), Some(1));
            assert_eq!(entities.frame.len(), 1);
            entities.apply(reset);
            assert_eq!(entities.sequence, 1);
            assert!(entities.published.is_none() && entities.frame.is_empty());
            entities.apply(Update::FrameBegin(crate::FrameCamera::default()));
            entities.apply(Update::FrameEnd);
            assert_eq!(entities.published.map(|snapshot| snapshot.sequence), Some(2));
        }
    }

    #[test]
    fn reload_does_not_reclaim_while_asset_roots_are_delayed() {
        let start = Instant::now();
        let mut reclaim = ArenaReclaim::default();
        reclaim.update(&Update::Reset, start);
        assert!(!reclaim.due(start + Duration::from_secs(120)));
        reclaim.update(&Update::AssetRoots(Vec::new()), start + Duration::from_secs(121));
        assert!(!reclaim.due(start + Duration::from_secs(130)));
    }

    #[test]
    fn arena_reclamation_requires_unload_and_new_world_data_cancels_it() {
        let start = Instant::now();
        let mut reclaim = ArenaReclaim::default();
        assert!(!reclaim.due(start + Duration::from_secs(10)));
        reclaim.update(&Update::UnloadWorld, start);
        assert!(!reclaim.due(start + Duration::from_secs(1)));
        reclaim.update(&Update::AssetRoots(Vec::new()), start + Duration::from_secs(1));
        assert!(!reclaim.due(start + Duration::from_secs(10)));
        reclaim.update(&Update::UnloadWorld, start);
        assert!(reclaim.due(start + Duration::from_secs(2)));
        assert!(!reclaim.due(start + Duration::from_secs(3)));
        reclaim.update(&Update::UnloadWorld, start);
        reclaim.update(&Update::UnloadWorld, start + Duration::from_secs(1));
        assert!(!reclaim.due(start + Duration::from_secs(2)));
        assert!(reclaim.due(start + Duration::from_secs(3)));
        for update in [Update::Reset, Update::Section(IVec3::ZERO, crate::world::Blocks::Uniform(1))] {
            reclaim.update(&Update::UnloadWorld, start);
            reclaim.update(&update, start + Duration::from_secs(1));
            assert!(!reclaim.due(start + Duration::from_secs(120)));
        }
    }

    #[test]
    fn separate_unload_and_reload_batches_clear_mirrors_without_retiring_a_new_world() {
        let start = Instant::now();
        let mut app = App::default();
        for tag in [protocol::TAG_RESET, protocol::TAG_UNLOAD_WORLD] {
            let mut removed = Vec::new();
            app.world.apply(Update::Section(IVec3::ZERO, crate::world::Blocks::Uniform(1)), &mut app.dirty, &mut removed);
            app.entities.apply(entity_quad(1));
            app.entities.apply(Update::FrameBegin(crate::FrameCamera::default()));
            app.entities.apply(entity_call(1));
            app.entities.apply(Update::FrameEnd);
            assert!(app.world.contains(IVec3::ZERO) && !app.entities.frame.is_empty());
            app.feed_records(&framed(tag, &[]));
            assert!(!app.world.contains(IVec3::ZERO));
            assert!(app.dirty.is_empty() && app.entities.frame.is_empty() && app.entities.lists.is_empty());
            assert_eq!(app.arena_reclaim.due(start + Duration::from_secs(120)), tag == protocol::TAG_UNLOAD_WORLD);
        }
        app.feed_records(&framed(protocol::TAG_UNLOAD_WORLD, &[]));
        app.feed_records(&framed(protocol::TAG_RESET, &[]));
        assert!(!app.arena_reclaim.due(start + Duration::from_secs(120)));
    }

    #[test]
    fn direct_visibility_skips_batch_comparison_storage() {
        let view = TerrainView { eye: DVec3::ZERO, projection: Mat4::IDENTITY, distance: 64.0, sorted: true };
        let sections = [(IVec3::new(0, 0, -1), true, false)];
        let mut visibility = Visibility::default();
        assert!(visibility.prepare_for(view, sections.into_iter(), false));
        let changed = TerrainView { eye: DVec3::X * 4.0, ..view };
        assert!(visibility.prepare_for(changed, sections.into_iter(), false));
        assert!(visibility.previous_opaque.is_empty());
        assert!(!visibility.prepare(view, sections.into_iter()));
        assert_eq!(visibility.previous_opaque.len(), 1);
    }

    #[test]
    fn visibility_camera_motion_with_stable_opaque_list_does_not_dirty_batch() {
        let view = TerrainView { eye: DVec3::ZERO, projection: Mat4::IDENTITY, distance: 64.0, sorted: true };
        let sections = [(IVec3::new(0, 0, -1), true, true)];
        let mut visibility = Visibility::default();
        assert!(visibility.prepare(view, sections.into_iter()));
        assert!(!visibility.prepare(TerrainView { eye: DVec3::X * 4.0, ..view }, sections.into_iter()));
        assert_eq!(visibility.opaque[0].2.x, -4.0);
        // Sub-deadband motion reuses the cached list: the expanded frustum covers it.
        assert!(!visibility.prepare(TerrainView { eye: DVec3::X * 4.5, ..view },
            std::iter::from_fn(|| panic!("sub-deadband view scanned meshes"))));
        assert!(!visibility.prepare(TerrainView { projection: Mat4::from_scale(Vec3::splat(0.95)), ..view }, sections.into_iter()));
        visibility.invalidate();
        assert!(visibility.prepare(view, sections.into_iter()));
    }

    #[test]
    fn visibility_reuses_unchanged_views_and_invalidates_on_mesh_changes() {
        let view = TerrainView { eye: DVec3::ZERO, projection: Mat4::IDENTITY, distance: 64.0, sorted: true };
        let near = IVec3::new(0, 0, -1);
        let far = IVec3::new(0, 0, -2);
        let mut visibility = Visibility::default();
        assert!(visibility.prepare(view, [
            (far, true, true), (near, true, true), (IVec3::splat(100), true, true),
        ].into_iter()));
        assert_eq!(visibility.opaque.iter().map(|v| v.1).collect::<Vec<_>>(), [near, far]);
        assert_eq!(visibility.translucent.iter().map(|v| v.1).collect::<Vec<_>>(), [far, near]);
        assert!(!visibility.prepare(view, std::iter::from_fn(|| panic!("unchanged view scanned meshes"))));
        visibility.invalidate();
        assert!(visibility.prepare(view, std::iter::empty()));
        assert!(visibility.opaque.is_empty());
        assert!(visibility.translucent.is_empty());
    }

    #[test]
    fn visibility_key_includes_eye_projection_distance_and_order_mode() {
        let view = TerrainView { eye: DVec3::ZERO, projection: Mat4::IDENTITY, distance: 64.0, sorted: true };
        for changed in [
            TerrainView { eye: DVec3::X * 4.0, ..view },
            TerrainView { projection: Mat4::from_scale(Vec3::splat(2.0)), ..view },
            TerrainView { distance: 32.0, ..view },
            TerrainView { sorted: false, ..view },
        ] {
            let mut visibility = Visibility::default();
            assert!(visibility.prepare(view, std::iter::empty()));
            let mut visited = false;
            assert!(!visibility.prepare(changed, std::iter::from_fn(|| {
                visited = true;
                None
            })));
            assert!(visited);
            assert!(!visibility.prepare(changed, std::iter::empty()));
        }
    }

    #[test]
    fn batch_origins_preserve_precision_and_invalidate_when_the_anchor_changes() {
        for section in [IVec3::ZERO, IVec3::new(1_800_000, 4, -1_800_000), IVec3::new(-1_800_000, -4, 1_800_000)] {
            for fraction in [-8.25, -0.1, 0.25, 7.9, 8.25, 15.9] {
                let eye = section.as_dvec3() * 16.0 + DVec3::splat(fraction);
                let origin = batch_origin(eye);
                let local_eye = (eye - origin).as_vec3();
                assert!(local_eye.abs().max_element() <= 8.0);
                for delta in [IVec3::ZERO, IVec3::new(-8, 1, 8), IVec3::new(32, -2, -32)] {
                    let section_pos = (section + delta).as_dvec3() * 16.0;
                    let direct = (section_pos - eye).as_vec3();
                    let batched = (section_pos - origin).as_vec3() - local_eye;
                    let tolerance = direct.abs().max(Vec3::ONE) * (2.0 * f32::EPSILON);
                    assert!((batched - direct).abs().cmple(tolerance).all());
                }
            }
        }
        let view = TerrainView { eye: DVec3::X * 7.75, projection: Mat4::IDENTITY, distance: 64.0, sorted: true };
        let mut visibility = Visibility::default();
        let sections = [(IVec3::new(0, 0, -1), true, false)];
        assert!(visibility.prepare(view, sections.into_iter()));
        assert!(visibility.prepare(TerrainView { eye: DVec3::X * 8.9, ..view }, sections.into_iter()));
        assert_eq!(size_of::<Globals>(), 192);
    }

    #[test]
    fn cull_deadband_breaks_when_the_batch_origin_changes() {
        // A sub-deadband step can still cross the 16-block origin boundary
        // (it snaps at ±8 offsets) — pooled offsets are baked against the
        // origin, so the deadband must not hold across it.
        let view = TerrainView { eye: DVec3::X * 7.9, projection: Mat4::IDENTITY, distance: 64.0, sorted: true };
        let mut visibility = Visibility::default();
        let sections = [(IVec3::ZERO, true, false)];
        assert!(visibility.prepare(view, sections.into_iter()));
        // batch_origin: 7.9 -> 0, 8.1 -> 16 — inside the 1.0 deadband otherwise.
        assert!(visibility.prepare(TerrainView { eye: DVec3::X * 8.1, ..view }, sections.into_iter()));
        // With the origin now stable, the deadband holds again.
        assert!(!visibility.prepare(TerrainView { eye: DVec3::X * 8.9, ..view }, sections.into_iter()));
    }

    #[test]
    fn batch_key_tracks_opaque_membership_and_order_not_translucent_only_changes() {
        let view = TerrainView { eye: DVec3::ZERO, projection: Mat4::IDENTITY, distance: 64.0, sorted: false };
        let a = IVec3::new(0, 0, -1);
        let b = IVec3::new(0, 0, -2);
        let mut visibility = Visibility::default();
        assert!(visibility.prepare(view, [(a, true, false), (b, true, false)].into_iter()));
        let view = TerrainView { distance: 65.0, ..view };
        assert!(!visibility.prepare(view, [(a, true, true), (b, true, false)].into_iter()));
        assert_eq!(visibility.translucent.len(), 1);
        let view = TerrainView { distance: 66.0, ..view };
        assert!(visibility.prepare(view, [(b, true, false), (a, true, true)].into_iter()));
        let view = TerrainView { distance: 67.0, ..view };
        assert!(visibility.prepare(view, [(a, true, true)].into_iter()));
        assert_eq!(visibility.opaque.iter().map(|v| v.1).collect::<Vec<_>>(), [a]);
    }

    #[test]
    fn cached_section_offsets_preserve_large_coordinate_precision() {
        let section = IVec3::new(1_800_000, 4, -1_800_000);
        let eye = section.as_dvec3() * 16.0 + DVec3::new(0.25, 0.5, 0.75);
        let view = TerrainView { eye, projection: Mat4::IDENTITY, distance: 64.0, sorted: true };
        let mut visibility = Visibility::default();
        assert!(visibility.prepare(view, [(section, true, false)].into_iter()));
        assert_eq!(visibility.opaque[0].2, Vec3::new(-0.25, -0.5, -0.75));
        assert!(visibility.translucent.is_empty());
    }

    #[test]
    fn presentation_override_requires_support_and_respects_vsync() {
        use wgpu::PresentMode::*;
        assert_eq!(present_mode(false, false, &[Immediate, Mailbox]), AutoNoVsync);
        assert_eq!(present_mode(false, true, &[Immediate, Mailbox]), Mailbox);
        assert_eq!(present_mode(false, true, &[Fifo]), AutoNoVsync);
        assert_eq!(present_mode(true, true, &[Immediate, Mailbox]), AutoVsync);
        // Strict FIFO when available: relaxed would present late frames
        // mid-scanout (tearing); AutoVsync is the fallback only.
        assert_eq!(present_mode(true, false, &[FifoRelaxed, Fifo]), Fifo);
    }

    #[test]
    fn reporting_without_a_presentation_does_not_increment_fps() {
        let mut app = App::default();
        app.report();
        assert_eq!(app.stats.performance.window.presentations, 0);
    }

    #[test]
    fn snapshot_freshness_changes_only_on_complete_frames_and_survives_reset_identity() {
        let start = Instant::now();
        let mut entities = Entities::default();
        entities.apply_received(Update::FrameEnd, start);
        assert!(entities.published.is_none());
        entities.apply_received(Update::FrameBegin(crate::FrameCamera::default()), start);
        assert!(entities.published.is_none());
        let received = start + Duration::from_millis(5);
        entities.apply_received(Update::FrameEnd, received);
        let first = entities.published.unwrap();
        assert_eq!(first.received, received);
        assert_eq!(first.sequence, 1);
        entities.apply_received(Update::FrameBegin(crate::FrameCamera::default()), start + Duration::from_millis(10));
        entities.apply_received(Update::FrameBegin(crate::FrameCamera::default()), start + Duration::from_millis(20));
        assert_eq!(entities.published.unwrap().received, received);
        entities.apply_received(Update::FrameEnd, start + Duration::from_millis(25));
        assert_eq!(entities.published.unwrap().sequence, 2);
        entities.apply_received(Update::Reset, start + Duration::from_millis(30));
        entities.apply_received(Update::FrameEnd, start + Duration::from_millis(35));
        assert!(entities.published.is_none());
        entities.apply_received(Update::FrameBegin(crate::FrameCamera::default()), start + Duration::from_millis(40));
        entities.apply_received(Update::FrameEnd, start + Duration::from_millis(45));
        assert_eq!(entities.published.unwrap().sequence, 3);
        assert_eq!(entities.published.unwrap().received, start + Duration::from_millis(45));
    }

    #[test]
    fn camera_less_frame_end_commits_retained_defs_without_faking_freshness() {
        let now = Instant::now();
        let mut entities = Entities::default();
        // What a superseded End leaves: the frame opened, then its camera was
        // consumed before the real End arrived.
        entities.apply_received(Update::FrameBegin(crate::FrameCamera::default()), now);
        entities.pending_camera = None;
        entities.apply_received(Update::GlListReset(7), now);
        entities.apply_received(Update::FrameEnd, now);
        // Retained defs commit — a dropped Begin must not strand them.
        assert!(entities.dirty_lists.contains(&7));
        // Freshness still only counts camera-bearing frames.
        assert!(entities.published.is_none());
        assert!(entities.pending.is_empty() && entities.pending_gui.is_empty());
    }

    #[test]
    fn feed_metrics_count_all_consumed_frames_without_inventing_presentations() {
        let received = Instant::now();
        let mut payload = Vec::new();
        for value in [1u32, 0, 0] {
            payload.extend(value.to_le_bytes());
        }
        payload.extend([0; 24]);
        for value in Mat4::IDENTITY.to_cols_array() {
            payload.extend(value.to_le_bytes());
        }
        let mut frame = framed(protocol::TAG_FRAME, &payload);
        frame.extend(framed(protocol::TAG_FRAME_END, &[]));
        let mut app = App::default();
        app.stats.performance.begin_frame(received);
        app.feed_records(&frame.repeat(3));
        // Garbage committed to the ring: framing is corrupt, good records survive.
        app.feed_records(&[255; 4]);
        let metrics = &app.stats.performance.window;
        assert_eq!(metrics.snapshots, 3);
        assert_eq!(metrics.presentations, 0);
        assert_eq!(metrics.bytes, frame.len() as u64 * 3 + 4);
        assert_eq!(metrics.records, 6);
        assert_eq!(metrics.corrupt, 1);
        assert_eq!(metrics.invalid, 0);
        // A record from a newer writer is skipped by framing — no counters, no drop.
        let mut future = framed(200, &[1, 2, 3, 4]);
        future.extend(framed(protocol::TAG_FRAME_END, &[]));
        app.feed_records(&future);
        assert_eq!(app.stats.performance.window.corrupt, 1);
        assert_eq!(app.stats.performance.window.invalid, 0);
        assert!(app.entities.published.unwrap().received >= received);
        // A frame without its end marker publishes nothing new.
        app.feed_records(&frame[..frame.len() - 8]);
        assert_eq!(app.stats.performance.window.snapshots, 3);
        let report = app.stats.performance.report(received + Duration::from_secs(2), app.entities.published).unwrap();
        assert_eq!(report.rate(report.window.snapshots), 1.5);
        assert_eq!(report.snapshot_age.map(|age| age <= Duration::from_secs(2)), Some(true));
    }

    #[test]
    fn superseded_frames_drop_lane_records_and_defer_commits_to_the_last_frame() {
        let mut app = App::default();
        let mut payload = Vec::new();
        for value in [1u32, 0, 0] {
            payload.extend(value.to_le_bytes());
        }
        payload.extend([0; 24]);
        for value in Mat4::IDENTITY.to_cols_array() {
            payload.extend(value.to_le_bytes());
        }
        let frame_begin = framed(protocol::TAG_FRAME, &payload);
        // A list def emitted inside the superseded frame — retained state lands.
        let mut list = Vec::new();
        for value in [7u32, 7, 4, 12, 1, 0, 0, 3, 0, 48] {
            list.extend(value.to_le_bytes());
        }
        list.extend([0u8; 48]);
        let mut stream = frame_begin.clone();
        stream.extend(framed(protocol::TAG_GL_LIST, &list));
        stream.extend(framed_words(protocol::TAG_LIST_CALL_SAME, &[5])); // droppable
        stream.extend(framed(protocol::TAG_FRAME_END, &[]));
        stream.extend(frame_begin.clone());
        stream.extend(framed_words(protocol::TAG_LIST_CALL_SAME, &[5])); // applied: misses
        stream.extend(framed(protocol::TAG_FRAME_END, &[]));
        app.feed_records(&stream);

        // Both completed frames count toward the sequence/game-fps metric —
        // only the lane work of the superseded one is dropped.
        assert_eq!(app.entities.sequence, 2);
        assert_eq!(app.stats.performance.window.snapshots, 2);
        // The last frame's SAME was applied (its miss tripped the stats gate —
        // `same_miss` itself resets at each committed FrameEnd).
        assert!(app.entities.same_log_at.is_some(), "the last frame's SAME was applied");
        assert!(app.entities.lists.contains_key(&7), "the superseded frame's defs still commit");
        assert!(app.entities.pending_camera.is_none(), "the skipped commit still closes the frame");
        assert_eq!(app.stats.performance.window.coalesced, 2, "SAME record + FrameEnd");

        // A full shadow in the superseded frame is a baseline carrier: the last
        // frame's repeat must still resolve even though the repeat itself drops.
        let mut shadow = Vec::new();
        for value in [9u32] { shadow.extend(value.to_le_bytes()); }
        for value in [1.0f64, 65.0, -2.0] { shadow.extend(value.to_bits().to_le_bytes()); }
        for value in [0.5f32.to_bits(), 7, 240.0f32.to_bits(), 240.0f32.to_bits(), 10, 1] {
            shadow.extend(value.to_le_bytes());
        }
        for value in [-0.25f32, 0.75, -0.9, -0.5, 0.5, 0.5] {
            shadow.extend(value.to_bits().to_le_bytes());
        }
        let mut shadows = frame_begin.clone();
        shadows.extend(framed(protocol::TAG_ENTITY_SHADOW, &shadow));
        shadows.extend(framed(protocol::TAG_FRAME_END, &[]));
        shadows.extend(frame_begin.clone());
        shadows.extend(framed_words(protocol::TAG_ENTITY_SHADOW_REPEAT, &[9]));
        shadows.extend(framed(protocol::TAG_FRAME_END, &[]));
        app.feed_records(&shadows);
        assert!(app.entities.shadows.contains_key(&9), "superseded full shadow is retained for repeats");
        assert_eq!(app.entities.shadow_misses, 0);

        // A frame straddling two drains is superseded once a later frame completes.
        let mut first = frame_begin.clone();
        first.extend(framed_words(protocol::TAG_LIST_CALL_SAME, &[5]));
        app.feed_records(&first); // no complete frame yet: applied (miss)
        assert_eq!(app.entities.same_miss, 1);
        let mut rest = framed(protocol::TAG_FRAME_END, &[]);
        rest.extend(frame_begin);
        rest.extend(framed(protocol::TAG_FRAME_END, &[]));
        app.feed_records(&rest);
        assert_eq!(app.entities.sequence, 6, "every completed frame still counts");
        assert_eq!(app.stats.performance.window.snapshots, 6);
        assert!(app.entities.pending_camera.is_none());
    }

    #[test]
    #[ignore = "run Gradle entityBridgeCheck first"]
    fn java_model_and_pose_fixture_matches_native_reference_geometry() {
        let resets = std::fs::read(concat!(env!("CARGO_MANIFEST_DIR"), "/../build/bridge-check/world-resets.bin")).unwrap();
        assert!(matches!(protocol::decode(&resets).unwrap().as_slice(),
            [Update::Reset, Update::WorldFlags(1), Update::UnloadWorld, Update::WorldFlags(0)]));
        let java_poses = std::fs::read(concat!(env!("CARGO_MANIFEST_DIR"), "/../build/bridge-check/java-model-poses.bin")).unwrap();
        let reference = std::fs::read(concat!(env!("CARGO_MANIFEST_DIR"), "/../build/bridge-check/java-model-matrices.bin")).unwrap();
        let mut java_entities = Entities::default();
        let camera = crate::FrameCamera {
            eye: DVec3::new(30_000_000.25, 65.5, -30_000_000.75), view: Mat4::IDENTITY, ..Default::default()
        };
        java_entities.apply(Update::FrameBegin(camera));
        for update in protocol::decode(&java_poses).unwrap() {
            java_entities.apply(update);
        }
        assert!(java_entities.frame.is_empty());
        java_entities.apply(Update::FrameEnd);
        assert_eq!(java_entities.frame.len(), 16);
        for (call, matrix) in java_entities.frame.iter().zip(reference.as_chunks::<64>().0) {
            for (actual, bytes) in call.modelview.iter().zip(matrix.as_chunks::<4>().0) {
                assert!((actual - f32::from_le_bytes(*bytes)).abs() < 2e-5, "Java-driven pose differs from vanilla model transform");
            }
            assert_eq!(call.lightmap, [80.0, 240.0]);
        }
        assert_ne!(java_entities.frame[2].modelview, java_entities.frame[10].modelview);
        java_entities.apply(Update::FrameBegin(camera));
        java_entities.apply(Update::FrameEnd);
        assert!(java_entities.frame.is_empty());
        java_entities.apply(Update::Reset);
        assert!(java_entities.models.is_empty());
        let boats = std::fs::read(concat!(env!("CARGO_MANIFEST_DIR"), "/../build/bridge-check/native-boat.bin")).unwrap();
        let expected = std::fs::read(concat!(env!("CARGO_MANIFEST_DIR"), "/../build/bridge-check/native-boat-matrices.bin")).unwrap();
        let mut boat_entities = Entities::default();
        let boat_camera = crate::FrameCamera {
            eye: DVec3::new(30_000_000.25, 65.0, -30_000_000.75), view: Mat4::IDENTITY, ..Default::default()
        };
        boat_entities.apply(Update::FrameBegin(boat_camera));
        for update in protocol::decode(&boats).unwrap() {
            boat_entities.apply(update);
        }
        assert!(boat_entities.frame.is_empty());
        boat_entities.apply(Update::FrameEnd);
        assert_eq!(boat_entities.frame.len(), 8);
        for (i, (call, matrix)) in boat_entities.frame.iter().zip(expected.as_chunks::<64>().0).enumerate() {
            for (actual, bytes) in call.modelview.iter().zip(matrix.as_chunks::<4>().0) {
                assert!((actual - f32::from_le_bytes(*bytes)).abs() < 2e-5, "boat part {i} does not match vanilla");
            }
            assert_eq!(call.lightmap, [80.0, 240.0]);
            assert_eq!(call.state.flags & crate::entity_state::COLOR_WRITE_OFF != 0, i == 7);
        }
        boat_entities.apply(Update::FrameBegin(boat_camera));
        boat_entities.apply(Update::FrameEnd);
        assert!(boat_entities.frame.is_empty());
        boat_entities.apply(Update::Reset);
        assert!(boat_entities.models.is_empty() && boat_entities.lists.is_empty());
        let cameras = std::fs::read(concat!(env!("CARGO_MANIFEST_DIR"), "/../build/bridge-check/camera-frames.bin")).unwrap();
        let cameras = protocol::decode(&cameras).unwrap();
        assert_eq!(cameras.len(), 5);
        let origin = DVec3::new(30_000_000.25, 65.0, -30_000_000.75);
        let forward = forward(37.0, -20.0);
        for (i, update) in cameras.iter().enumerate() {
            let Update::FrameBegin(frame) = update else { panic!("expected camera frame") };
            let mode = if i < 3 { i } else { i - 2 };
            let distance = if i < 3 { 4.0 } else { 0.5 };
            let shift = match mode { 0 => 0.05, 1 => -distance, _ => distance };
            let expected_eye = origin + (forward * shift + Vec3::new(0.0, 1.62, 0.0)).as_dvec3();
            assert!((frame.eye - expected_eye).length() < 2e-5);
            let look = if mode == 2 { -forward } else { forward };
            assert!((frame.view.transform_vector3(look) + Vec3::Z).length() < 2e-5);
            let camera = Camera { pos: frame.eye, view: frame.view, ..Default::default() };
            let point = frame.eye + look.as_dvec3() * 2.0;
            let clip = view_projection(&camera, 1.0).project_point3((point - camera.pos).as_vec3());
            assert!(clip.x.abs() < 2e-5 && clip.y.abs() < 2e-5 && clip.z > 0.0 && clip.z < 1.0);
        }
        let bytes = std::fs::read(concat!(env!("CARGO_MANIFEST_DIR"), "/../build/bridge-check/entity-model.bin")).unwrap();
        let updates = protocol::decode(&bytes).unwrap();
        let mut entities = Entities::default();
        entities.apply(Update::FrameBegin(crate::FrameCamera { eye: DVec3::new(30_000_000.25, 65.5, 3.0), ..Default::default() }));
        for update in updates {
            entities.apply(update);
        }
        assert!(entities.models.is_empty());
        assert!(entities.frame.is_empty());
        entities.apply(Update::FrameEnd);
        let model = &entities.models[&3];
        assert_eq!(model.parts.len(), 6);
        assert_eq!(entities.frame.len(), 2);
        assert!(entities.frame.iter().all(|call| call.texture == crate::entity_fire::ATLAS_TEXTURE && call.overlay == [0.0; 4]));
    }

    #[test]
    fn models_publish_atomically_and_preserve_draw_order() {
        use crate::entity_models::{Instance, Material, Model, Part, Transform, NO_PARENT};
        let mut entities = Entities::default();
        entities.apply(Update::FrameBegin(crate::FrameCamera::default()));
        entities.apply(entity_call(4));
        entities.apply(Update::EntityModel(Model::new(3, vec![Part { mesh: 7, parent: NO_PARENT, bind: Transform::default() }]).unwrap()));
        entities.apply(Update::MatrixModelPose(1, Instance {
            model: 3, entity: 42, position: DVec3::ZERO,
            material: Material::default(), parts: std::sync::Arc::new(vec![Transform::default()]),
        }, Mat4::IDENTITY));
        entities.apply(entity_call(9));
        assert!(entities.models.is_empty());
        assert!(entities.frame.is_empty());
        entities.apply(Update::FrameEnd);
        assert_eq!(entities.frame.iter().map(|call| call.list).collect::<Vec<_>>(), [4, 7, 9]);
        entities.apply(Update::EntityModel(Model::new(3, vec![Part { mesh: 99, parent: NO_PARENT, bind: Transform::default() }]).unwrap()));
        assert!(entities.pending_models.is_empty());
        assert_eq!(entities.models[&3].parts[0].mesh, 7);
    }

    #[test]
    fn gui_segments_replay_kept_commands_in_stream_order() {
        let clear = |depth| Update::GuiClear(crate::gui::Clear {
            mask: 0x100, color_mask: 15, depth_write: true,
            framebuffer: [854, 480], scissor_enabled: false, scissor: [0; 4],
            color: [0.0; 4], depth,
        });
        let depths = |entities: &Entities| entities.gui.iter().map(|c| match c {
            crate::gui::Command::Clear(clear) => clear.depth,
            _ => -1.0,
        }).collect::<Vec<_>>();
        let mut entities = Entities::default();
        entities.apply(Update::FrameBegin(crate::FrameCamera::default()));
        entities.apply(clear(0.1));
        entities.apply(Update::GuiSegment { op: 0, id: 0 });
        entities.apply(clear(0.2));
        entities.apply(clear(0.3));
        entities.apply(Update::GuiSegment { op: 1, id: 0 });
        entities.apply(clear(0.4));
        entities.apply(Update::FrameEnd);
        assert_eq!(depths(&entities), [0.1, 0.2, 0.3, 0.4]);
        // The next frame replays the kept two between its own commands.
        entities.apply(Update::FrameBegin(crate::FrameCamera::default()));
        entities.apply(clear(0.5));
        entities.apply(Update::GuiSegment { op: 2, id: 0 });
        entities.apply(clear(0.6));
        entities.apply(Update::FrameEnd);
        assert_eq!(depths(&entities), [0.5, 0.2, 0.3, 0.6]);
        // A reset drops what was kept.
        entities.apply(Update::Reset);
        entities.apply(Update::FrameBegin(crate::FrameCamera::default()));
        entities.apply(Update::GuiSegment { op: 2, id: 0 });
        entities.apply(Update::FrameEnd);
        assert!(entities.gui.is_empty());
    }

    #[test]
    fn shadow_repeats_reuse_the_latest_complete_shadow_until_reset() {
        let mut entities = Entities::default();
        let camera = crate::FrameCamera::default();
        let shadow = crate::entity_shadow::Shadow {
            entity: 9, origin: glam::DVec3::new(1.0, 65.0, -2.0), size: 0.5, texture: 7,
            lightmap: [240.0, 240.0], flags: crate::entity_state::DEPTH_TEST | crate::entity_state::BLEND,
            quads: vec![[-0.25, 0.75, -0.9, -0.5, 0.5, 0.5]],
        };
        entities.apply(Update::FrameBegin(camera));
        entities.apply(Update::EntityShadowRepeat(9));
        assert_eq!(entities.shadow_misses, 1);
        assert!(entities.pending.is_empty());
        entities.apply(Update::EntityShadow(Box::new(shadow)));
        entities.apply(Update::EntityShadowRepeat(9));
        assert_eq!(entities.pending.len(), 2, "full shadow plus its repeat both draw");
        entities.apply(Update::FrameEnd);
        entities.apply(Update::FrameBegin(camera));
        entities.apply(Update::EntityShadowRepeat(9));
        assert_eq!(entities.pending.len(), 1, "the retained shadow survives frame boundaries");
        entities.apply(Update::Reset);
        entities.apply(Update::FrameBegin(camera));
        entities.apply(Update::EntityShadowRepeat(9));
        assert_eq!(entities.shadow_misses, 1, "reset also clears the stats window's miss count");
        assert!(entities.pending.is_empty(), "reset drops the retained referent");
    }

    #[test]
    fn pose_repeats_replay_the_cached_body_at_a_new_position() {
        use crate::entity_models::{Instance, Material, Model, NodeEdit, Part, PlacementEdit, Transform, NO_PARENT};
        let mut entities = Entities::default();
        let pose = |position| Instance {
            model: 3, entity: 42, position,
            material: Material { texture: 99, ..Material::default() },
            parts: std::sync::Arc::new(vec![Transform::default()]),
        };
        entities.apply(Update::EntityModel(Model::new(3, vec![Part { mesh: 7, parent: NO_PARENT, bind: Transform::default() }]).unwrap()));
        entities.apply(Update::FrameBegin(crate::FrameCamera::default()));
        entities.apply(Update::MatrixModelPose(1, pose(DVec3::ZERO), Mat4::IDENTITY));
        entities.apply(Update::FrameEnd);
        let first = Mat4::from_cols_array(&entities.frame[0].modelview);
        entities.apply(Update::FrameBegin(crate::FrameCamera::default()));
        entities.apply(Update::MatrixModelPoseSame { body: 1, position: DVec3::X, root: Mat4::IDENTITY });
        // A SAME for a body id never sent has nothing to replay: counted, not drawn.
        entities.apply(Update::MatrixModelPoseSame { body: 2, position: DVec3::X, root: Mat4::IDENTITY });
        entities.apply(Update::FrameEnd);
        assert_eq!(entities.frame.len(), 1);
        assert_eq!(entities.pose_misses, 1);
        let moved = Mat4::from_cols_array(&entities.frame[0].modelview);
        assert!(((moved.w_axis - first.w_axis).truncate().length() - 1.0).abs() < 1e-5, "{first:?} -> {moved:?}");

        let mut placement = PlacementEdit { mask: (1 << 9) | (1 << 13), ..Default::default() };
        placement.root_words[9] = 3.0f32.to_bits();
        placement.position_words[1] = 2.0f64.to_bits();
        entities.apply(Update::FrameBegin(crate::FrameCamera::default()));
        entities.apply(Update::MatrixModelPosePlace { body: 1, edit: placement });
        entities.apply(Update::MatrixModelPosePlace { body: 2, edit: placement });
        entities.apply(Update::FrameEnd);
        assert_eq!(entities.frame.len(), 1);
        assert_eq!(entities.pose_misses, 2);
        let cached = entities.pose_bodies.get(&1).expect("placement edits update the cached pose");
        assert_eq!(cached.instance.position, glam::DVec3::new(1.0, 2.0, 0.0));
        assert_eq!(cached.root.to_cols_array()[12], 3.0);
        let placed = Mat4::from_cols_array(&entities.frame[0].modelview);

        entities.apply(Update::FrameBegin(crate::FrameCamera::default()));
        entities.apply(Update::MatrixModelPoseRepeatBatch(vec![1, 2]));
        entities.apply(Update::FrameEnd);
        assert_eq!(entities.frame.len(), 1);
        assert_eq!(entities.pose_misses, 3);
        let repeated = Mat4::from_cols_array(&entities.frame[0].modelview);
        assert!((repeated.w_axis - placed.w_axis).length() < 1e-5, "{placed:?} -> {repeated:?}");

        let mut replacement = Transform::default();
        replacement.translation = glam::Vec3::Z;
        entities.apply(Update::FrameBegin(crate::FrameCamera::default()));
        entities.apply(Update::MatrixModelPoseSharedMaterial {
            base_body: 1, body: 3, model: 3, entity: 42, position: DVec3::X, root: Mat4::IDENTITY,
            parts: std::sync::Arc::new(vec![replacement]),
        });
        entities.apply(Update::MatrixModelPoseSharedMaterial {
            base_body: 99, body: 4, model: 3, entity: 42, position: DVec3::X, root: Mat4::IDENTITY,
            parts: std::sync::Arc::new(vec![replacement]),
        });
        entities.apply(Update::FrameEnd);
        assert_eq!(entities.frame.len(), 1);
        assert_eq!(entities.pose_misses, 4);
        let cached = entities.pose_bodies.get(&3).expect("shared-material replacement is cached");
        assert_eq!(cached.instance.material.texture, 99);
        assert_eq!(cached.instance.parts[0].translation, glam::Vec3::Z);

        entities.apply(Update::FrameBegin(crate::FrameCamera::default()));
        entities.apply(Update::MatrixModelPoseSharedParts {
            base_body: 3, body: 5, model: 3, entity: 42, position: DVec3::X, root: Mat4::IDENTITY,
            material: Material { texture: 55, ..Material::default() },
        });
        entities.apply(Update::MatrixModelPoseSharedParts {
            base_body: 3, body: 6, model: 4, entity: 42, position: DVec3::X, root: Mat4::IDENTITY,
            material: Material { texture: 56, ..Material::default() },
        });
        entities.apply(Update::MatrixModelPoseSharedParts {
            base_body: 99, body: 7, model: 3, entity: 42, position: DVec3::X, root: Mat4::IDENTITY,
            material: Material { texture: 57, ..Material::default() },
        });
        entities.apply(Update::FrameEnd);
        assert_eq!(entities.frame.len(), 1);
        assert_eq!(entities.pose_misses, 6);
        let cached = entities.pose_bodies.get(&5).expect("shared-parts replacement is cached");
        assert_eq!(cached.instance.material.texture, 55);
        assert_eq!(cached.instance.parts[0].translation, glam::Vec3::Z);
        assert!(!entities.pose_bodies.contains_key(&6));
        assert!(!entities.pose_bodies.contains_key(&7));

        let mut edit = NodeEdit { node: 0, mask: 1, words: [0; 10] };
        edit.words[0] = 5.0f32.to_bits();
        entities.apply(Update::FrameBegin(crate::FrameCamera::default()));
        entities.apply(Update::MatrixModelPoseNodeDelta {
            base_body: 5, body: 8, model: 3, entity: 42, edits: vec![edit],
        });
        let mut out_of_range = edit;
        out_of_range.node = 1;
        entities.apply(Update::MatrixModelPoseNodeDelta {
            base_body: 5, body: 9, model: 3, entity: 42, edits: vec![out_of_range],
        });
        entities.apply(Update::FrameEnd);
        assert_eq!(entities.frame.len(), 1);
        assert_eq!(entities.pose_misses, 7);
        let cached = entities.pose_bodies.get(&8).expect("node-delta replacement is cached");
        assert_eq!(cached.instance.material.texture, 55);
        assert_eq!(cached.instance.position, DVec3::X);
        assert_eq!(cached.instance.parts[0].translation, glam::Vec3::new(5.0, 0.0, 1.0));
        assert!(!entities.pose_bodies.contains_key(&9));

        let mut placement = PlacementEdit { mask: 1 << 12, ..Default::default() };
        placement.position_words[0] = 3.0f64.to_bits();
        let mut moved_edit = NodeEdit { node: 0, mask: 1 << 1, words: [0; 10] };
        moved_edit.words[1] = 2.0f32.to_bits();
        entities.apply(Update::FrameBegin(crate::FrameCamera::default()));
        entities.apply(Update::MatrixModelPoseMovedNodeDelta {
            base_body: 8, body: 10, model: 3, entity: 42, placement, edits: vec![moved_edit],
        });
        entities.apply(Update::MatrixModelPoseMovedNodeDelta {
            base_body: 8, body: 11, model: 3, entity: 42, placement, edits: vec![out_of_range],
        });
        entities.apply(Update::FrameEnd);
        assert_eq!(entities.frame.len(), 1);
        assert_eq!(entities.pose_misses, 8);
        let cached = entities.pose_bodies.get(&10).expect("moved node-delta replacement is cached");
        assert_eq!(cached.instance.material.texture, 55);
        assert_eq!(cached.instance.position, glam::DVec3::new(3.0, 0.0, 0.0));
        assert_eq!(cached.instance.parts[0].translation, glam::Vec3::new(5.0, 2.0, 1.0));
        let base = entities.pose_bodies.get(&8).expect("the moved delta base remains cached");
        assert_eq!(base.instance.position, DVec3::X);
        assert_eq!(base.instance.parts[0].translation, glam::Vec3::new(5.0, 0.0, 1.0));
        assert!(!entities.pose_bodies.contains_key(&11));
    }

    #[test]
    fn pose_repeat_batches_apply_in_stream_order() {
        use crate::entity_models::{Instance, Material, Model, Part, Transform, NO_PARENT};
        let mut entities = Entities::default();
        let pose = |position| Instance {
            model: 3, entity: 42, position,
            material: Material::default(),
            parts: std::sync::Arc::new(vec![Transform::default()]),
        };
        entities.apply(Update::EntityModel(Model::new(3, vec![Part { mesh: 7, parent: NO_PARENT, bind: Transform::default() }]).unwrap()));
        entities.apply(Update::FrameBegin(crate::FrameCamera::default()));
        entities.apply(Update::MatrixModelPose(1, pose(DVec3::X), Mat4::IDENTITY));
        entities.apply(Update::MatrixModelPose(2, pose(DVec3::Y), Mat4::IDENTITY));
        entities.apply(Update::FrameEnd);
        entities.apply(Update::FrameBegin(crate::FrameCamera::default()));
        entities.apply(Update::MatrixModelPoseRepeatBatch(vec![2, 1, 99]));
        entities.apply(Update::FrameEnd);
        assert_eq!(entities.frame.len(), 2);
        assert_eq!(entities.pose_misses, 1);
        let first = Mat4::from_cols_array(&entities.frame[0].modelview);
        let second = Mat4::from_cols_array(&entities.frame[1].modelview);
        assert!(first.w_axis.y > 0.5 && first.w_axis.x.abs() < 0.5, "batch must emit body 2 first: {first:?}");
        assert!(second.w_axis.x < -0.5 && second.w_axis.y.abs() < 0.5, "batch must emit body 1 second: {second:?}");
    }

    #[test]
    fn pose_repeats_use_cached_node_matrices() {
        use crate::entity_models::{Instance, Material, Model, Part, Transform, NO_PARENT};
        let mut entities = Entities::default();
        entities.apply(Update::EntityModel(Model::new(3, vec![Part { mesh: 7, parent: NO_PARENT, bind: Transform::default() }]).unwrap()));
        entities.apply(Update::FrameBegin(crate::FrameCamera::default()));
        entities.apply(Update::MatrixModelPose(1, Instance {
            model: 3, entity: 42, position: DVec3::ZERO,
            material: Material::default(), parts: std::sync::Arc::new(vec![Transform::default()]),
        }, Mat4::IDENTITY));
        assert!(entities.pose_bodies.get(&1).is_some_and(|cached| cached.node_matrices.is_none()));
        entities.apply(Update::MatrixModelPoseRepeat { body: 1 });
        entities.apply(Update::FrameEnd);
        let cached = entities.pose_bodies.get_mut(&1).expect("pose body cached");
        let matrices = cached.node_matrices.as_mut().expect("frame end populates node matrices");
        matrices[0] = Mat4::from_translation(glam::Vec3::Z);

        entities.apply(Update::FrameBegin(crate::FrameCamera { eye: DVec3::X, ..Default::default() }));
        entities.apply(Update::MatrixModelPoseRepeat { body: 1 });
        entities.apply(Update::FrameEnd);
        assert_eq!(entities.frame.len(), 1);
        let repeated = Mat4::from_cols_array(&entities.frame[0].modelview);
        assert!(repeated.w_axis.z.abs() > 0.5, "repeat must compose the cached node matrix: {repeated:?}");
    }

    #[test]
    fn node_deltas_move_and_update_inherited_node_matrices() {
        use crate::entity_models::{Instance, Material, Model, NodeEdit, Part, Transform, NO_PARENT};
        let mut entities = Entities::default();
        entities.apply(Update::EntityModel(Model::new(3, vec![
            Part { mesh: 7, parent: NO_PARENT, bind: Transform::default() },
            Part { mesh: 8, parent: NO_PARENT, bind: Transform::default() },
        ]).unwrap()));
        entities.apply(Update::FrameBegin(crate::FrameCamera::default()));
        entities.apply(Update::MatrixModelPose(1, Instance {
            model: 3, entity: 42, position: DVec3::ZERO,
            material: Material::default(), parts: Arc::new(vec![Transform::default(), Transform::default()]),
        }, Mat4::IDENTITY));
        let sentinel = Mat4::from_translation(Vec3::new(9.0, 8.0, 7.0));
        entities.pose_bodies.get_mut(&1).expect("base pose").node_matrices =
            Some(Box::new([Mat4::IDENTITY, sentinel]));
        let mut edit = NodeEdit { node: 0, mask: 1, words: [0; 10] };
        edit.words[0] = 5.0f32.to_bits();
        entities.apply(Update::MatrixModelPoseNodeDelta {
            base_body: 1, body: 2, model: 3, entity: 42, edits: vec![edit],
        });
        entities.apply(Update::FrameEnd);

        assert!(entities.pose_bodies.get(&1).is_some_and(|cached| cached.node_matrices.is_none()),
            "the child inherits the base body's matrix allocation");
        let matrices = entities.pose_bodies.get(&2)
            .and_then(|cached| cached.node_matrices.as_deref()).expect("child node matrices");
        assert_eq!(matrices[1], sentinel, "unchanged nodes reuse the inherited local matrix");
        assert!(matrices[0].w_axis.x.abs() > 4.5, "edited nodes recompute their local matrix: {:?}", matrices[0]);
    }

    #[test]
    fn stable_pose_repeats_reuse_frame_draw_calls_and_position_invalidates_them() {
        use crate::entity_models::{Instance, Material, Model, Part, Transform, NO_PARENT};
        let mut entities = Entities::default();
        entities.apply(Update::EntityModel(Model::new(3, vec![Part { mesh: 7, parent: NO_PARENT, bind: Transform::default() }]).unwrap()));
        let pose = |x| Instance {
            model: 3, entity: 42, position: glam::DVec3::new(x, 0.0, 0.0),
            material: Material::default(), parts: std::sync::Arc::new(vec![Transform::default()]),
        };
        entities.apply(Update::FrameBegin(crate::FrameCamera::default()));
        entities.apply(Update::MatrixModelPose(1, pose(0.0), Mat4::IDENTITY));
        entities.apply(Update::MatrixModelPoseRepeat { body: 1 });
        entities.apply(Update::FrameEnd);
        for _ in 0..2 {
            entities.apply(Update::FrameBegin(crate::FrameCamera::default()));
            entities.apply(Update::MatrixModelPoseRepeat { body: 1 });
            entities.apply(Update::FrameEnd);
        }
        assert_eq!(entities.frame.len(), 1);
        let cached_draw = entities.frame[0].clone();
        entities.apply(Update::FrameBegin(crate::FrameCamera::default()));
        entities.apply(Update::MatrixModelPoseRepeat { body: 1 });
        entities.apply(Update::FrameEnd);
        assert_eq!(entities.frame.len(), 1);
        assert!(std::rc::Rc::ptr_eq(&cached_draw, &entities.frame[0]),
            "a stable repeated pose must replay its cached draw call");

        entities.apply(Update::FrameBegin(crate::FrameCamera::default()));
        entities.apply(Update::MatrixModelPoseSame { body: 1, position: glam::DVec3::new(1.0, 0.0, 0.0), root: Mat4::IDENTITY });
        entities.apply(Update::FrameEnd);
        assert_eq!(entities.frame.len(), 1);
        let moved = Mat4::from_cols_array(&entities.frame[0].modelview);
        assert!((moved.w_axis.x.abs() - 1.0).abs() < 1e-5,
            "the draw cache key must include the pose position: {moved:?}");
    }

    #[test]
    fn pose_same_during_frame_does_not_rewrite_the_earlier_queued_pose() {
        use crate::entity_models::{Instance, Material, Model, Part, Transform, NO_PARENT};
        let mut entities = Entities::default();
        entities.apply(Update::EntityModel(Model::new(3, vec![Part { mesh: 7, parent: NO_PARENT, bind: Transform::default() }]).unwrap()));
        let pose = |x| Instance {
            model: 3, entity: 42, position: glam::DVec3::new(x, 0.0, 0.0),
            material: Material::default(), parts: std::sync::Arc::new(vec![Transform::default()]),
        };
        entities.apply(Update::FrameBegin(crate::FrameCamera::default()));
        entities.apply(Update::MatrixModelPose(1, pose(0.0), Mat4::IDENTITY));
        entities.apply(Update::MatrixModelPoseSame { body: 1, position: glam::DVec3::new(1.0, 0.0, 0.0), root: Mat4::IDENTITY });
        entities.apply(Update::FrameEnd);
        assert_eq!(entities.frame.len(), 2);
        let first = Mat4::from_cols_array(&entities.frame[0].modelview);
        let second = Mat4::from_cols_array(&entities.frame[1].modelview);
        assert!(first.w_axis.x.abs() < 1e-5, "first queued pose keeps its original position: {first:?}");
        assert!((second.w_axis.x.abs() - 1.0).abs() < 1e-5, "SAME emits the updated position: {second:?}");
    }

    #[test]
    fn overwritten_pose_bodies_in_one_frame_keep_their_own_node_matrices() {
        use crate::entity_models::{Instance, Material, Model, Part, Transform, NO_PARENT};
        let mut entities = Entities::default();
        entities.apply(Update::EntityModel(Model::new(3, vec![Part { mesh: 7, parent: NO_PARENT, bind: Transform::default() }]).unwrap()));
        let pose = |x| Instance {
            model: 3, entity: 42, position: DVec3::ZERO, material: Material::default(),
            parts: std::sync::Arc::new(vec![Transform { translation: glam::Vec3::new(x, 0.0, 0.0), ..Transform::default() }]),
        };
        entities.apply(Update::FrameBegin(crate::FrameCamera::default()));
        entities.apply(Update::MatrixModelPose(1, pose(1.0), Mat4::IDENTITY));
        entities.apply(Update::MatrixModelPose(1, pose(2.0), Mat4::IDENTITY));
        entities.apply(Update::FrameEnd);
        assert_eq!(entities.frame.len(), 2);
        let first = Mat4::from_cols_array(&entities.frame[0].modelview);
        let second = Mat4::from_cols_array(&entities.frame[1].modelview);
        assert!((first.w_axis.x.abs() - 1.0).abs() < 1e-5, "first pose must not use the replacement body's cache: {first:?}");
        assert!((second.w_axis.x.abs() - 2.0).abs() < 1e-5, "second pose uses its own node matrix: {second:?}");
    }

    #[test]
    fn first_person_poses_become_hand_pass_calls() {
        use crate::entity_models::{Instance, Material, Model, Part, Transform, NO_PARENT};
        let mut entities = Entities::default();
        entities.apply(Update::FrameBegin(crate::FrameCamera::default()));
        entities.apply(Update::EntityModel(Model::new(3, vec![Part { mesh: 7, parent: NO_PARENT, bind: Transform::default() }]).unwrap()));
        entities.apply(Update::FirstPerson(crate::first_person::Hand {
            slot: 0, kind: crate::first_person::KIND_ITEM, right: true, swing: 0.0, equip: 0.0, using: 0,
            use_ticks: 0.0, max_use: 0.0, fov: 70.0, base: Mat4::IDENTITY,
        }));
        entities.apply(Update::MatrixModelPose(1, Instance {
            model: 3, entity: crate::first_person::HAND_ENTITY[0], position: DVec3::ZERO,
            material: Material::default(), parts: std::sync::Arc::new(vec![Transform::default()]),
        }, Mat4::IDENTITY));
        entities.apply(Update::FrameEnd);
        let hand: Vec<_> = entities.frame.iter().filter(|c| c.state.flags & crate::entity_state::HAND != 0).collect();
        assert_eq!(hand.len(), 1);
        assert_eq!(entities.hand_fov, 70.0);
        let expected = crate::first_person::Hand {
            slot: 0, kind: crate::first_person::KIND_ITEM, right: true, swing: 0.0, equip: 0.0, using: 0,
            use_ticks: 0.0, max_use: 0.0, fov: 70.0, base: Mat4::IDENTITY,
        }.matrix();
        assert!(Mat4::from_cols_array(&hand[0].modelview).abs_diff_eq(expected, 1e-5));
    }

    #[test]
    fn effects_are_ordered_atomic_and_cleared_when_removed_or_reset() {
        let mut entities = Entities::default();
        let fire = crate::entity_fire::Fire {
            entity: 42, position: DVec3::ZERO, width: 0.9, height: 0.9,
            bottom_offset: 0.0, view_yaw: 0.0, lightmap: [240.0; 2],
        };
        entities.apply(Update::FrameBegin(crate::FrameCamera::default()));
        entities.apply(entity_call(4));
        entities.apply(Update::EntityFire(fire));
        entities.apply(entity_call(9));
        assert!(entities.frame.is_empty());
        entities.apply(Update::FrameEnd);
        assert_eq!(entities.frame.len(), 4);
        assert_eq!(entities.frame[0].list, 4);
        assert!(crate::entity_fire::is_mesh(entities.frame[1].list));
        assert!(crate::entity_fire::is_mesh(entities.frame[2].list));
        assert_eq!(entities.frame[3].list, 9);
        entities.apply(Update::FrameBegin(crate::FrameCamera::default()));
        entities.apply(entity_call(4));
        assert_eq!(entities.frame.len(), 4);
        entities.apply(Update::FrameEnd);
        assert_eq!(entities.frame.len(), 1);
        entities.apply(Update::FrameBegin(crate::FrameCamera::default()));
        entities.apply(Update::EntityFire(fire));
        entities.apply(Update::Reset);
        assert!(entities.frame.is_empty() && entities.pending.is_empty());
    }

    fn entity_call(list: u32) -> Update {
        Update::ListCall(crate::ListCall {
            list, texture: 0, modelview: Mat4::IDENTITY.to_cols_array(),
            color: [1.0; 4], lightmap: [240.0; 2],
            ..Default::default()
        })
    }

    #[test]
    fn samplers_are_captured_per_draw_without_replacing_pixels() {
        let mut entities = Entities::default();
        entities.apply(Update::FrameBegin(crate::FrameCamera::default()));
        entities.apply(Update::EntityTexture(7, crate::entity_textures::Texture::new(1, 1, 0).unwrap()));
        entities.apply(Update::EntityTextureData(7, 0, vec![255; 4]));
        for sampler in [0, 3] {
            entities.apply(Update::ListCall(crate::ListCall {
                list: 1, texture: 7, sampler, ..Default::default()
            }));
        }
        entities.apply(Update::FrameEnd);
        assert_eq!(entities.frame.iter().map(|call| call.sampler).collect::<Vec<_>>(), [0, 3]);
        assert_eq!(entities.textures.ready.len(), 1);
    }

    #[test]
    fn matrix_model_frames_and_resource_lifetimes_reset_together() {
        let mut entities = Entities::default();
        entities.apply(Update::EntityModel(crate::entity_models::Model::new(1, (0..6).map(|i| crate::entity_models::Part {
            mesh: i + 1, parent: crate::entity_models::NO_PARENT, bind: Default::default(),
        }).collect()).unwrap()));
        entities.apply(Update::FrameBegin(crate::FrameCamera::default()));
        entities.apply(Update::MatrixModelPose(1, crate::entity_models::Instance {
            model: 1, entity: 42, position: DVec3::new(0.0, 0.0, 3.0),
            material: crate::entity_models::Material::default(), parts: std::sync::Arc::new(vec![Default::default(); 6]),
        }, Mat4::IDENTITY));
        assert!(entities.frame.is_empty());
        entities.apply(Update::FrameEnd);
        assert_eq!(entities.frame.len(), 6);
        entities.apply(Update::Reset);
        assert!(entities.models.is_empty());
        assert!(entities.pending_models.is_empty());
        assert!(entities.frame.is_empty());
    }

    fn entity_quad(id: u32) -> Update {
        Update::GlList(crate::GlList {
            id, mode: 7, vertices: 4, stride: 12,
            elements: vec![crate::GlElement { usage: 0, ty: 0, count: 3, offset: 0 }],
            bytes: vec![0; 48],
        })
    }

    #[test]
    fn entity_frame_publishes_at_end_with_its_camera_not_at_next_begin() {
        let mut entities = Entities::default();
        let camera = crate::FrameCamera::from_angles(DVec3::splat(30_000_000.25), 35.0, -20.0);
        entities.apply(Update::FrameBegin(camera));
        entities.apply(entity_call(1));
        assert!(entities.frame.is_empty());
        entities.apply(entity_call(2));
        entities.apply(Update::FrameEnd);
        assert_eq!(entities.frame.iter().map(|call| call.list).collect::<Vec<_>>(), [1, 2]);
        assert_eq!(entities.camera.eye, camera.eye);
        assert_eq!(entities.camera.yaw, camera.yaw);
        assert_eq!(entities.camera.pitch, camera.pitch);

        entities.apply(Update::FrameBegin(crate::FrameCamera::default()));
        assert_eq!(entities.frame.len(), 2);
        entities.apply(Update::FrameEnd);
        assert!(entities.frame.is_empty());
    }

    #[test]
    fn incomplete_frames_do_not_replace_the_displayed_frame() {
        let mut entities = Entities::default();
        entities.apply(entity_call(99));
        entities.apply(Update::FrameEnd);
        assert!(entities.frame.is_empty());
        entities.apply(Update::FrameBegin(crate::FrameCamera::default()));
        entities.apply(entity_call(1));
        entities.apply(Update::FrameEnd);
        entities.apply(Update::FrameBegin(crate::FrameCamera::default()));
        entities.apply(entity_call(2));
        entities.apply(Update::FrameBegin(crate::FrameCamera::default()));
        assert_eq!(entities.frame[0].list, 1);
        entities.apply(entity_call(3));
        entities.apply(Update::FrameEnd);
        assert_eq!(entities.frame.len(), 1);
        assert_eq!(entities.frame[0].list, 3);
    }

    #[test]
    fn entity_lists_accumulate_and_recompile_atomically() {
        let mut entities = Entities::default();
        entities.apply(Update::FrameBegin(crate::FrameCamera::default()));
        entities.apply(Update::GlListReset(7));
        for _ in 0..12 {
            entities.apply(entity_quad(7));
        }
        assert!(!entities.lists.contains_key(&7));
        entities.apply(Update::FrameEnd);
        assert_eq!(entities.lists[&7].len(), 12);
        assert!(entities.dirty_lists.remove(&7));

        entities.apply(Update::FrameBegin(crate::FrameCamera::default()));
        entities.apply(Update::GlListReset(7));
        entities.apply(entity_quad(7));
        assert_eq!(entities.lists[&7].len(), 12);
        assert!(!entities.dirty_lists.contains(&7));
        entities.apply(Update::FrameEnd);
        assert_eq!(entities.lists[&7].len(), 1);
        assert!(entities.dirty_lists.contains(&7));

        entities.apply(Update::GlListReset(7));
        entities.apply(Update::FrameBegin(crate::FrameCamera::default()));
        entities.apply(Update::FrameEnd);
        assert!(!entities.lists.contains_key(&7));
    }

    #[test]
    fn world_reset_discards_displayed_and_inflight_entities() {
        let mut entities = Entities::default();
        entities.apply(Update::FrameBegin(crate::FrameCamera::default()));
        entities.apply(entity_quad(7));
        entities.apply(entity_call(7));
        entities.apply(Update::EntityTexture(7, crate::entity_textures::Texture::new(1, 1, 0).unwrap()));
        entities.apply(Update::EntityTextureData(7, 0, vec![255; 4]));
        entities.apply(Update::FrameEnd);
        assert!(entities.textures.ready.contains_key(&7));
        entities.apply(Update::FrameBegin(crate::FrameCamera::default()));
        entities.apply(entity_quad(8));
        entities.apply(entity_call(8));
        entities.apply(Update::EntityTexture(8, crate::entity_textures::Texture::new(1, 1, 0).unwrap()));
        assert!(matches!(entities.apply(Update::Reset), Some(Update::Reset)));
        entities.apply(Update::FrameEnd);
        assert!(entities.frame.is_empty());
        assert!(entities.pending.is_empty());
        assert!(entities.lists.is_empty());
        assert!(entities.pending_lists.is_empty());
        assert!(entities.pending_camera.is_none());
        assert!(entities.textures.ready.is_empty());
        assert!(entities.textures.append(8, 0, &[255; 4]).is_err());
    }

    #[test]
    fn entity_textures_publish_with_their_frame_across_feed_records() {
        let mut entities = Entities::default();
        let mut payload = Vec::new();
        for value in [1u32, 0, 0] {
            payload.extend(value.to_le_bytes());
        }
        payload.extend([0; 24]);
        for value in crate::camera::view_rotation(0.0, 0.0).to_cols_array() {
            payload.extend(value.to_le_bytes());
        }
        let mut first = framed(protocol::TAG_FRAME, &payload);
        first.extend(framed_words(protocol::TAG_ENTITY_TEXTURE, &[7, 1, 1, 0]));
        let mut data = vec![7u32, 0, 2].into_iter().flat_map(u32::to_le_bytes).collect::<Vec<u8>>();
        data.extend([255, 128]);
        first.extend(framed(protocol::TAG_ENTITY_TEXTURE_DATA, &data));
        for update in protocol::decode(&first).unwrap() {
            entities.apply(update);
        }
        assert!(entities.textures.ready.is_empty());
        let mut data = vec![7u32, 2, 2].into_iter().flat_map(u32::to_le_bytes).collect::<Vec<u8>>();
        data.extend([64, 0]);
        let mut second = framed(protocol::TAG_ENTITY_TEXTURE_DATA, &data);
        second.extend(framed(protocol::TAG_FRAME_END, &[]));
        for update in protocol::decode(&second).unwrap() {
            entities.apply(update);
        }
        assert_eq!(entities.textures.ready[&7].rgba, [255, 128, 64, 0]);
    }

    fn approx(a: Vec3, b: Vec3) -> bool {
        (a - b).length() < 1e-5
    }

    #[test]
    fn minecraft_angles() {
        assert!(approx(forward(0.0, 0.0), Vec3::Z));
        assert!(approx(forward(90.0, 0.0), -Vec3::X));
        assert!(approx(forward(180.0, 0.0), -Vec3::Z));
        assert!(approx(forward(0.0, 90.0), -Vec3::Y));
    }

    #[test]
    fn frustum_keeps_ahead_and_drops_behind() {
        let camera = Camera {
            pos: glam::DVec3::ZERO,
            yaw: 0.0,
            pitch: 0.0,
            fov: 70.0,
            view_distance: 128.0,
            ..Camera::default()
        };
        let planes = frustum_planes(&view_projection(&camera, 16.0 / 9.0));
        assert!(sphere_visible(&planes, Vec3::new(0.0, 0.0, 50.0)));
        assert!(!sphere_visible(&planes, Vec3::new(0.0, 0.0, -50.0)));
        assert!(!sphere_visible(&planes, Vec3::new(200.0, 0.0, 10.0)));
    }

    #[test]
    fn captured_entities_stay_world_fixed_across_f5_and_camera_effects() {
        let origin = DVec3::splat(30_000_000.25);
        let position = origin + DVec3::new(2.0, 0.0, 3.0);
        let model = Mat4::from_rotation_y(0.7) * Mat4::from_scale(Vec3::new(-1.0, -1.0, 1.0));
        for distance in [0.05, -4.0, 4.0, -0.5, 0.5] {
            let captured = crate::FrameCamera {
                eye: origin + DVec3::new(0.0, 1.62, distance),
                view: crate::camera::view_rotation(if distance > 0.05 { 180.0 } else { 0.0 }, 15.0),
                ..Default::default()
            };
            let recorded = captured.view * Mat4::from_translation((position - captured.eye).as_vec3()) * model;
            let camera = Camera {
                pos: origin + DVec3::new(-1.0, 2.0, -0.7),
                view: Mat4::from_rotation_z(0.13) * Mat4::from_scale(Vec3::new(0.9, 1.0, 1.0))
                    * crate::camera::view_rotation(37.0, -20.0),
                ..Default::default()
            };
            let rebased = projection_matrix(&camera, 1.0) * camera_rebase(&camera, &captured) * recorded;
            let native = view_projection(&camera, 1.0) * Mat4::from_translation((position - camera.pos).as_vec3()) * model;
            for (a, b) in rebased.to_cols_array().into_iter().zip(native.to_cols_array()) {
                assert!((a - b).abs() < 2e-5, "captured entity moved relative to the terrain: {a} != {b}");
            }
        }
    }

    #[test]
    fn point_ahead_projects_inside_clip_space_with_reverse_depth() {
        let camera = Camera {
            pos: glam::DVec3::ZERO,
            yaw: 0.0,
            pitch: 0.0,
            fov: 70.0,
            view_distance: 128.0,
            ..Camera::default()
        };
        let m = view_projection(&camera, 1.0);
        let near = m.project_point3(Vec3::new(0.0, 0.0, 1.0));
        let far = m.project_point3(Vec3::new(0.0, 0.0, 100.0));
        assert!(near.x.abs() < 1e-5 && near.y.abs() < 1e-5);
        assert!(near.z > far.z && far.z > 0.0, "reverse-Z: nearer is larger");
    }

    #[test]
    fn occlusion_camera_checks_transform_and_boundary() {
        let camera = Camera {
            pos: DVec3::new(8.5, 64.5, 8.5), view: Mat4::IDENTITY, ..Camera::default()
        };
        let (eye, min, max) = occlusion_camera(&camera, 16.0 / 9.0).unwrap();
        assert_eq!(eye, camera.pos);
        assert!(min.x < eye.x && max.x > eye.x && min.y < eye.y && max.y > eye.y);
        // Bob/translation in the view matrix moves the effective eye, not pos.
        let mut bob = camera;
        bob.view = Mat4::from_translation(Vec3::new(0.5, 0.0, 0.0));
        let (eye2, ..) = occlusion_camera(&bob, 16.0 / 9.0).unwrap();
        assert!((eye2 - (camera.pos - DVec3::new(0.5, 0.0, 0.0))).length() < 1e-9);
        // Non-affine (projective last row) and singular views fail.
        let mut bad = camera;
        bad.view = Mat4::from_cols(Vec4::X, Vec4::Y, Vec4::Z, Vec4::new(0.0, 0.0, 1.0, 0.0));
        assert!(occlusion_camera(&bad, 16.0 / 9.0).is_none());
        bad.view = Mat4::from_cols(Vec4::X, Vec4::Y, Vec4::ZERO, Vec4::W);
        assert!(occlusion_camera(&bad, 16.0 / 9.0).is_none());
        // Eye on a section boundary is ambiguous: fail open.
        let mut edge = camera;
        edge.pos.x = 16.0;
        assert!(occlusion_camera(&edge, 16.0 / 9.0).is_none());
        edge.pos.x = 15.9;
        assert!(occlusion_camera(&edge, 16.0 / 9.0).is_some());
        // Reflected views (negative determinant) reverse winding: fail open.
        let mut refl = camera;
        refl.view = Mat4::from_scale(Vec3::new(-1.0, 1.0, 1.0));
        assert!(occlusion_camera(&refl, 16.0 / 9.0).is_none());
        let mut badfov = camera;
        badfov.fov = f32::NAN;
        assert!(occlusion_camera(&badfov, 16.0 / 9.0).is_none());
        badfov.fov = 181.0;
        assert!(occlusion_camera(&badfov, 16.0 / 9.0).is_none());
        assert!(occlusion_camera(&camera, f32::NAN).is_none());
        assert!(occlusion_camera(&camera, -1.0).is_none());
    }

    #[test]
    fn prepare_culled_filters_both_layers_and_rebuilds() {
        let mut vis = Visibility::default();
        let camera = Camera { pos: DVec3::new(8.5, 8.5, 8.5), view: Mat4::IDENTITY, view_distance: 200.0, ..Camera::default() };
        let view = TerrainView {
            eye: camera.pos,
            projection: view_projection(&camera, 1.0),
            distance: camera.view_distance,
            sorted: true,
        };
        let near = IVec3::new(0, 0, 0);
        let far = IVec3::new(0, 0, -2);
        assert!(vis.prepare_culled(view, [(far, true, true), (near, true, true)].into_iter(), true, |p| p == near));
        assert_eq!(vis.opaque.len(), 1, "culled opaque section dropped");
        assert_eq!(vis.translucent.len(), 1, "culled translucent section dropped");
        assert_eq!((vis.opaque[0].1, vis.translucent[0].1), (near, near));
        assert_eq!(vis.culled, (1, 1));
        assert!(!vis.prepare_culled(view, [(near, true, true), (far, true, true)].into_iter(), true, |_| false), "same view is a hit");
        vis.invalidate();
        assert!(vis.prepare_culled(view, [(far, true, true), (near, true, true)].into_iter(), true, |_| true),
            "changed visibility must rebuild batch membership");
        assert_eq!(vis.opaque.len(), 2);
        assert_eq!(vis.opaque.iter().map(|(_, p, _)| *p).collect::<Vec<_>>(), [near, far]);
        assert_eq!(vis.translucent.iter().map(|(_, p, _)| *p).collect::<Vec<_>>(), [far, near]);
        assert_eq!(vis.culled, (0, 0));
    }

    #[test]
    fn reset_clears_preempted_stale_meshes() {
        // A section emptied (or meshed empty) before reset must not leave a GPU
        // mesh or occlusion record behind when the whole world resets.
        for tag in [protocol::TAG_RESET, protocol::TAG_UNLOAD_WORLD] {
            let mut app = App::default();
            let pos = IVec3::new(0, 0, -5);
            app.world.apply(Update::Section(pos, crate::world::Blocks::Uniform(1)), &mut app.dirty, &mut Vec::new());
            app.meshes.insert(pos, GpuMesh { opaque: None, translucent: None, pending: None });
            app.world.apply(Update::Section(pos, crate::world::Blocks::Uniform(0)), &mut app.dirty, &mut Vec::new());
            assert!(!app.world.contains(pos) && app.meshes.contains_key(&pos));
            app.feed_records(&framed(tag, &[]));
            assert!(app.meshes.is_empty(), "reset/unload must sweep meshes emptied before it arrived");
            assert!(app.dirty.is_empty());
        }
    }

    /// Real-world section occlusion: actual mesh data and occlusion
    /// metadata rendered through the real terrain shader, comparing the
    /// occlusion-filtered draw list against the unculled reference at every
    /// phase. Each phase is submitted before the next phase writes uniforms;
    /// CPU readback waits until all phases are submitted.
    #[test]
    #[ignore = "requires a GPU adapter"]
    fn gpu_section_occlusion_matches_unculled() {
        use crate::world::{Blocks, StateInfo, flags};
        let instance = wgpu::Instance::new(wgpu::InstanceDescriptor {
            backends: crate::test_backends(), ..wgpu::InstanceDescriptor::new_without_display_handle()
        });
        let adapter = pollster::block_on(instance.request_adapter(&Default::default())).unwrap();
        let (device, queue) = pollster::block_on(adapter.request_device(&wgpu::DeviceDescriptor {
            required_features: wgpu::Features::IMMEDIATES,
            required_limits: wgpu::Limits { max_immediate_size: 16, ..Default::default() },
            ..Default::default()
        })).unwrap();
        let layout = terrain_bind_layout(&device);
        let atlas_px = device.create_texture(&wgpu::TextureDescriptor {
            label: None, size: wgpu::Extent3d { width: 1, height: 1, depth_or_array_layers: 1 },
            mip_level_count: 1, sample_count: 1, dimension: wgpu::TextureDimension::D2,
            format: wgpu::TextureFormat::Rgba8Unorm, usage: wgpu::TextureUsages::TEXTURE_BINDING | wgpu::TextureUsages::COPY_DST, view_formats: &[],
        });
        // Solid layer ignores texture alpha; the translucent blend still uses it.
        queue.write_texture(atlas_px.as_image_copy(), &[255, 255, 255, 96], wgpu::TexelCopyBufferLayout {
            offset: 0, bytes_per_row: Some(4), rows_per_image: Some(1),
        }, atlas_px.size());
        let light_px = device.create_texture(&wgpu::TextureDescriptor {
            label: None, size: wgpu::Extent3d { width: 16, height: 16, depth_or_array_layers: 1 },
            mip_level_count: 1, sample_count: 1, dimension: wgpu::TextureDimension::D2,
            format: wgpu::TextureFormat::Rgba8Unorm, usage: wgpu::TextureUsages::TEXTURE_BINDING | wgpu::TextureUsages::COPY_DST, view_formats: &[],
        });
        queue.write_texture(light_px.as_image_copy(), &[255u8; 16 * 16 * 4], wgpu::TexelCopyBufferLayout {
            offset: 0, bytes_per_row: Some(64), rows_per_image: Some(16),
        }, light_px.size());
        let atlas_v = atlas_px.create_view(&Default::default());
        let light_v = light_px.create_view(&Default::default());
        let sampler = device.create_sampler(&Default::default());
        let uniform = device.create_buffer(&wgpu::BufferDescriptor {
            label: None, size: size_of::<Globals>() as u64, usage: wgpu::BufferUsages::UNIFORM | wgpu::BufferUsages::COPY_DST, mapped_at_creation: false,
        });
        let layer_samplers: [_; 4] = std::array::from_fn(|_| device.create_sampler(&Default::default()));
        let group = create_bind_group(&device, &layout, &uniform, &atlas_v, &layer_samplers, &light_v, &sampler);
        let shader = device.create_shader_module(wgpu::ShaderModuleDescriptor {
            label: None, source: wgpu::ShaderSource::Wgsl(SHADER.into()),
        });
        let pipeline_layout = device.create_pipeline_layout(&wgpu::PipelineLayoutDescriptor {
            label: None, bind_group_layouts: &[Some(&layout)], immediate_size: 16,
        });
        let make_pipeline = |translucent: bool| device.create_render_pipeline(&wgpu::RenderPipelineDescriptor {
            label: None, layout: Some(&pipeline_layout),
            vertex: wgpu::VertexState {
                module: &shader, entry_point: Some("vs_main"), compilation_options: Default::default(),
                buffers: &[Some(wgpu::VertexBufferLayout {
                    array_stride: size_of::<crate::world::GpuVertex>() as u64, step_mode: wgpu::VertexStepMode::Vertex,
                    attributes: &crate::world::GPU_VERTEX_ATTRIBUTES,
                })],
            },
            primitive: wgpu::PrimitiveState { cull_mode: Some(wgpu::Face::Back), ..Default::default() },
            depth_stencil: Some(wgpu::DepthStencilState {
                format: wgpu::TextureFormat::Depth32Float,
                depth_write_enabled: Some(!translucent),
                depth_compare: Some(wgpu::CompareFunction::GreaterEqual),
                stencil: Default::default(), bias: Default::default(),
            }),
            multisample: Default::default(),
            fragment: Some(wgpu::FragmentState {
                module: &shader, entry_point: Some("fs_main"), compilation_options: Default::default(),
                targets: &[Some(wgpu::ColorTargetState {
                    format: wgpu::TextureFormat::Rgba8Unorm,
                    blend: translucent.then_some(wgpu::BlendState::ALPHA_BLENDING),
                    write_mask: wgpu::ColorWrites::ALL,
                })],
            }),
            multiview_mask: None, cache: None,
        });
        let solid_pipe = make_pipeline(false);
        let blend_pipe = make_pipeline(true);
        let upload = |verts: &[Vertex]| {
            let indices: Vec<u32> = (0..verts.len() as u32 / 4).flat_map(|q| [0, 1, 2, 0, 2, 3].map(|i| q * 4 + i)).collect();
            let v = device.create_buffer_init(&wgpu::util::BufferInitDescriptor {
                label: None, contents: bytemuck::cast_slice(&verts.iter().map(Vertex::packed).collect::<Vec<_>>()), usage: wgpu::BufferUsages::VERTEX,
            });
            let i = device.create_buffer_init(&wgpu::util::BufferInitDescriptor {
                label: None, contents: bytemuck::cast_slice(&indices), usage: wgpu::BufferUsages::INDEX,
            });
            (v, i, indices.len() as u32)
        };
        let mut readbacks: Vec<(String, wgpu::Buffer, wgpu::Buffer)> = Vec::new();
        let render = |camera: &Camera, opaque: &[(f32, IVec3, Vec3)], translucent: &[(f32, IVec3, Vec3)], meshes: &FxHashMap<IVec3, crate::world::Mesh>| {
            let globals = Globals {
                view_proj: view_projection(camera, 1.0).to_cols_array_2d(),
                view: camera.view.to_cols_array_2d(),
                fog: camera.terrain_fog(),
                batch_camera: [0.0; 4],
            lod_bias: [0.0; 4],
            };
            queue.write_buffer(&uniform, 0, bytemuck::bytes_of(&globals));
            let color = device.create_texture(&wgpu::TextureDescriptor {
                label: None, size: wgpu::Extent3d { width: 128, height: 128, depth_or_array_layers: 1 },
                mip_level_count: 1, sample_count: 1, dimension: wgpu::TextureDimension::D2,
                format: wgpu::TextureFormat::Rgba8Unorm,
                usage: wgpu::TextureUsages::RENDER_ATTACHMENT | wgpu::TextureUsages::COPY_SRC, view_formats: &[],
            });
            let depth = device.create_texture(&wgpu::TextureDescriptor {
                label: None, size: color.size(), mip_level_count: 1, sample_count: 1,
                dimension: wgpu::TextureDimension::D2, format: wgpu::TextureFormat::Depth32Float,
                usage: wgpu::TextureUsages::RENDER_ATTACHMENT, view_formats: &[],
            });
            let cv = color.create_view(&Default::default());
            let dv = depth.create_view(&Default::default());
            let mut encoder = device.create_command_encoder(&Default::default());
            {
                let mut pass = encoder.begin_render_pass(&wgpu::RenderPassDescriptor {
                    label: None,
                    color_attachments: &[Some(wgpu::RenderPassColorAttachment {
                        view: &cv, resolve_target: None, depth_slice: None,
                        ops: wgpu::Operations { load: wgpu::LoadOp::Clear(wgpu::Color::BLACK), store: wgpu::StoreOp::Store },
                    })],
                    depth_stencil_attachment: Some(wgpu::RenderPassDepthStencilAttachment {
                        view: &dv,
                        depth_ops: Some(wgpu::Operations { load: wgpu::LoadOp::Clear(0.0), store: wgpu::StoreOp::Store }),
                        stencil_ops: None,
                    }),
                    ..Default::default()
                });
                pass.set_bind_group(0, &group, &[]);
                for (pipe, list, opaque_pass) in [(&solid_pipe, opaque, true), (&blend_pipe, translucent, false)] {
                    pass.set_pipeline(pipe);
                    for (_, pos, offset) in list {
                        let mesh = &meshes[pos];
                        let mut sorted = Vec::new();
                        let verts: &[Vertex] = if opaque_pass {
                            mesh.vertices()
                        } else {
                            sorted.extend_from_slice(mesh.translucent.as_chunks::<4>().0);
                            let distance = |q: &[Vertex; 4]| {
                                let center = q.iter().map(|v| Vec3::from(v.pos)).sum::<Vec3>() / 4.0 + *offset;
                                center.length_squared()
                            };
                            sorted.sort_by(|a, b| distance(b).total_cmp(&distance(a)));
                            sorted.as_flattened()
                        };
                        if verts.is_empty() { continue; }
                        let (vb, ib, n) = upload(verts);
                        pass.set_immediates(0, bytemuck::cast_slice(&[offset.x, offset.y, offset.z, 0.0]));
                        pass.set_vertex_buffer(0, vb.slice(..));
                        pass.set_index_buffer(ib.slice(..), wgpu::IndexFormat::Uint32);
                        pass.draw_indexed(0..n, 0, 0..1);
                    }
                }
            }
            let buffer = device.create_buffer(&wgpu::BufferDescriptor {
                label: None, size: 128 * 128 * 4,
                usage: wgpu::BufferUsages::COPY_DST | wgpu::BufferUsages::MAP_READ, mapped_at_creation: false,
            });
            encoder.copy_texture_to_buffer(color.as_image_copy(),
                wgpu::TexelCopyBufferInfo { buffer: &buffer, layout: wgpu::TexelCopyBufferLayout { offset: 0, bytes_per_row: Some(512), rows_per_image: None } },
                wgpu::Extent3d { width: 128, height: 128, depth_or_array_layers: 1 });
            (encoder, buffer)
        };
        // World: stone wall section, target section with one green cube, air default.
        const STONE: u32 = 1;
        const TARGET: u32 = 2;
        const GLASS: u32 = 3;
        let mut world = World::default();
        let (mut dirty, mut removed) = (FxHashSet::default(), Vec::new());
        let def = |flags: u32, map_color| StateInfo { flags, map_color, tint: u32::MAX, model: String::new(), ..Default::default() };
        world.apply(Update::StateDef(STONE, def(flags::OPAQUE | flags::FULL_CUBE | flags::COLLIDES, 0x707070)), &mut dirty, &mut removed);
        world.apply(Update::StateDef(TARGET, def(flags::OPAQUE | flags::FULL_CUBE | flags::COLLIDES, 0x00FF00)), &mut dirty, &mut removed);
        world.apply(Update::StateDef(GLASS, def(flags::FULL_CUBE | flags::COLLIDES | flags::SELF_CULL | (3 << flags::LAYER_SHIFT), 0)), &mut dirty, &mut removed);
        let wall = IVec3::new(0, 0, -1);
        let target = IVec3::new(0, 0, -2);
        let target2 = IVec3::new(0, 0, -3);
        world.apply(Update::Section(wall, Blocks::Uniform(STONE)), &mut dirty, &mut removed);
        world.apply(Update::Section(target, Blocks::Uniform(0)), &mut dirty, &mut removed);
        world.apply(Update::SetBlock(target * 16 + IVec3::new(8, 8, 8), TARGET), &mut dirty, &mut removed);
        let mut cache = crate::occlusion::Cache::default();
        let mut meshes: FxHashMap<IVec3, crate::world::Mesh> = FxHashMap::default();
        let mut phase = |world: &World, camera: &Camera, target_pos: IVec3, label: &str, expect_culled: bool, expect_safe: bool| {
            meshes.clear();
            for pos in [wall, target, target2] {
                if world.contains(pos) {
                    let mesh = world.mesh(pos);
                    cache.set(pos, mesh.occlusion);
                    meshes.insert(pos, mesh);
                } else {
                    cache.remove(pos);
                }
            }
            // Same gating the frame path uses.
            let eye = cache.can_occlude().then(|| {
                occlusion_camera(camera, 1.0).and_then(|(eye, min, max)| world.occlusion_camera_safe(min, max).then_some(eye))
            }).flatten();
            assert_eq!(eye.is_some(), expect_safe, "{label}: camera safety");
            cache.prepare(eye, camera.view_distance, true, true);
            let view = TerrainView { eye: camera.pos, projection: view_projection(camera, 1.0), distance: camera.view_distance, sorted: true };
            let sections: Vec<(IVec3, bool, bool)> = meshes.iter().map(|(p, m)| (*p, !m.opaque.is_empty(), !m.translucent.is_empty())).collect();
            let mut vis_full = Visibility::default();
            let mut vis_culled = Visibility::default();
            assert!(vis_full.prepare_for(view, sections.iter().copied(), false));
            assert!(vis_culled.prepare_culled(view, sections.iter().copied(), false, |p| cache.visible(p)));
            assert!(vis_full.opaque.iter().any(|(_, p, _)| *p == target_pos),
                "{label}: reference must contain the target");
            let target_drawn = vis_culled.opaque.iter().any(|(_, p, _)| *p == target_pos);
            assert_eq!(target_drawn, !expect_culled, "{label}: target draw-list membership");
            if expect_culled {
                assert!(vis_culled.opaque.len() < vis_full.opaque.len(), "{label}: actual draw reduction");
            }
            if label == "closed" {
                assert!(vis_culled.opaque.iter().any(|(_, p, _)| *p == wall), "wall must still draw");
            }
            if label == "glass" {
                assert!(!vis_culled.translucent.is_empty(), "glass must use the translucent draw path");
            }
            let (e1, b1) = render(camera, &vis_culled.opaque, &vis_culled.translucent, &meshes);
            let (e2, b2) = render(camera, &vis_full.opaque, &vis_full.translucent, &meshes);
            queue.submit([e1.finish(), e2.finish()]);
            readbacks.push((label.into(), b1, b2));
        };
        let camera = |x, y, z, view: Mat4| Camera {
            pos: DVec3::new(x, y, z), yaw: 0.0, pitch: 0.0, fov: 70.0, view_distance: 96.0,
            fog: [0.1, 0.1, 0.15], lightmap_params: crate::lightmap::default_params(),
            sky: Default::default(), view, offset: Vec3::ZERO, world_fog: None, sky_fog: None,
        };
        let front = crate::camera::view_rotation(180.0, 0.0);
        // 1. Closed wall: target culled, wall drawn, culled==full pixels.
        phase(&world, &camera(8.5, 8.5, 8.5, front), target, "closed", true, true);
        // 2. Open a 1x1 tunnel through the wall along z at x8 y8.
        for z in 0..16 {
            world.apply(Update::SetBlock(IVec3::new(8, 8, -16 + z), 0), &mut dirty, &mut removed);
        }
        phase(&world, &camera(8.5, 8.5, 8.5, front), target, "tunnel", false, true);
        // 3. Close the middle tunnel voxel: sealed again.
        world.apply(Update::SetBlock(IVec3::new(8, 8, -8), STONE), &mut dirty, &mut removed);
        phase(&world, &camera(8.5, 8.5, 8.5, front), target, "resealed", true, true);
        // 4. Fill the corridor with translucent glass: target stays visible.
        for z in 0..16 {
            world.apply(Update::SetBlock(IVec3::new(8, 8, -16 + z), GLASS), &mut dirty, &mut removed);
        }
        phase(&world, &camera(8.5, 8.5, 8.5, front), target, "glass", false, true);
        // 5. Restore the solid wall; eye inside the first of two walls fails open.
        world.apply(Update::Section(wall, Blocks::Uniform(STONE)), &mut dirty, &mut removed);
        world.apply(Update::Section(target, Blocks::Uniform(STONE)), &mut dirty, &mut removed);
        world.apply(Update::Section(target2, Blocks::Uniform(0)), &mut dirty, &mut removed);
        world.apply(Update::SetBlock(target2 * 16 + IVec3::new(8, 8, 8), TARGET), &mut dirty, &mut removed);
        phase(&world, &camera(8.5, 8.5, -8.5, front), target2, "inside solid", false, false);
        // 6. Eye remains OUTSIDE the wall, but its front face at z=0 is closer
        // than near=0.05. The near-region guard must catch this independently
        // of inside-solid and section-boundary fallbacks.
        let near = camera(8.5, 8.5, 0.02, front);
        assert!(world.occlusion_camera_safe(near.pos, near.pos), "eye itself is in air");
        assert!(occlusion_camera(&near, 1.0).is_some(), "not an ambiguous section boundary");
        phase(&world, &near, target2, "near clip", false, false);
        // 7. Eye moved around the wall looking back at the target: still visible.
        {
            let dir = (DVec3::new(8.5, 8.5, -39.5) - DVec3::new(80.5, 8.5, 8.5)).normalize();
            let yaw = (-dir.x).atan2(dir.z).to_degrees() as f32;
            let cam = camera(80.5, 8.5, 8.5, crate::camera::view_rotation(yaw, 0.0));
            phase(&world, &cam, target2, "around wall", false, true);
        }
        let read = |buffer: &wgpu::Buffer| {
            let (tx, rx) = std::sync::mpsc::channel();
            buffer.map_async(wgpu::MapMode::Read, .., move |r| tx.send(r).unwrap());
            device.poll(wgpu::PollType::wait_indefinitely()).unwrap();
            rx.recv().unwrap().unwrap();
            buffer.get_mapped_range(..).unwrap().to_vec()
        };
        let mut images: FxHashMap<String, (Vec<u8>, Vec<u8>)> = FxHashMap::default();
        for (label, culled, all) in &readbacks {
            images.insert(label.clone(), (read(culled), read(all)));
        }
        assert_eq!(images.len(), 7, "every phase must actually render and read back both paths");
        for (label, (culled, all)) in &images {
            assert_eq!(culled, all, "{label}: culled and full draws must be byte-identical");
        }
        let nonblack = |b: &[u8]| b.as_chunks::<4>().0.iter().any(|p| p[..3] != [0, 0, 0]);
        let has_green = |b: &[u8]| b.as_chunks::<4>().0.iter().any(|p| p[1] > 80 && p[0] < p[1] / 2);
        assert!(nonblack(&images["closed"].0), "wall draws through the real pipeline");
        assert!(has_green(&images["tunnel"].0), "open tunnel exposes the green target");
        assert!(has_green(&images["glass"].0), "translucent corridor keeps the target visible");
        assert!(has_green(&images["inside solid"].0), "inside-solid fallback preserves visible target");
        assert!(has_green(&images["near clip"].0), "near clipping exposes the target while eye remains in air");
        assert!(has_green(&images["around wall"].0), "camera movement reveals the target around the wall");
        assert_ne!(images["tunnel"].0, images["closed"].0, "hole changes pixels");
    }

    /// Shared fog math through the real terrain shader and the real EntityRenderer:
    /// exact fixed-function cases plus the frame-level fog/projection separation the
    /// entity pose cache relies on. Formula/QUANTIZED checks, not a vanilla screenshot.
    #[test]
    #[ignore = "requires a GPU adapter"]
    fn gpu_fog_matches_fixed_function_cases() {
        let instance = wgpu::Instance::new(wgpu::InstanceDescriptor {
            backends: crate::test_backends(), ..wgpu::InstanceDescriptor::new_without_display_handle()
        });
        let adapter = pollster::block_on(instance.request_adapter(&Default::default())).unwrap();
        let (device, queue) = pollster::block_on(adapter.request_device(&wgpu::DeviceDescriptor {
            required_features: wgpu::Features::IMMEDIATES,
            required_limits: wgpu::Limits { max_immediate_size: 16, ..Default::default() },
            ..Default::default()
        })).unwrap();
        let layout = terrain_bind_layout(&device);
        let white = |w: u32, h: u32| {
            let t = device.create_texture(&wgpu::TextureDescriptor {
                label: None, size: wgpu::Extent3d { width: w, height: h, depth_or_array_layers: 1 },
                mip_level_count: 1, sample_count: 1, dimension: wgpu::TextureDimension::D2,
                format: wgpu::TextureFormat::Rgba8Unorm, usage: wgpu::TextureUsages::TEXTURE_BINDING | wgpu::TextureUsages::COPY_DST, view_formats: &[],
            });
            queue.write_texture(t.as_image_copy(), &vec![255u8; (w * h * 4) as usize], wgpu::TexelCopyBufferLayout {
                offset: 0, bytes_per_row: Some(w * 4), rows_per_image: Some(h),
            }, t.size());
            t
        };
        let atlas_v = white(1, 1).create_view(&Default::default());
        let light_t = white(16, 16);
        let light_v = light_t.create_view(&Default::default());
        let sampler = device.create_sampler(&Default::default());
        let uniform = device.create_buffer(&wgpu::BufferDescriptor {
            label: None, size: size_of::<Globals>() as u64, usage: wgpu::BufferUsages::UNIFORM | wgpu::BufferUsages::COPY_DST, mapped_at_creation: false,
        });
        let layer_samplers: [_; 4] = std::array::from_fn(|_| device.create_sampler(&Default::default()));
        let group = create_bind_group(&device, &layout, &uniform, &atlas_v, &layer_samplers, &light_v, &sampler);
        let shader = device.create_shader_module(wgpu::ShaderModuleDescriptor {
            label: None, source: wgpu::ShaderSource::Wgsl(SHADER.into()),
        });
        let pipeline_layout = device.create_pipeline_layout(&wgpu::PipelineLayoutDescriptor {
            label: None, bind_group_layouts: &[Some(&layout)], immediate_size: 16,
        });
        let terrain = device.create_render_pipeline(&wgpu::RenderPipelineDescriptor {
            label: None, layout: Some(&pipeline_layout),
            vertex: wgpu::VertexState {
                module: &shader, entry_point: Some("vs_main"), compilation_options: Default::default(),
                buffers: &[Some(wgpu::VertexBufferLayout {
                    array_stride: size_of::<crate::world::GpuVertex>() as u64, step_mode: wgpu::VertexStepMode::Vertex,
                    attributes: &crate::world::GPU_VERTEX_ATTRIBUTES,
                })],
            },
            primitive: wgpu::PrimitiveState::default(),
            depth_stencil: Some(wgpu::DepthStencilState {
                format: wgpu::TextureFormat::Depth32Float,
                depth_write_enabled: Some(true),
                depth_compare: Some(wgpu::CompareFunction::GreaterEqual),
                stencil: Default::default(), bias: Default::default(),
            }),
            multisample: Default::default(),
            fragment: Some(wgpu::FragmentState {
                module: &shader, entry_point: Some("fs_main"), compilation_options: Default::default(),
                targets: &[Some(wgpu::ColorTargetState { format: wgpu::TextureFormat::Rgba8Unorm, blend: None, write_mask: wgpu::ColorWrites::ALL })],
            }),
            multiview_mask: None, cache: None,
        });
        // SOURCE = the unlit material colour both pipelines must show without fog.
        const SOURCE: [u8; 3] = [200, 100, 40];
        let fog_rgb = [20.0 / 255.0, 40.0 / 255.0, 200.0 / 255.0];
        let fog = |mode: f32, start: f32, end: f32, density: f32, radial: f32| crate::fog::Fog {
            params: [mode, start, end, density],
            color: [fog_rgb[0], fog_rgb[1], fog_rgb[2], radial],
        };
        // A +/-1 quad at `z` in eye space under fov 90, aspect 1, near 0.05.
        let quad = |z: f32| -> Vec<Vertex> {
            [(-1.0f32, -1.0f32), (1.0, -1.0), (1.0, 1.0), (-1.0, 1.0)].map(|(x, y)| Vertex {
                pos: [x, y, z], uv: [0.0, 0.0], color: [SOURCE[0], SOURCE[1], SOURCE[2], 255], light: [255; 4],
            }).to_vec()
        };
        let upload = |verts: &[Vertex]| {
            let indices: Vec<u32> = [0, 1, 2, 0, 2, 3].to_vec();
            let v = device.create_buffer_init(&wgpu::util::BufferInitDescriptor {
                label: None, contents: bytemuck::cast_slice(&verts.iter().map(Vertex::packed).collect::<Vec<_>>()), usage: wgpu::BufferUsages::VERTEX,
            });
            let i = device.create_buffer_init(&wgpu::util::BufferInitDescriptor {
                label: None, contents: bytemuck::cast_slice(&indices), usage: wgpu::BufferUsages::INDEX,
            });
            (v, i)
        };
        let (v2, i2) = upload(&quad(-2.0));
        let (v3, i3) = upload(&quad(-3.0));
        let projection = rh::proj::directx::perspective_infinite_reverse((90f32).to_radians(), 1.0, 0.05);
        let mut entities = crate::entities::EntityRenderer::new(
            &device, &queue, wgpu::TextureFormat::Rgba8Unorm, wgpu::TextureFormat::Depth32Float, &light_v, &sampler);
        // Same quad as a mode-7 GL list: position + normal, unlit colour from the call.
        let entity_list = |id: u32, z: f32| {
            let mut bytes = Vec::new();
            for (x, y) in [(-1.0f32, -1.0f32), (1.0, -1.0), (1.0, 1.0), (-1.0, 1.0)] {
                for v in [x, y, z, 0.0, 1.0, 0.0] {
                    bytes.extend_from_slice(&v.to_le_bytes());
                }
            }
            crate::GlList {
                id, mode: 7, vertices: 4, stride: 24,
                elements: vec![
                    crate::GlElement { usage: 0, ty: 0, count: 3, offset: 0 },
                    crate::GlElement { usage: 1, ty: 0, count: 3, offset: 12 },
                ],
                bytes,
            }
        };
        let entity_call = |list: u32, fogged: bool| crate::ListCall {
            list, texture: 0,
            modelview: Mat4::IDENTITY.to_cols_array(),
            color: [SOURCE[0] as f32 / 255.0, SOURCE[1] as f32 / 255.0, SOURCE[2] as f32 / 255.0, 1.0],
            lightmap: [240.0; 2],
            state: crate::entity_state::DrawState {
                flags: crate::entity_state::DEPTH_TEST | crate::entity_state::DEPTH_WRITE | crate::entity_state::ALPHA_TEST
                    | if fogged { crate::entity_state::FOG } else { 0 },
                ..Default::default()
            },
            ..Default::default()
        };
        let textures = crate::entity_textures::TextureCache::default();
        // Render one case into a fresh 128x128 target and return its centre pixel.
        // Each phase submits before the next case writes uniforms; all CPU waits happen
        // inside `read_center` only after this case's own submit.
        let read_center = |pass_fn: &mut dyn FnMut(&mut wgpu::RenderPass)| -> [u8; 4] {
            let color = device.create_texture(&wgpu::TextureDescriptor {
                label: None, size: wgpu::Extent3d { width: 128, height: 128, depth_or_array_layers: 1 },
                mip_level_count: 1, sample_count: 1, dimension: wgpu::TextureDimension::D2,
                format: wgpu::TextureFormat::Rgba8Unorm, usage: wgpu::TextureUsages::RENDER_ATTACHMENT | wgpu::TextureUsages::COPY_SRC, view_formats: &[],
            });
            let depth = device.create_texture(&wgpu::TextureDescriptor {
                label: None, size: color.size(), mip_level_count: 1, sample_count: 1,
                dimension: wgpu::TextureDimension::D2, format: wgpu::TextureFormat::Depth32Float,
                usage: wgpu::TextureUsages::RENDER_ATTACHMENT, view_formats: &[],
            });
            let view = color.create_view(&Default::default());
            let dview = depth.create_view(&Default::default());
            let read = device.create_buffer(&wgpu::BufferDescriptor {
                label: None, size: 128 * 4, usage: wgpu::BufferUsages::COPY_DST | wgpu::BufferUsages::MAP_READ, mapped_at_creation: false,
            });
            let mut e = device.create_command_encoder(&Default::default());
            {
                let mut p = e.begin_render_pass(&wgpu::RenderPassDescriptor {
                    label: None,
                    color_attachments: &[Some(wgpu::RenderPassColorAttachment {
                        view: &view, resolve_target: None, depth_slice: None,
                        ops: wgpu::Operations { load: wgpu::LoadOp::Clear(wgpu::Color::BLACK), store: wgpu::StoreOp::Store },
                    })],
                    depth_stencil_attachment: Some(wgpu::RenderPassDepthStencilAttachment {
                        view: &dview,
                        depth_ops: Some(wgpu::Operations { load: wgpu::LoadOp::Clear(0.0), store: wgpu::StoreOp::Store }),
                        stencil_ops: None,
                    }),
                    timestamp_writes: None, occlusion_query_set: None, multiview_mask: None,
                });
                pass_fn(&mut p);
            }
            e.copy_texture_to_buffer(
                wgpu::TexelCopyTextureInfo {
                    texture: &color, mip_level: 0,
                    origin: wgpu::Origin3d { x: 0, y: 64, z: 0 },
                    aspect: wgpu::TextureAspect::All,
                },
                wgpu::TexelCopyBufferInfo {
                    buffer: &read,
                    layout: wgpu::TexelCopyBufferLayout { offset: 0, bytes_per_row: Some(128 * 4), rows_per_image: Some(128) },
                },
                wgpu::Extent3d { width: 128, height: 1, depth_or_array_layers: 1 },
            );
            queue.submit([e.finish()]);
            let (tx, rx) = std::sync::mpsc::channel();
            read.map_async(wgpu::MapMode::Read, .., move |r| tx.send(r).unwrap());
            device.poll(wgpu::PollType::wait_indefinitely()).unwrap();
            rx.recv().unwrap().unwrap();
            let data = read.get_mapped_range(..).unwrap().to_vec();
            read.unmap();
            data.as_chunks::<4>().0[64]
        };
        let cases: Vec<(&str, crate::fog::Fog, [u8; 4])> = vec![
            ("disabled", crate::fog::Fog::disabled(), [SOURCE[0], SOURCE[1], SOURCE[2], 255]),
            ("plane linear 0..4 at distance 2", fog(1.0, 0.0, 4.0, 0.0, 0.0), [110, 70, 120, 255]),
            ("plane EXP d=.5", fog(2.0, 0.0, 0.0, 0.5, 0.0), [86, 62, 141, 255]),
            ("plane EXP2 d=.5", fog(3.0, 0.0, 0.0, 0.5, 0.0), [86, 62, 141, 255]),
            ("radial EXP d=1/sqrt(6)", fog(2.0, 0.0, 0.0, 1.0 / 6f32.sqrt(), 1.0), [86, 62, 141, 255]),
        ];
        for (label, f, expected) in &cases {
            queue.write_buffer(&uniform, 0, bytemuck::bytes_of(&Globals {
                view_proj: projection.to_cols_array_2d(),
                view: Mat4::IDENTITY.to_cols_array_2d(),
                fog: *f,
                batch_camera: [0.0; 4],
                lod_bias: [0.0; 4],
            }));
            let terrain_px = read_center(&mut |p| {
                p.set_pipeline(&terrain);
                p.set_immediates(0, bytemuck::bytes_of(&[0f32; 4]));
                p.set_bind_group(0, &group, &[]);
                p.set_vertex_buffer(0, v2.slice(..));
                p.set_index_buffer(i2.slice(..), wgpu::IndexFormat::Uint32);
                p.draw_indexed(0..6, 0, 0..1);
            });
            entities.set_fog(&queue, projection, *f);
            let call = entity_call(1, true);
            entities.prepare_frame(&device, &queue, &{
                let mut m = FxHashMap::default();
                m.insert(1u32, vec![entity_list(1, -2.0)]);
                m
            }, &[std::rc::Rc::new(call)], &[], crate::entities::FrameKey { snapshot: Some(1), projection , viewport: [128, 1], ..Default::default() }, &textures, None);
            let entity_px = read_center(&mut |p| entities.draw(p));
            assert_eq!(&terrain_px[..3], &expected[..3], "{label}: terrain centre must match fixed-function math");
            assert_eq!(&entity_px[..3], &expected[..3], "{label}: entity centre must match fixed-function math");
        }
        // FOG flag off: the entity ignores the published fog while terrain stays fogged.
        let on_fog = fog(2.0, 0.0, 0.0, 0.5, 0.0);
        queue.write_buffer(&uniform, 0, bytemuck::bytes_of(&Globals {
            view_proj: projection.to_cols_array_2d(), view: Mat4::IDENTITY.to_cols_array_2d(),
            fog: on_fog, batch_camera: [0.0; 4], lod_bias: [0.0; 4],
        }));
        let terrain_px = read_center(&mut |p| {
            p.set_pipeline(&terrain);
            p.set_immediates(0, bytemuck::bytes_of(&[0f32; 4]));
            p.set_bind_group(0, &group, &[]);
            p.set_vertex_buffer(0, v2.slice(..));
            p.set_index_buffer(i2.slice(..), wgpu::IndexFormat::Uint32);
            p.draw_indexed(0..6, 0, 0..1);
        });
        assert_eq!(&terrain_px[..3], &[86, 62, 141], "terrain keeps applying the published fog");
        entities.set_fog(&queue, projection, on_fog);
        // A changed draw state lives in the cached uniforms: a new snapshot identity
        // (the real frame key) forces repreparation, no helper calls needed.
        let call = entity_call(1, false);
        entities.prepare_frame(&device, &queue, &{
            let mut m = FxHashMap::default();
            m.insert(1u32, vec![entity_list(1, -2.0)]);
            m
        }, &[std::rc::Rc::new(call)], &[], crate::entities::FrameKey { snapshot: Some(2), projection , viewport: [128, 1], ..Default::default() }, &textures, None);
        let entity_px = read_center(&mut |p| entities.draw(p));
        assert_eq!(&entity_px[..3], &SOURCE, "FOG flag off draws the unfogged source colour");

        // Pose re-basing: prepare sees projection * translation(0,0,-1) while the fog
        // environment keeps only the frame projection — the fogged distance is the true
        // eye depth (z=-3 for both quads), so both hit the same half blend.
        let rebase = Mat4::from_translation(Vec3::new(0.0, 0.0, -1.0));
        let half_fog = fog(1.0, 0.0, 6.0, 0.0, 0.0);
        queue.write_buffer(&uniform, 0, bytemuck::bytes_of(&Globals {
            view_proj: projection.to_cols_array_2d(), view: Mat4::IDENTITY.to_cols_array_2d(),
            fog: half_fog, batch_camera: [0.0; 4], lod_bias: [0.0; 4],
        }));
        let terrain_px = read_center(&mut |p| {
            p.set_pipeline(&terrain);
            p.set_immediates(0, bytemuck::bytes_of(&[0f32; 4]));
            p.set_bind_group(0, &group, &[]);
            p.set_vertex_buffer(0, v3.slice(..));
            p.set_index_buffer(i3.slice(..), wgpu::IndexFormat::Uint32);
            p.draw_indexed(0..6, 0, 0..1);
        });
        entities.set_fog(&queue, projection, half_fog);
        let call = entity_call(2, true);
        entities.prepare_frame(&device, &queue, &{
            let mut m = FxHashMap::default();
            m.insert(2u32, vec![entity_list(2, -2.0)]);
            m
        }, &[std::rc::Rc::new(call)], &[], crate::entities::FrameKey { snapshot: Some(3), projection, rebase, viewport: [128, 1] }, &textures, None);
        let entity_px = read_center(&mut |p| entities.draw(p));
        assert_eq!(&terrain_px[..3], &[110, 70, 120], "terrain at z=-3 hits the linear midpoint");
        assert_eq!(&entity_px[..3], &[110, 70, 120], "re-based entity fogs by true eye depth");

        // A REAL fog-only change (new env contents, same frame key): the pose cache
        // must reuse prepared draws, and the new fog must still reach the shader.
        entities.set_fog(&queue, projection, fog(2.0, 0.0, 0.0, 1.0 / 3.0, 0.0));
        let reused = entities.prepare_frame(&device, &queue, &{
            let mut m = FxHashMap::default();
            m.insert(2u32, vec![entity_list(2, -2.0)]);
            m
        }, &[std::rc::Rc::new(call)], &[], crate::entities::FrameKey { snapshot: Some(3), projection, rebase, viewport: [128, 1] }, &textures, None);
        assert!(!reused, "identical FrameKey must reuse prepared draws");
        let entity_px = read_center(&mut |p| entities.draw(p));
        assert_eq!(&entity_px[..3], &[86, 62, 141], "changed fog reaches the shader without reprepare");
    }

    /// Per-layer GL sampler states through the real terrain shader, real bind layout and
    /// the real descriptor mapping: each layer follows its own captured parameters.
    #[test]
    #[ignore = "requires a GPU adapter"]
    fn gpu_terrain_sampling_follows_layer_states() {
        let instance = wgpu::Instance::new(wgpu::InstanceDescriptor {
            backends: crate::test_backends(), ..wgpu::InstanceDescriptor::new_without_display_handle()
        });
        let adapter = pollster::block_on(instance.request_adapter(&Default::default())).unwrap();
        let (device, queue) = pollster::block_on(adapter.request_device(&wgpu::DeviceDescriptor {
            required_features: wgpu::Features::IMMEDIATES,
            required_limits: wgpu::Limits { max_immediate_size: 16, ..Default::default() },
            ..Default::default()
        })).unwrap();
        let layout = terrain_bind_layout(&device);
        // 3-level atlas: level 0 red, level 1 green, level 2 blue — LOD selects colour.
        let atlas_px = device.create_texture(&wgpu::TextureDescriptor {
            label: None, size: wgpu::Extent3d { width: 16, height: 16, depth_or_array_layers: 1 },
            mip_level_count: 3, sample_count: 1, dimension: wgpu::TextureDimension::D2,
            format: wgpu::TextureFormat::Rgba8Unorm, usage: wgpu::TextureUsages::TEXTURE_BINDING | wgpu::TextureUsages::COPY_DST, view_formats: &[],
        });
        let write_level = |level: u32, rgba: [u8; 4], w: usize, h: usize| {
            let mut padded = vec![0u8; 256 * h];
            for row in 0..h {
                padded[row * 256..row * 256 + w * 4].copy_from_slice(&rgba.repeat(w));
            }
            queue.write_texture(wgpu::TexelCopyTextureInfo {
                texture: &atlas_px, mip_level: level, origin: wgpu::Origin3d::ZERO, aspect: wgpu::TextureAspect::All,
            }, &padded, wgpu::TexelCopyBufferLayout {
                offset: 0, bytes_per_row: Some(256), rows_per_image: Some(h as u32),
            }, wgpu::Extent3d { width: w as u32, height: h as u32, depth_or_array_layers: 1 });
        };
        write_level(0, [200, 20, 10, 255], 16, 16);
        write_level(1, [10, 180, 20, 255], 8, 8);
        write_level(2, [20, 10, 220, 255], 4, 4);
        let light_px = device.create_texture(&wgpu::TextureDescriptor {
            label: None, size: wgpu::Extent3d { width: 16, height: 16, depth_or_array_layers: 1 },
            mip_level_count: 1, sample_count: 1, dimension: wgpu::TextureDimension::D2,
            format: wgpu::TextureFormat::Rgba8Unorm, usage: wgpu::TextureUsages::TEXTURE_BINDING | wgpu::TextureUsages::COPY_DST, view_formats: &[],
        });
        queue.write_texture(light_px.as_image_copy(), &[255u8; 16 * 16 * 4], wgpu::TexelCopyBufferLayout {
            offset: 0, bytes_per_row: Some(64), rows_per_image: Some(16),
        }, light_px.size());
        let atlas_v = atlas_px.create_view(&Default::default());
        let light_v = light_px.create_view(&Default::default());
        let lightmap_sampler = device.create_sampler(&Default::default());
        let uniform = device.create_buffer(&wgpu::BufferDescriptor {
            label: None, size: size_of::<Globals>() as u64, usage: wgpu::BufferUsages::UNIFORM | wgpu::BufferUsages::COPY_DST, mapped_at_creation: false,
        });
        let shader = device.create_shader_module(wgpu::ShaderModuleDescriptor {
            label: None, source: wgpu::ShaderSource::Wgsl(SHADER.into()),
        });
        let pipeline_layout = device.create_pipeline_layout(&wgpu::PipelineLayoutDescriptor {
            label: None, bind_group_layouts: &[Some(&layout)], immediate_size: 16,
        });
        let pipe = device.create_render_pipeline(&wgpu::RenderPipelineDescriptor {
            label: None, layout: Some(&pipeline_layout),
            vertex: wgpu::VertexState {
                module: &shader, entry_point: Some("vs_main"), compilation_options: Default::default(),
                buffers: &[Some(wgpu::VertexBufferLayout {
                    array_stride: size_of::<crate::world::GpuVertex>() as u64, step_mode: wgpu::VertexStepMode::Vertex,
                    attributes: &crate::world::GPU_VERTEX_ATTRIBUTES,
                })],
            },
            primitive: wgpu::PrimitiveState::default(),
            depth_stencil: None, multisample: Default::default(),
            fragment: Some(wgpu::FragmentState {
                module: &shader, entry_point: Some("fs_main"), compilation_options: Default::default(),
                targets: &[Some(wgpu::ColorTargetState { format: wgpu::TextureFormat::Rgba8Unorm, blend: None, write_mask: wgpu::ColorWrites::ALL })],
            }),
            multiview_mask: None, cache: None,
        });
        // Fullscreen quad, UV 0..1 (the packed vertex range) so the 16x16 level covers
        // 16 px at lambda 0; per-layer alpha codes.
        let quad = |alpha: u8| {
            [(-1.0f32, -1.0f32), (1.0, -1.0), (1.0, 1.0), (-1.0, 1.0)].map(|(x, y)| Vertex {
                pos: [x, y, 0.5], uv: [(x + 1.0) * 0.5, (y + 1.0) * 0.5], color: [255, 255, 255, alpha], light: [255; 4],
            }).to_vec()
        };
        let indices: Vec<u32> = [0, 1, 2, 0, 2, 3].to_vec();
        let ib = device.create_buffer_init(&wgpu::util::BufferInitDescriptor {
            label: None, contents: bytemuck::cast_slice(&indices), usage: wgpu::BufferUsages::INDEX,
        });
        let mk_vb = |a: u8| device.create_buffer_init(&wgpu::util::BufferInitDescriptor {
            label: None, contents: bytemuck::cast_slice(&quad(a).iter().map(Vertex::packed).collect::<Vec<_>>()), usage: wgpu::BufferUsages::VERTEX,
        });
        // One buffer per layer alpha; sampler-only cases never rewrite vertex data.
        let vbs = [mk_vb(0), mk_vb(128), mk_vb(255), mk_vb(64)];
        let layer_vb = |alpha: u8| match alpha { 0 => 0, 128 => 1, 255 => 2, _ => 3 };
        queue.write_buffer(&uniform, 0, bytemuck::bytes_of(&Globals {
            view_proj: Mat4::IDENTITY.to_cols_array_2d(), view: Mat4::IDENTITY.to_cols_array_2d(),
            fog: crate::fog::Fog::disabled(), batch_camera: [0.0; 4], lod_bias: [0.0; 4],
        }));
        let read_center = |group: &wgpu::BindGroup, vb: &wgpu::Buffer| -> [u8; 4] {
            let color = device.create_texture(&wgpu::TextureDescriptor {
                label: None, size: wgpu::Extent3d { width: 16, height: 16, depth_or_array_layers: 1 },
                mip_level_count: 1, sample_count: 1, dimension: wgpu::TextureDimension::D2,
                format: wgpu::TextureFormat::Rgba8Unorm, usage: wgpu::TextureUsages::RENDER_ATTACHMENT | wgpu::TextureUsages::COPY_SRC, view_formats: &[],
            });
            let view = color.create_view(&Default::default());
            let read = device.create_buffer(&wgpu::BufferDescriptor {
                label: None, size: 256, usage: wgpu::BufferUsages::COPY_DST | wgpu::BufferUsages::MAP_READ, mapped_at_creation: false,
            });
            let mut e = device.create_command_encoder(&Default::default());
            {
                let mut p = e.begin_render_pass(&wgpu::RenderPassDescriptor {
                    label: None,
                    color_attachments: &[Some(wgpu::RenderPassColorAttachment {
                        view: &view, resolve_target: None, depth_slice: None,
                        ops: wgpu::Operations { load: wgpu::LoadOp::Clear(wgpu::Color::BLACK), store: wgpu::StoreOp::Store },
                    })],
                    depth_stencil_attachment: None, timestamp_writes: None, occlusion_query_set: None, multiview_mask: None,
                });
                p.set_pipeline(&pipe);
                p.set_immediates(0, bytemuck::bytes_of(&[0f32; 4]));
                p.set_bind_group(0, group, &[]);
                p.set_vertex_buffer(0, vb.slice(..));
                p.set_index_buffer(ib.slice(..), wgpu::IndexFormat::Uint32);
                p.draw_indexed(0..6, 0, 0..1);
            }
            e.copy_texture_to_buffer(
                wgpu::TexelCopyTextureInfo { texture: &color, mip_level: 0, origin: wgpu::Origin3d { x: 0, y: 8, z: 0 }, aspect: wgpu::TextureAspect::All },
                wgpu::TexelCopyBufferInfo { buffer: &read, layout: wgpu::TexelCopyBufferLayout { offset: 0, bytes_per_row: Some(256), rows_per_image: Some(1) } },
                wgpu::Extent3d { width: 16, height: 1, depth_or_array_layers: 1 },
            );
            queue.submit([e.finish()]);
            let (tx, rx) = std::sync::mpsc::channel();
            read.map_async(wgpu::MapMode::Read, .., move |r| tx.send(r).unwrap());
            device.poll(wgpu::PollType::wait_indefinitely()).unwrap();
            rx.recv().unwrap().unwrap();
            let data = read.get_mapped_range(..).unwrap().to_vec();
            read.unmap();
            data.as_chunks::<4>().0[8]
        };
        let mk_group = |states: [crate::terrain_sampling::SamplerState; 4]| {
            let samplers: [_; 4] = std::array::from_fn(|i| device.create_sampler(&states[i].descriptor(2)));
            create_bind_group(&device, &layout, &uniform, &atlas_v, &samplers, &light_v, &lightmap_sampler)
        };
        use crate::terrain_sampling::SamplerState as S;
        let base = S::BASE;
        let lod1 = S { min_filter: 9984, min_lod: 1.0, max_lod: 1.0, max_level: 2, ..base };
        let lod2 = S { min_filter: 9984, min_lod: 2.0, max_lod: 2.0, max_level: 2, ..base };
        let red = [200u8, 20, 10, 255];
        let green = [10u8, 180, 20, 255];
        let blue = [20u8, 10, 220, 255];
        // (label, layer-alpha, samplers, expected centre RGBA)
        let cases: Vec<(&str, u8, [S; 4], [u8; 4])> = vec![
            ("solid base", 0, [base, base, base, base], red),
            ("cutout-mipped lod1", 128, [base, lod1, base, base], green),
            ("cutout base", 255, [base, base, base, base], red),
            ("translucent lod2", 64, [base, base, base, lod2], blue),
            // Sampler-only change, no vertex rewrite: the layer follows the new state.
            ("solid -> lod1", 0, [lod1, base, base, base], green),
            ("cutout-mipped -> base", 128, [base, base, base, base], red),
            ("cutout -> lod2", 255, [base, base, lod2, base], blue),
            ("translucent -> base", 64, [base, base, base, base], red),
            // Mip-linear filtering between lod 1 and 2 — the default vanilla mode.
            ("solid mip-linear lod1.5", 0, [S { min_filter: 9986, min_lod: 1.5, max_lod: 1.5, max_level: 2, ..base }, base, base, base], [15, 95, 120, 255]),
        ];
        for (label, alpha, states, expected) in &cases {
            let group = mk_group(*states);
            let px = read_center(&group, &vbs[layer_vb(*alpha)]);
            assert_eq!(&px, expected, "{label}");
        }
        // LOD bias: bias 1 => effective lod+1 (green); bias 2 => +2 (blue).
        for (bias, expected) in [(1.0f32, green), (2.0, blue)] {
            let s = S { min_filter: 9984, min_lod: 0.0, max_lod: 2.0, max_level: 2, lod_bias: bias, ..base };
            queue.write_buffer(&uniform, 0, bytemuck::bytes_of(&Globals {
                view_proj: Mat4::IDENTITY.to_cols_array_2d(), view: Mat4::IDENTITY.to_cols_array_2d(),
                fog: crate::fog::Fog::disabled(), batch_camera: [0.0; 4],
                lod_bias: [bias, 0.0, 0.0, 0.0],
            }));
            let group = mk_group([s, base, base, base]);
            let px = read_center(&group, &vbs[0]);
            assert_eq!(px, expected, "bias {bias} scales derivatives by 2^bias");
        }
    }
}
