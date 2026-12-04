//! Rust + Vulkan renderer for the Cleanroom mod shim.
//!
//! Development layout (until M6): the game keeps its own GL window untouched, and the
//! renderer draws its view of the world into a separate debug window on its own
//! thread.
//!
//! The FFI surface is deliberately tiny so almost nothing crosses per event:
//! - the camera lives in shared memory ([`camera::CAMERA`]); Java writes it, no calls;
//! - world changes go through a shared SPSC ring ([`feed`]): Java writes length-framed
//!   records (see [`protocol`]) and publishes a write cursor, the render thread drains
//!   them — no FFI call per tick.
//!
//! No panic may unwind into the JVM: every export runs under `guarded`, failures are
//! reported through return codes, and `rv_last_error` exposes the message.

mod atlas;
mod camera;
mod lightmap;
mod noise;
mod protocol;
mod sky;
mod entities;
mod feed;
mod input;
mod gl_stub;
mod entity_textures;
pub mod gui;
mod gui_renderer;
mod gui_text;
mod gui_particles;
mod gui_rects;
mod entity_state;
mod entity_models;
mod model_bake;
mod entity_fire;
mod entity_shadow;
mod entity_leash;
mod block_damage;
pub mod first_person;
mod entity_text;
mod selection_box;
mod weather;
mod fog;
mod loading;
mod panorama;
mod pipe_cache;
mod renderer;
mod screenshot;
mod performance;
mod post;
mod acquire_profile;
mod gpu_mesh;
mod gpu_timing;
mod terrain_batch;
mod terrain_sampling;
mod terrain_upload;
mod occlusion;
mod world;
mod world_thread;

#[cfg(test)]
pub(crate) fn test_backends() -> wgpu::Backends {
    let backend = match std::env::var("RUSTVULKAN_TEST_BACKEND").as_deref() {
        Err(std::env::VarError::NotPresent) | Ok("vulkan") => wgpu::Backends::VULKAN,
        Ok("dx12") => wgpu::Backends::DX12,
        value => panic!("unsupported RUSTVULKAN_TEST_BACKEND: {value:?}"),
    };
    eprintln!("GPU regression backend: {backend:?}");
    backend
}

use std::panic::{AssertUnwindSafe, catch_unwind};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Mutex, MutexGuard};

use glam::{DVec3, IVec3};

/// Any export: a panic was caught.
const ERR_PANIC: i32 = -1;
/// `rv_init`: the render thread could not be spawned.
const ERR_THREAD: i32 = 2;

/// Camera state as the game sees it this frame. Angles follow Minecraft: degrees, yaw 0
/// faces +Z and grows clockwise, positive pitch looks down.
#[derive(Clone, Copy)]
pub struct Camera {
    pub pos: DVec3,
    pub yaw: f32,
    pub pitch: f32,
    pub fov: f32,
    pub view_distance: f32,
    /// Vanilla's fog / clear colour (raw 0..1 values as GL uses them).
    pub fog: [f32; 3],
    /// Scalars for `lightmap::colors` — sun brightness, flicker, dimension
    /// table and friends; Rust regenerates vanilla's lightmap texels.
    pub lightmap_params: [f32; lightmap::PARAMS],
    pub sky: camera::Sky,
    pub view: glam::Mat4,
    pub offset: glam::Vec3,
    /// Published GL fog snapshot for terrain; `None` until Java captures it.
    pub world_fog: Option<fog::Fog>,
    /// Same for the fogged sky draws.
    pub sky_fog: Option<fog::Fog>,
}

impl Camera {
    /// Terrain/cloud fog: the published snapshot, or vanilla's normal linear fog.
    pub fn terrain_fog(&self) -> fog::Fog {
        self.world_fog.unwrap_or_else(|| fog::Fog::linear(0.75 * self.view_distance, self.view_distance, self.fog))
    }

    /// Sky fog: the published snapshot, or vanilla's setupFog(-1) linear 0..far.
    pub fn sky_fog_state(&self) -> fog::Fog {
        self.sky_fog.unwrap_or_else(|| fog::Fog::linear(0.0, self.view_distance, self.fog))
    }
}

