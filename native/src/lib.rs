//! Rust + Vulkan renderer for the Cleanroom mod shim.
//!
//! Development layout (until M6): the game keeps its own GL window untouched, and the
//! renderer draws its view of the world into a separate debug window on its own
//! thread.
//!
//! The FFI surface is deliberately tiny so almost nothing crosses per event:
//! - the camera lives in shared memory ([`camera::CAMERA`]); Java writes it, no calls;
//! - world changes go through one `rv_submit` per tick: a batch of records (see
//!   [`protocol`]) that is only copied here and decoded on the render thread.
//!
//! No panic may unwind into the JVM: every export runs under `guarded`, failures are
//! reported through return codes, and `rv_last_error` exposes the message.

mod assets;
mod atlas;
mod camera;
mod models;
mod noise;
mod protocol;
mod sky;
mod entities;
mod renderer;
mod world;

use std::panic::{AssertUnwindSafe, catch_unwind};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Mutex, MutexGuard};

use glam::{DVec3, IVec3};

/// Any export: a panic was caught.
const ERR_PANIC: i32 = -1;
/// `rv_init`: the render thread could not be spawned.
const ERR_THREAD: i32 = 2;
/// `rv_submit`: the render thread isn't running (window closed or never started).
const ERR_NOT_RUNNING: i32 = 4;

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
    /// Vanilla's lightmap, `0xAARRGGBB`, index `sky * 16 + block`.
    pub lightmap: [u32; 256],
    pub sky: camera::Sky,
}

/// One world-mirror change, applied by the render thread in order.
/// One vertex attribute of a captured GL vertex format (`VertexFormatElement`).
#[derive(Clone, Copy, Debug)]
pub struct GlElement {
    /// EnumUsage ordinal: 0 position, 1 normal, 2 color, 3 uv, 4 matrix, 5 blend weight, 6 padding.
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

#[derive(Clone, Copy, Debug)]
pub struct ListCall {
    pub list: u32,
    pub texture: u32,
    /// GL modelview (column-major), model space to eye space.
    pub modelview: [f32; 16],
    pub color: [f32; 4],
    /// OpenGlHelper.lastBrightnessX/Y (block, sky lightmap coords).
    pub lightmap: [f32; 2],
}

pub enum Update {
    /// Replaces a section; `Blocks::Uniform(0)` clears it.
    Section(IVec3, world::Blocks),
    /// Block coordinates, state id.
    SetBlock(IVec3, u32),
    /// Section position; block light nibbles (2048 bytes) then sky light nibbles (2048 bytes).
    Light(IVec3, Box<[u8; 4096]>),
    /// Section position; (cell, `0xRRGGBB`) real colours for `TINT_CUSTOM` states.
    Tints(IVec3, Vec<(u16, u32)>),
    /// Section position; (cell, state id) pairs replacing stored states with actual ones.
    Overrides(IVec3, Vec<(u16, u32)>),
    UnloadChunk(i32, i32),
    /// Biome id, `[grass, foliage, water]` colours, flags (`BIOME_SWAMP_NOISE`).
    Biome(u32, [u32; 3], u32),
    /// Chunk x, z; biome id per column (`z * 16 + x`).
    ChunkBiomes(i32, i32, Box<[u32; 256]>),
    /// Chunk x, z; (column, `[grass, foliage]`) real colours of position-dependent biomes.
    ColumnColors(i32, i32, Vec<(u8, [u32; 2])>),
    StateDef(u32, world::StateInfo),
    /// Jars/folders to read models and textures from, highest priority first.
    AssetRoots(Vec<String>),
    /// Diagnostic: log the light matrix of the block at these coordinates.
    Probe(IVec3),
    /// A compiled GL display list's geometry (entity model parts).
    GlList(GlList),
    /// Start of a rendered frame's entity draws.
    FrameBegin(u32),
    /// One display-list call with the GL state it ran under.
    ListCall(ListCall),
    Reset,
}

/// Submitted, not yet decoded batches (see [`protocol`]), oldest first.
pub static BATCHES: Mutex<Vec<Vec<u8>>> = Mutex::new(Vec::new());

/// True while the render thread is running; batches are refused otherwise so they can't pile up.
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

pub fn set_error(msg: String) {
    log::error!(target: "rustvulkan", "{msg}");
    *lock(&LAST_ERROR) = msg;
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
        let spawned = std::thread::Builder::new()
            .name("rustvulkan-render".into())
            .spawn(|| {
                if let Err(payload) = catch_unwind(renderer::run) {
                    set_error(format!("render thread panicked: {}", panic_message(&*payload)));
                }
                ALIVE.store(false, Ordering::Release);
                lock(&BATCHES).clear();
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

/// Hands over one batch of world-feed records (see [`protocol`]). Only copies the bytes,
/// so it is short and never calls back into Java (safe for a critical downcall).
/// Returns 0, or `ERR_NOT_RUNNING` once the render thread has stopped.
///
/// # Safety
/// `bytes` must be valid for reading `len` bytes.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn rv_submit(bytes: *const u8, len: usize) -> i32 {
    guarded("rv_submit", || {
        if !ALIVE.load(Ordering::Acquire) {
            return ERR_NOT_RUNNING;
        }
        if bytes.is_null() || len == 0 {
            return 0;
        }
        // SAFETY: the caller guarantees `len` readable bytes.
        let batch = unsafe { std::slice::from_raw_parts(bytes, len) }.to_vec();
        lock(&BATCHES).push(batch);
        0
    })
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