/// One world-mirror change, applied by the render thread in order.
/// One vertex attribute of a captured GL vertex format (`VertexFormatElement`).
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash)]
pub struct GlElement {
    /// `EnumUsage.ordinal() + index * 256`: 0 position, 1 normal, 2 color, 3/259/515 = UV0/1/2, 6 padding.
    pub usage: u32,
    /// EnumType ordinal: 0 float, 1 ubyte, 2 byte, 3 ushort, 4 short, 5 uint, 6 int.
    pub ty: u32,
    pub count: u32,
    pub offset: u32,
}

#[derive(Clone, Debug)]
pub struct GlList {
    pub id: u32,
    /// GL draw mode (7 = quads).
    pub mode: u32,
    pub vertices: u32,
    pub stride: u32,
    pub elements: Vec<GlElement>,
    pub bytes: Vec<u8>,
}

/// The camera a captured entity frame was rendered with (yaw/pitch degrees, eye position, resolved view basis).
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct FrameCamera {
    pub yaw: f32,
    pub pitch: f32,
    pub eye: glam::DVec3,
    pub view: glam::Mat4,
}

impl FrameCamera {
    pub fn from_angles(eye: glam::DVec3, yaw: f32, pitch: f32) -> Self {
        Self { eye, yaw, pitch, view: camera::view_rotation(yaw, pitch) }
    }
}

impl Default for FrameCamera {
    fn default() -> Self {
        Self::from_angles(glam::DVec3::ZERO, 0.0, 0.0)
    }
}

#[derive(Clone, Copy, Debug, Default)]
pub struct ListCall {
    pub list: u32,
    pub texture: u32,
    pub sampler: u32,
    pub state: entity_state::DrawState,
    pub overlay: [f32; 4],
    /// GL modelview (column-major), model space to eye space.
    pub modelview: [f32; 16],
    pub color: [f32; 4],
    /// OpenGlHelper.lastBrightnessX/Y (block, sky lightmap coords).
    pub lightmap: [f32; 2],
    /// GL_TEXTURE matrix on the draw's unit — identity for tag-19 records
    /// (enchant glint/end portal rotate-scale UVs and use tag 41).
    pub tex_matrix: glam::Mat4,
    /// GL scissor box when GL_SCISSOR_TEST was on (tag 41 records only).
    pub scissor: Option<[i32; 4]>,
    /// Front/back stencil state when GL_STENCIL_TEST was on (tag 41): func, ref,
    /// mask, write_mask, fail/zfail/zpass ops, then BACK_* in the same order.
    pub stencil: Option<[u32; 14]>,
}

pub enum Update {
    /// Replaces a section; `Blocks::Uniform(0)` clears it.
    Section(IVec3, world::Blocks),
    /// Block coordinates, state id.
    SetBlock(IVec3, u32),
    /// Section position; block light nibbles (2048 bytes) then sky light nibbles (2048 bytes).
    Light(IVec3, Box<[u8; 4096]>),
    /// Section position; (`cell | tintIndex << 12`, `0xRRGGBB`) real colours for
    /// `TINT_CUSTOM` states — one pair per custom index a state's quads use.
    Tints(IVec3, Vec<(u16, u32)>),
    /// Section position; (cell, `getPackedLightmapCoords`) real packed light for
    /// `LIGHT_CUSTOM` states (`sky << 20 | block << 4` nibbles).
    LightOverrides(IVec3, Vec<(u16, [u32; 7])>),
    /// Section position; (cell, state id) pairs replacing stored states with actual ones.
    Overrides(IVec3, Vec<(u16, u32)>),
    /// Section position; (cell, quads) real geometry of `QUADS_CUSTOM` states —
    /// extended-state models baked per block, replacing the shared def's quads.
    CellQuads(IVec3, Vec<(u16, Vec<world::StateQuad>)>),
    UnloadChunk(i32, i32),
    /// Biome id, `[grass, foliage, water]` colours, flags (`BIOME_SWAMP_NOISE`).
    Biome(u32, [u32; 3], u32),
    /// Chunk x, z; biome id per column (`z * 16 + x`).
    ChunkBiomes(i32, i32, Box<[u32; 256]>),
    /// Chunk x, z; (column, `[grass, foliage]`) real colours of position-dependent biomes.
    ColumnColors(i32, i32, Vec<(u8, [u32; 2])>),
    StateDef(u32, world::StateInfo),
    /// A state defined by model files (tag 68): the renderer bakes the parts
    /// into a `StateDef` before the world mirror sees it.
    StateFile(u32, world::StateFileInfo),
    /// Jars/folders to read models and textures from, highest priority first.
    AssetRoots(Vec<String>),
    /// Smooth lighting (ambient occlusion) enabled/disabled in video settings.
    AmbientOcclusion(bool),
    /// Actual GL sampler state for one terrain layer (0..3) at draw time.
    TerrainSampler(u32, crate::terrain_sampling::SamplerState),
    /// Diagnostic: log the light matrix of the block at these coordinates.
    Probe(IVec3),
    /// A compiled GL display list's geometry (entity model parts).
    GlList(GlList),
    GlListReset(u32),
    EntityTexture(u32, entity_textures::Texture),
    EntityTextureData(u32, u32, Vec<u8>),
    EntityTextureDelete(u32),
    EntityTextureRegion(entity_textures::Region),
    GuiDraw(Box<gui::Draw>),
    /// Repeat the last full `GuiDraw` that referenced this mesh handle.
    GuiDrawSame(u32),
    /// Semantic text draw: the same state block as `GuiDraw` (mesh ignored —
    /// glyph quads expand on-GPU from `FontMetrics`) plus the glyph list.
    GuiText(Box<gui::Draw>, Vec<gui_text::Glyph>),
    /// `FontRenderer` metrics the font vertex shader expands glyph quads against.
    FontMetrics(Box<gui_text::FontMetrics>),
    /// Semantic particle batch: the same state block as `GuiDraw` (mesh
    /// ignored — Rust assigns the mesh it generates) plus the billboard basis
    /// and per-particle records.
    Particles(Box<gui::Draw>, gui_particles::Basis, Vec<gui_particles::Particle>),
    GuiClear(gui::Clear),
    /// Native main-menu panorama: the GUI draw state at `renderSkybox` (mesh
    /// ignored — Rust generates the final quad), the panorama parameters, and
    /// the six face resource locations (`ns:path`).
    GuiPanorama(Box<gui::Draw>, panorama::Params, Vec<String>),
    /// Semantic `Gui` helper run: the caller's draw state (mesh ignored), the
    /// helper kind, and its rectangles.
    GuiRects(Box<gui::Draw>, u32, Vec<gui_rects::Rect>),
    FrameEnd,
    EntityModel(entity_models::Model),
    MatrixModelPose(u32, entity_models::Instance, glam::Mat4),
    EntityFire(entity_fire::Fire),
    /// World-space expanded AABB of the crosshair block's selection box.
    SelectionBox(selection_box::SelectionBox),
    /// One frame of vanilla `renderRainSnow` inputs — per-column class/height/light.
    Weather(weather::Weather),
    ResourceTexture(u32, String),
    /// Blocks-atlas sprite layout (tag 57): Rust stitches the identical atlas
    /// from asset PNGs with per-sprite mip chains — no GL pixel readback.
    AtlasLayout(u32, entity_textures::AtlasLayout),
    /// Pixels for an atlas sprite that has no loadable PNG (by sprite name).
    AtlasSprite(String, atlas::SpriteOverride),
    /// A file Java resolved through the resource manager (tag 30): asset path +
    /// declared byte length. `AssetFileData` records fill it in order.
    AssetFile(String, u32),
    /// Bytes at `offset` of the pending `AssetFile` for `path` (tag 31).
    AssetFileData(String, u32, Vec<u8>),
    /// `u32 handle, w, h` (tag 58): declares the texture handle as a GPU render
    /// target — the FBO's draws replay on it instead of a pixel readback.
    FboTexture { handle: u32, width: u32, height: u32 },
    /// Item model file to bake in Rust (tag 67): the model JSON path plus the
    /// `(tintIndex, mesh)` pairs Java allocated — replaces its quad conversion.
    ModelFile(model_bake::ModelFile),
    /// Opens the FBO lane for a handle (tag 59): GUI-style draw/clear records
    /// that follow target that render target until `FboEnd`.
    FboBegin(u32),
    /// Closes the current FBO lane (tag 60).
    FboEnd,
    /// Start of a rendered frame's entity draws, with the camera its modelviews are relative to.
    FrameBegin(FrameCamera),
    /// One display-list call with the GL state it ran under.
    ListCall(ListCall),
    /// Repeat the last full `ListCall` that referenced this mesh handle.
    ListCallSame(u32),
    /// The last full `ListCall` for this mesh handle with a new modelview.
    ListCallModelview(u32, [f32; 16]),
    /// Entity the following list calls belong to (keys SAME/MV replays).
    CallOwner(u32),
    /// A native entity shadow (tag 55).
    EntityShadow(Box<entity_shadow::Shadow>),
    /// Reuse the latest complete shadow for this entity unchanged (tag 79).
    EntityShadowRepeat(u32),
    /// A native leash (tag 62): resolved attach points — Rust tessellates
    /// `renderLeash`'s two catenary ribbons into an interned mesh.
    EntityLeash(entity_leash::Leash),
    FirstPerson(first_person::Hand),
    /// Retained GUI segment: op 0 begin, 1 end (keep the commands between), 2 replay.
    GuiSegment { op: u32, id: u32 },
    /// A model pose whose body is unchanged since its key last sent it in full.
    MatrixModelPoseSame { body: u32, position: glam::DVec3, root: glam::Mat4 },
    /// A model pose unchanged in body, position and root since its last record.
    MatrixModelPoseRepeat { body: u32 },
    /// A consecutive run of unchanged cached poses, redrawn in order. Batching is
    /// lexical only: it publishes no new cache state, so superseded frames may drop it.
    MatrixModelPoseRepeatBatch(Vec<u32>),
    /// Replacement node transforms whose material is reused from a cached body.
    MatrixModelPoseSharedMaterial {
        base_body: u32,
        body: u32,
        model: u32,
        entity: u32,
        position: glam::DVec3,
        root: glam::Mat4,
        parts: std::sync::Arc<Vec<entity_models::Transform>>,
    },
    /// Replacement material whose node transforms are reused from a cached body.
    MatrixModelPoseSharedParts {
        base_body: u32,
        body: u32,
        model: u32,
        entity: u32,
        position: glam::DVec3,
        root: glam::Mat4,
        material: entity_models::Material,
    },
    /// Sparse node-transform edits whose material, position and root are reused.
    MatrixModelPoseNodeDelta {
        base_body: u32,
        body: u32,
        model: u32,
        entity: u32,
        edits: Vec<entity_models::NodeEdit>,
    },
    /// Sparse position/root edit whose body is unchanged.
    MatrixModelPosePlace { body: u32, edit: entity_models::PlacementEdit },
    /// Sparse node-transform edits plus a sparse position/root edit; only the
    /// material block is reused from the cached base body.
    MatrixModelPoseMovedNodeDelta {
        base_body: u32,
        body: u32,
        model: u32,
        entity: u32,
        placement: entity_models::PlacementEdit,
        edits: Vec<entity_models::NodeEdit>,
    },
    /// A native nameplate (tag 61): one same-material glyph run of a label —
    /// §-segments, unicode pages and the see-through pass arrive as their own
    /// records. Rust expands them against the shared `FontMetrics`.
    Nameplate(Box<entity_text::Nameplate>),
    /// Active vanilla post-effect id (`shaders/post/*.json`), 0 = none.
    PostEffect(u32),
    /// Per-dimension flags: bit 0 = has sky light (missing light data defaults
    /// to open sky vs dark). Emitted with each world reset.
    WorldFlags(u32),
    /// Native dig-crack overlay (tag 69): the frame's damaged blocks —
    /// position, destroy stage and state id; Rust rebuilds the retextured
    /// crack quads from the state defs and atlas layout it owns.
    BlockDamage(Vec<block_damage::Damage>),
    Reset,
    UnloadWorld,
}

/// True while the render thread is running.
pub static ALIVE: AtomicBool = AtomicBool::new(false);
/// Set by `rv_shutdown`; the render thread exits on its next iteration.
pub static SHUTDOWN: AtomicBool = AtomicBool::new(false);
static STARTED: AtomicBool = AtomicBool::new(false);
static LAST_ERROR: Mutex<String> = Mutex::new(String::new());

/// Game stderr is not in latest.log, so native logs (ours + wgpu warnings) go to
/// `logs/rustvulkan.log` under the game directory.
struct FileLogger(Mutex<Option<std::fs::File>>);

impl log::Log for FileLogger {
    fn enabled(&self, m: &log::Metadata) -> bool {
        m.level() <= log::Level::Warn || m.target().starts_with("rustvulkan")
    }

    fn log(&self, r: &log::Record) {
        if !self.enabled(r.metadata()) {
            return;
        }
        let line = format!("[{}] {}: {}\n", r.level(), r.target(), r.args());
        eprint!("{line}");
        if let Some(f) = lock(&self.0).as_mut() {
            use std::io::Write;
            let _ = f.write_all(line.as_bytes());
        }
    }

    fn flush(&self) {}
}

static LOGGER: FileLogger = FileLogger(Mutex::new(None));

fn init_logging() {
    {
        let mut file = lock(&LOGGER.0);
        if file.is_none() {
            *file = std::fs::File::create("logs/rustvulkan.log")
                .or_else(|_| std::fs::File::create("rustvulkan.log"))
                .or_else(|_| std::fs::File::create(std::env::temp_dir().join("rustvulkan.log")))
                .ok();
        }
    }
    if log::set_logger(&LOGGER).is_ok() {
        log::set_max_level(log::LevelFilter::Info);
        std::panic::set_hook(Box::new(|info| {
            log::error!(target: "rustvulkan", "panic: {info}");
        }));
    }
}

pub fn lock<T>(m: &Mutex<T>) -> MutexGuard<'_, T> {
    m.lock().unwrap_or_else(|poisoned| poisoned.into_inner())
}

/// Records and logs an error. A message repeating the previous one is logged
/// at most once every five seconds, with the number of repeats — a failure
/// that recurs every frame must not fill the disk.
pub fn set_error(msg: String) {
    static REPEATS: Mutex<Option<(std::time::Instant, u64)>> = Mutex::new(None);
    let mut last = lock(&LAST_ERROR);
    let mut repeats = lock(&REPEATS);
    let now = std::time::Instant::now();
    match &mut *repeats {
        Some((logged, count)) if *last == msg => {
            *count += 1;
            if now.duration_since(*logged) >= std::time::Duration::from_secs(5) {
                log::error!(target: "rustvulkan", "{msg} (repeated {count} times)");
                *repeats = Some((now, 0));
            }
        }
        _ => {
            log::error!(target: "rustvulkan", "{msg}");
            *repeats = Some((now, 0));
        }
    }
    *last = msg;
}

fn guarded(what: &str, f: impl FnOnce() -> i32) -> i32 {
    match catch_unwind(AssertUnwindSafe(f)) {
        Ok(code) => code,
        Err(payload) => {
            set_error(format!("{what} panicked: {}", panic_message(&*payload)));
            ERR_PANIC
        }
    }
}

fn panic_message(payload: &(dyn std::any::Any + Send)) -> String {
    payload
        .downcast_ref::<&str>()
        .map(|s| s.to_string())
        .or_else(|| payload.downcast_ref::<String>().cloned())
        .unwrap_or_else(|| "unknown panic payload".to_string())
}

/// Starts the render thread and its debug window. Idempotent; returns 0 on success.
#[unsafe(no_mangle)]
pub extern "C" fn rv_init() -> i32 {
    guarded("rv_init", || {
        init_logging();
        if STARTED.swap(true, Ordering::AcqRel) {
            return 0;
        }
        ALIVE.store(true, Ordering::Release);
        feed::publish_abi();
        input::publish_abi();
        let spawned = std::thread::Builder::new()
            .name("rustvulkan-render".into())
            .spawn(|| {
                if let Err(payload) = catch_unwind(renderer::run) {
                    set_error(format!("render thread panicked: {}", panic_message(&*payload)));
                }
                ALIVE.store(false, Ordering::Release);
                log::info!(target: "rustvulkan", "render thread stopped");
            });
        match spawned {
            Ok(_) => 0,
            Err(err) => {
                ALIVE.store(false, Ordering::Release);
                set_error(format!("could not spawn render thread: {err}"));
                ERR_THREAD
            }
        }
    })
}

/// Address of the shared camera block (48 bytes, see [`camera`]). Valid for the life of
/// the process; Java writes it with the seqlock protocol.
#[unsafe(no_mangle)]
pub extern "C" fn rv_camera_block() -> *const camera::SharedCamera {
    &camera::CAMERA
}

/// Address of the shared feed block ([`feed::FeedBlock`]): Java maps it once, writes
/// records into `data`, publishes `write`, and watches `corrupt`/`invalid`. Valid for
/// the life of the process.
#[unsafe(no_mangle)]
pub extern "C" fn rv_feed_block() -> *const feed::FeedBlock {
    feed::block()
}

/// Byte size of the block at [`rv_feed_block`]; Java asserts it matches its layout.
#[unsafe(no_mangle)]
pub extern "C" fn rv_feed_block_size() -> usize {
    size_of::<feed::FeedBlock>()
}

/// Address of the shared input block ([`input::InputBlock`]): Java maps it once,
/// reads input/window state and the event rings, and writes window commands —
/// the reverse direction of the feed block, still with no FFI per event.
/// Valid for the life of the process.
#[unsafe(no_mangle)]
pub extern "C" fn rv_input_block() -> *const input::InputBlock {
    &input::INPUT
}

/// Byte size of the block at [`rv_input_block`]; Java asserts it matches its layout.
#[unsafe(no_mangle)]
pub extern "C" fn rv_input_block_size() -> usize {
    size_of::<input::InputBlock>()
}

/// Address of the shared loading-screen block ([`loading::LoadingBlock`]): Java
/// maps it once and publishes snapshots with a seqlock — no call per update.
/// Valid for the life of the process.
#[unsafe(no_mangle)]
pub extern "C" fn rv_loading_block() -> *const loading::LoadingBlock {
    &loading::LOADING
}

/// Byte size of the block at [`rv_loading_block`]; Java asserts it matches its layout.
#[unsafe(no_mangle)]
pub extern "C" fn rv_loading_block_size() -> usize {
    size_of::<loading::LoadingBlock>()
}

/// Wire/ABI version ([`feed::ABI_VERSION`]); Java refuses to run against a mismatch.
#[unsafe(no_mangle)]
pub extern "C" fn rv_abi_version() -> u64 {
    feed::ABI_VERSION
}

/// Copies the last error message (UTF-8, not NUL-terminated) into `buf`, up to `cap`
/// bytes. Returns the full message length in bytes.
///
/// # Safety
/// `buf` must be null or valid for writing `cap` bytes.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn rv_last_error(buf: *mut u8, cap: usize) -> usize {
    let msg = lock(&LAST_ERROR);
    let bytes = msg.as_bytes();
    if !buf.is_null() {
        let n = bytes.len().min(cap);
        // SAFETY: the caller guarantees `cap` writable bytes.
        unsafe { std::ptr::copy_nonoverlapping(bytes.as_ptr(), buf, n) };
    }
    bytes.len()
}

/// Asks the render thread to close its window and stop.
#[unsafe(no_mangle)]
pub extern "C" fn rv_shutdown() {
    SHUTDOWN.store(true, Ordering::Release);
}
