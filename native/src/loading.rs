//! Rust-owned loading screen: Forge's splash layout drawn natively.
//!
//! Java only reports data — progress bars, memory use, the `splash.properties`
//! look and any pending confirmation prompt — through [`set`]. This module turns
//! that snapshot into the same GUI records a captured Java frame would produce
//! (quads + semantic text) and the render thread applies them like a normal
//! frame, so nothing here touches GL, the splash thread, or the feed ring. It
//! stays active until the first real Java frame arrives ([`finish`]).
//!
//! Transport: no FFI per update. Java maps [`LOADING`] once (`rv_loading_block`)
//! and writes the snapshot with a seqlock (odd `seq` while writing); the render
//! thread polls `seq` from its event loop. Snapshot format (UTF-8, one record per
//! line, tab separated, `\\` and `\n` escaped inside fields): `root`,
//! `cfg key value`, `bar title message step steps`, `mem usedMb totalMb maxMb`,
//! `warn text prompt`.
//!
//! Block layout (must match `NativeRender.LOADING_LAYOUT`):
//! `u32 seq, u32 len, u32 finished, u32 pad, u8 data[BLOCK_DATA]`.

use rustc_hash::{FxHashMap, FxHashSet};
use std::sync::atomic::{AtomicBool, AtomicU8, AtomicU32, Ordering, fence};
use std::sync::{Arc, LazyLock, Mutex};
use std::time::{Duration, Instant};

use crate::atlas::Image;
use crate::entity_state::{BLEND, DrawState};
use crate::entity_textures::Texture;
use crate::gui::{Draw, TEXTURE_ENABLED, TextureStage};
use crate::gui_text::{ELEMENTS, FontMetrics, GLYPH_ASCII, Glyph, vert};
use crate::{FrameCamera, GlList, Update, lock};

/// Mesh/texture handle namespaces, clear of Java's counters, `0x80000000`
/// native reservations and the glyph-mesh base `0xC0000000`.
const MESH_BASE: u32 = 0xD000_0000;
const T_FONT: u32 = 0xB000_0001;
const T_LOGO: u32 = 0xB000_0002;
const T_FORGE: u32 = 0xB000_0003;
const T_DIRT: u32 = 0xB000_0004;

const BAR_WIDTH: i32 = 400;
const BAR_HEIGHT: i32 = 20;
const TEXT_HEIGHT: f32 = 20.0;
const BAR_OFFSET: f32 = 55.0;
const FRAME_INTERVAL: Duration = Duration::from_millis(16);

static SNAPSHOT: LazyLock<Mutex<Snapshot>> = LazyLock::new(Default::default);
static PRESENT: AtomicBool = AtomicBool::new(false);
static FINISHED: AtomicBool = AtomicBool::new(false);
static DIRTY: AtomicBool = AtomicBool::new(false);
/// Last `seq` taken from the block (render thread only).
static SEEN: AtomicU32 = AtomicU32::new(0);

pub const BLOCK_DATA: usize = 64 * 1024;

/// Java→Rust loading-screen block. All fields are atomics, so concurrent access
/// from both sides is well-defined; consistency comes from the seqlock.
#[repr(C)]
pub struct LoadingBlock {
    seq: AtomicU32,
    len: AtomicU32,
    finished: AtomicU32,
    _pad: u32,
    data: [AtomicU8; BLOCK_DATA],
}

pub static LOADING: LoadingBlock = LoadingBlock {
    seq: AtomicU32::new(0),
    len: AtomicU32::new(0),
    finished: AtomicU32::new(0),
    _pad: 0,
    data: [const { AtomicU8::new(0) }; BLOCK_DATA],
};

/// Takes a newly published snapshot, if any. A torn read (Java mid-write) is
/// dropped and picked up on the next poll.
fn poll() {
    if LOADING.finished.load(Ordering::Acquire) != 0 {
        finish();
    }
    let before = LOADING.seq.load(Ordering::Acquire);
    if before & 1 == 1 || before == SEEN.load(Ordering::Relaxed) {
        return;
    }
    let len = (LOADING.len.load(Ordering::Relaxed) as usize).min(BLOCK_DATA);
    let bytes: Vec<u8> = LOADING.data[..len].iter().map(|b| b.load(Ordering::Relaxed)).collect();
    fence(Ordering::Acquire);
    if LOADING.seq.load(Ordering::Relaxed) == before {
        SEEN.store(before, Ordering::Relaxed);
        set(&bytes);
    }
}

#[derive(Clone, Debug, PartialEq)]
struct Config {
    background: u32,
    font: u32,
    bar_border: u32,
    bar: u32,
    bar_background: u32,
    memory_good: u32,
    memory_warn: u32,
    memory_low: u32,
    logo_offset: i32,
    rotate: bool,
    show_memory: bool,
    font_texture: String,
    forge_texture: String,
}

impl Default for Config {
    /// `SplashProgress`' own defaults.
    fn default() -> Self {
        Self {
            background: 0xFFFFFF,
            font: 0x000000,
            bar_border: 0xC0C0C0,
            bar: 0xCB3D35,
            bar_background: 0xFFFFFF,
            memory_good: 0x78CB34,
            memory_warn: 0xE6E84A,
            memory_low: 0xE42F2F,
            logo_offset: 0,
            rotate: false,
            show_memory: true,
            font_texture: "textures/font/ascii.png".into(),
            forge_texture: "fml:textures/gui/forge.png".into(),
        }
    }
}

impl Config {
    fn set(&mut self, key: &str, value: &str) {
        let number = || value.parse::<i64>().ok();
        let color = || number().map(|v| (v & 0xFFFFFF) as u32);
        match key {
            "background" => self.background = color().unwrap_or(self.background),
            "font" => self.font = color().unwrap_or(self.font),
            "barBorder" => self.bar_border = color().unwrap_or(self.bar_border),
            "bar" => self.bar = color().unwrap_or(self.bar),
            "barBackground" => self.bar_background = color().unwrap_or(self.bar_background),
            "memoryGood" => self.memory_good = color().unwrap_or(self.memory_good),
            "memoryWarn" => self.memory_warn = color().unwrap_or(self.memory_warn),
            "memoryLow" => self.memory_low = color().unwrap_or(self.memory_low),
            "logoOffset" => self.logo_offset = number().map_or(self.logo_offset, |v| v as i32),
            "rotate" => self.rotate = value == "1",
            "showMemory" => self.show_memory = value != "0",
            "fontTexture" => self.font_texture = value.to_string(),
            "forgeTexture" => self.forge_texture = value.to_string(),
            _ => {}
        }
    }
}

#[derive(Clone, Debug, PartialEq)]
struct Bar {
    title: String,
    message: String,
    step: i64,
    steps: i64,
}

#[derive(Clone, Debug, Default)]
struct Snapshot {
    roots: Vec<String>,
    config: Config,
    bars: Vec<Bar>,
    /// Used, total and max heap in MB.
    memory: [i64; 3],
    warning: Option<(String, String)>,
}

fn unescape(field: &str) -> String {
    let mut out = String::with_capacity(field.len());
    let mut chars = field.chars();
    while let Some(c) = chars.next() {
        if c != '\\' {
            out.push(c);
            continue;
        }
        match chars.next() {
            Some('n') => out.push('\n'),
            Some(other) => out.push(other),
            None => {}
        }
    }
    out
}

fn parse(text: &str) -> Snapshot {
    let mut snapshot = Snapshot::default();
    for line in text.lines() {
        let mut fields = line.split('\t');
        match fields.next() {
            Some("root") => snapshot.roots.extend(fields.next().map(unescape)),
            Some("cfg") => {
                if let (Some(key), Some(value)) = (fields.next(), fields.next()) {
                    snapshot.config.set(key, &unescape(value));
                }
            }
            Some("bar") => {
                let rest: Vec<&str> = fields.collect();
                if let [title, message, step, steps] = rest[..] {
                    // steps == -1 would make the fill division divide by zero;
                    // negative values are nonsense either way.
                    snapshot.bars.push(Bar {
                        title: unescape(title),
                        message: unescape(message),
                        step: step.parse().unwrap_or(0),
                        steps: steps.parse().unwrap_or(0).max(0),
                    });
                }
            }
            Some("mem") => {
                for (slot, field) in snapshot.memory.iter_mut().zip(fields) {
                    *slot = field.parse().unwrap_or(0);
                }
            }
            Some("warn") => {
                if let (Some(text), Some(prompt)) = (fields.next(), fields.next()) {
                    snapshot.warning = Some((unescape(text), unescape(prompt)));
                }
            }
            _ => {}
        }
    }
    snapshot
}

/// Replaces the shown snapshot. The first one activates the loading screen.
fn set(payload: &[u8]) {
    let Ok(text) = std::str::from_utf8(payload) else {
        return;
    };
    *lock(&SNAPSHOT) = parse(text);
    PRESENT.store(true, Ordering::Release);
    DIRTY.store(true, Ordering::Release);
}

/// Real Java frames have taken over (or Java said loading is done).
pub fn finish() {
    FINISHED.store(true, Ordering::Release);
}

/// Render thread, once per event-loop pass: polls the block, then reports
/// whether the loading screen owns the window.
pub fn active() -> bool {
    if !FINISHED.load(Ordering::Acquire) {
        poll();
    }
    PRESENT.load(Ordering::Acquire) && !FINISHED.load(Ordering::Acquire)
}

fn rgb(color: u32) -> [f32; 4] {
    [(color >> 16 & 255) as f32 / 255.0, (color >> 8 & 255) as f32 / 255.0, (color & 255) as f32 / 255.0, 1.0]
}

/// `glOrtho` (column-major).
fn ortho(l: f32, r: f32, b: f32, t: f32, n: f32, f: f32) -> [f32; 16] {
    let mut m = [0.0; 16];
    m[0] = 2.0 / (r - l);
    m[5] = 2.0 / (t - b);
    m[10] = -2.0 / (f - n);
    m[12] = -(r + l) / (r - l);
    m[13] = -(t + b) / (t - b);
    m[14] = -(f + n) / (f - n);
    m[15] = 1.0;
    m
}

fn transform(tx: f32, ty: f32, scale: f32) -> [f32; 16] {
    let mut m = [0.0; 16];
    m[0] = scale;
    m[5] = scale;
    m[10] = 1.0;
    m[12] = tx;
    m[13] = ty;
    m[15] = 1.0;
    m
}

fn rotation(tx: f32, ty: f32, degrees: f32) -> [f32; 16] {
    let (s, c) = degrees.to_radians().sin_cos();
    let mut m = transform(tx, ty, 1.0);
    m[0] = c;
    m[1] = s;
    m[4] = -s;
    m[5] = c;
    m
}

/// `assets/<ns>/<path>` for a `ns:path` resource location (default `minecraft`).
fn resource_path(location: &str) -> String {
    match location.split_once(':') {
        Some((ns, path)) => format!("assets/{ns}/{path}"),
        None => format!("assets/minecraft/{location}"),
    }
}

/// `FontRenderer.readFontTexture`: an advance per glyph cell from its rightmost opaque column.
fn font_metrics(font: &Image) -> FontMetrics {
    let (w, h) = (font.width as usize, font.height as usize);
    let (cell_w, cell_h) = ((w / 16).max(1), (h / 16).max(1));
    let scale = 8.0 / cell_w as f64;
    let mut char_width = [4i32; 256];
    for (c, width) in char_width.iter_mut().enumerate() {
        let (cx, cy) = (c % 16, c / 16);
        let mut right = 0usize;
        'columns: for col in (0..cell_w).rev() {
            for row in 0..cell_h {
                let (x, y) = (cx * cell_w + col, cy * cell_h + row);
                if font.rgba.get((y * w + x) * 4 + 3).is_some_and(|alpha| *alpha != 0) {
                    right = col + 1;
                    break 'columns;
                }
            }
        }
        *width = (0.5 + right as f64 * scale) as i32 + 1;
    }
    char_width[32] = 4;
    FontMetrics { char_width, glyph_width: Box::new([0; 65536]) }
}

/// Text as the ASCII-atlas path can draw it.
fn printable(text: &str) -> Vec<u32> {
    text.chars().map(|c| if (' '..='\u{ff}').contains(&c) { c as u32 } else { '?' as u32 }).collect()
}

/// Render-thread state: decoded resources and what the GPU side already holds.
#[derive(Default)]
pub struct Screen {
    key: Option<(Vec<String>, String, String, usize)>,
    font: Option<Image>,
    metrics: Option<std::rc::Rc<FontMetrics>>,
    logo: Option<Image>,
    forge: Option<(Image, u32)>,
    dirt: Option<Image>,
    uploaded: FxHashSet<u32>,
    metrics_sent: bool,
    started: Option<Instant>,
    last: Option<Instant>,
    /// Forge-logo animation frame of the last drawn frame (None: not animated).
    last_anim: Option<u64>,
    /// Resources were freed after loading finished.
    released: bool,
}

/// `SplashProgress`' forge-logo animation advances one sheet frame every 50 ms.
const ANIM_STEP_MS: u128 = 50;

struct Builder<'a> {
    size: [u32; 2],
    ortho: [f32; 16],
    updates: Vec<Update>,
    meshes: u32,
    metrics: Option<&'a FontMetrics>,
}

impl Builder<'_> {
    fn draw(&self, mesh: u32, modelview: [f32; 16], color: [f32; 4], texture: Option<u32>) -> Draw {
        let mut stage = TextureStage::default();
        if let Some(texture) = texture {
            stage.texture = texture;
            stage.flags = TEXTURE_ENABLED;
        }
        Draw {
            mesh,
            framebuffer: self.size,
            viewport: [0, 0, self.size[0] as i32, self.size[1] as i32],
            projection: self.ortho,
            modelview,
            color,
            state: DrawState { flags: BLEND, ..DrawState::default() },
            stages: [stage, TextureStage::default(), TextureStage::default()],
            ..Draw::default()
        }
    }

    /// One textured/coloured quad, corners in `rect = [x0, y0, x1, y1]`, `uv = [u0, v0, u1, v1]`.
    fn quad(&mut self, rect: [f32; 4], uv: [f32; 4], color: [f32; 4], texture: Option<u32>, modelview: [f32; 16]) {
        let [x0, y0, x1, y1] = rect;
        let [u0, v0, u1, v1] = uv;
        let normal = [0.0, 0.0, 1.0];
        let mut bytes = Vec::with_capacity(4 * 48);
        vert(&mut bytes, x0, y0, u0, v0, color, normal);
        vert(&mut bytes, x0, y1, u0, v1, color, normal);
        vert(&mut bytes, x1, y1, u1, v1, color, normal);
        vert(&mut bytes, x1, y0, u1, v0, color, normal);
        let id = MESH_BASE + self.meshes;
        self.meshes += 1;
        self.updates.push(Update::GlList(GlList {
            id, mode: 7, vertices: 4, stride: 48, elements: ELEMENTS.to_vec(), bytes,
        }));
        let draw = self.draw(id, modelview, color, texture);
        self.updates.push(Update::GuiDraw(Box::new(draw)));
    }

    fn rect(&mut self, x: f32, y: f32, w: f32, h: f32, color: u32) {
        self.quad([x, y, x + w, y + h], [0.0; 4], rgb(color), None, transform(0.0, 0.0, 1.0));
    }

    fn width(&self, text: &[u32]) -> i32 {
        self.metrics.map_or(0, |m| text.iter().map(|&c| m.char_width[(c & 255) as usize]).sum())
    }

    /// Splash text at `(x, y)`, `scale` times the font's native size.
    fn text(&mut self, text: &str, x: f32, y: f32, scale: f32, color: u32) {
        let chars = printable(text);
        let Some(metrics) = self.metrics else {
            return;
        };
        let mut pen = 0.0f32;
        let glyphs: Vec<Glyph> = chars.iter().filter_map(|&c| {
            let glyph = (c != 32).then_some(Glyph { x: pen, y: 0.0, c, flags: GLYPH_ASCII });
            pen += metrics.char_width[(c & 255) as usize] as f32;
            glyph
        }).collect();
        if glyphs.is_empty() {
            return;
        }
        let draw = self.draw(MESH_BASE, transform(x, y, scale), rgb(color), Some(T_FONT));
        self.updates.push(Update::GuiText(Box::new(draw), glyphs));
    }

    /// `SplashProgress.drawBar` / `drawMemoryBar`: label, bordered track, fill, centred progress text.
    #[allow(clippy::too_many_arguments)]
    fn progress(&mut self, config: &Config, origin: (f32, f32), label: &str, fill: i64, fill_color: u32,
        marker: Option<i64>, progress: &str) {
        let (ox, oy) = origin;
        self.text(label, ox, oy, 2.0, config.font);
        let track_y = oy + TEXT_HEIGHT;
        self.rect(ox, track_y, BAR_WIDTH as f32, BAR_HEIGHT as f32, config.bar_border);
        self.rect(ox + 1.0, track_y + 1.0, (BAR_WIDTH - 2) as f32, (BAR_HEIGHT - 2) as f32, config.bar_background);
        if let Some(marker) = marker {
            self.rect(ox + 1.0 + marker as f32, track_y + 1.0, 2.0, (BAR_HEIGHT - 2) as f32, config.memory_low);
        }
        self.rect(ox + 1.0, track_y + 1.0, fill.max(0) as f32, (BAR_HEIGHT - 2) as f32, fill_color);
        let progress_chars = printable(progress);
        let width = self.width(&progress_chars) as f32;
        self.text(progress, ox + 1.0 + (BAR_WIDTH - 2) as f32 / 2.0 - width, track_y + 3.0, 2.0, config.font);
    }
}

impl Screen {
    /// Whether a new frame should be produced now: Java published a changed
    /// snapshot, the forge-logo animation reached its next sheet frame, or the
    /// asset store grew while a resource is still missing (the last `load`
    /// decoded before its files landed — a redraw retries it). `files` is the
    /// store's current file count; the one at `load` time is kept in `key`.
    pub fn due(&self, now: Instant, files: usize) -> bool {
        if self.last.is_none() || DIRTY.load(Ordering::Acquire) {
            return true;
        }
        let incomplete = self.font.is_none() || self.logo.is_none() || self.forge.is_none() || self.dirt.is_none();
        if incomplete && self.key.as_ref().is_some_and(|key| key.3 != files) {
            return true;
        }
        self.last.is_some_and(|at| now.saturating_duration_since(at) >= FRAME_INTERVAL)
            && self.anim_frame(now) != self.last_anim
    }

    fn anim_frame(&self, now: Instant) -> Option<u64> {
        let (_, frames) = self.forge.as_ref().filter(|(_, frames)| *frames > 1)?;
        let elapsed = now.saturating_duration_since(self.started?).as_millis();
        Some((elapsed / ANIM_STEP_MS) as u64 % u64::from(*frames))
    }

    /// Once loading is over: frees the decoded images and deletes the uploaded
    /// textures (CPU cache and GPU). Returns the deletes for the apply path;
    /// empty after the first call.
    pub fn release(&mut self) -> Vec<Update> {
        if self.released {
            return Vec::new();
        }
        let deletes = self.uploaded.drain().map(Update::EntityTextureDelete).collect();
        *self = Screen { released: true, ..Screen::default() };
        deletes
    }

    fn load(&mut self, snapshot: &Snapshot, files: &FxHashMap<String, Arc<Vec<u8>>>) {
        let image = |path: &str| files.get(path).and_then(|bytes| crate::atlas::decode_png(bytes).ok());
        let config = &snapshot.config;
        self.font = image(&resource_path(&config.font_texture))
            .or_else(|| image("assets/minecraft/textures/font/ascii.png"));
        self.logo = image("assets/minecraft/textures/gui/title/mojang.png");
        self.forge = image(&resource_path(&config.forge_texture))
            .or_else(|| image("assets/fml/textures/gui/forge.png"))
            .map(|img| {
                let frames = if img.height > img.width && img.height % img.width == 0 { img.height / img.width } else { 1 };
                (img, frames)
            });
        self.dirt = image("assets/minecraft/textures/gui/options_background.png");
        self.metrics = self.font.as_ref().map(|font| std::rc::Rc::new(font_metrics(font)));
        self.uploaded.clear();
        self.metrics_sent = false;
        log::info!(target: "rustvulkan",
            "loading screen resources: font {} logo {} forge {} dirt {} ({} files)",
            self.font.is_some(), self.logo.is_some(), self.forge.is_some(), self.dirt.is_some(), files.len());
    }

    fn upload(&mut self, id: u32, updates: &mut Vec<Update>) {
        let image = match id {
            T_FONT => self.font.as_ref(),
            T_LOGO => self.logo.as_ref(),
            T_FORGE => self.forge.as_ref().map(|(image, _)| image),
            _ => self.dirt.as_ref(),
        };
        if let Some(image) = image
            && self.uploaded.insert(id)
            && let Ok(mut texture) = Texture::new(image.width, image.height, 0)
        {
            texture.rgba = image.rgba.clone();
            updates.push(Update::EntityTexture(id, texture));
        }
    }

    /// The updates for one loading frame, ready for the entity/GUI apply path.
    /// `files` is the render-side asset store — its size joins the reload key
    /// so textures that arrive mid-startup (the feed fills it) get picked up.
    pub fn frame(&mut self, size: [u32; 2], files: &FxHashMap<String, Arc<Vec<u8>>>) -> Vec<Update> {
        let snapshot = lock(&SNAPSHOT).clone();
        DIRTY.store(false, Ordering::Release);
        let key = (snapshot.roots.clone(), snapshot.config.font_texture.clone(),
            snapshot.config.forge_texture.clone(), files.len());
        if self.key.as_ref() != Some(&key) {
            self.load(&snapshot, files);
            self.key = Some(key);
        }
        let now = Instant::now();
        let elapsed = now.saturating_duration_since(*self.started.get_or_insert(now));
        self.last = Some(now);
        self.last_anim = self.anim_frame(now);

        let mut updates = vec![Update::FrameBegin(FrameCamera::default())];
        for id in [T_FONT, T_LOGO, T_FORGE, T_DIRT] {
            self.upload(id, &mut updates);
        }
        if !self.metrics_sent
            && let Some(metrics) = &self.metrics
        {
            self.metrics_sent = true;
            updates.push(Update::FontMetrics(Box::new(FontMetrics {
                char_width: metrics.char_width,
                glyph_width: metrics.glyph_width.clone(),
            })));
        }

        let config = &snapshot.config;
        let (half_w, half_h) = ((size[0] / 2) as f32, (size[1] / 2) as f32);
        let mut b = Builder {
            size,
            ortho: ortho(320.0 - half_w, 320.0 + half_w, 240.0 + half_h, 240.0 - half_h, -1.0, 1.0),
            updates,
            meshes: 0,
            metrics: self.metrics.as_deref(),
        };
        let (left, right, top, bottom) = (320.0 - half_w, 320.0 + half_w, 240.0 - half_h, 240.0 + half_h);
        b.rect(left, top, right - left, bottom - top, config.background);

        if let Some((text, prompt)) = &snapshot.warning {
            self.warning(&mut b, [left, top, right, bottom], text, prompt);
        } else {
            self.splash(&mut b, &snapshot, elapsed, [half_w, half_h]);
        }
        b.updates.push(Update::FrameEnd);
        b.updates
    }

    fn splash(&self, b: &mut Builder, snapshot: &Snapshot, elapsed: Duration, half: [f32; 2]) {
        let config = &snapshot.config;
        if self.logo.is_some() {
            b.quad([320.0 - 256.0, 240.0 - 256.0, 320.0 + 256.0, 240.0 + 256.0], [0.0, 0.0, 1.0, 1.0],
                rgb(config.background), Some(T_LOGO), transform(0.0, 0.0, 1.0));
        }
        let bar_x = 320.0 - BAR_WIDTH as f32 / 2.0;
        if config.show_memory {
            let [used, total, max] = snapshot.memory;
            let max = max.max(1);
            let inner = (BAR_WIDTH - 2) as i64;
            let ratio = used as f32 / max as f32;
            let color = if ratio < 0.75 { config.memory_good } else if ratio < 0.85 { config.memory_warn } else { config.memory_low };
            let label = format!("{:>4} MB / {:>4} MB", used, max);
            b.progress(config, (bar_x, 20.0), "Memory Used / Total", inner * used / max, color,
                Some(inner * total / max - 2), &label);
        }
        for (i, bar) in snapshot.bars.iter().enumerate() {
            let label = format!("{} - {}", bar.title, bar.message);
            let progress = format!("{}/{}", bar.step, bar.steps);
            let fill = (BAR_WIDTH - 2) as i64 * (bar.step + 1) / (bar.steps + 1);
            b.progress(config, (bar_x, 310.0 + BAR_OFFSET * i as f32), &label, fill, config.bar, None, &progress);
        }
        if let Some((forge, frames)) = &self.forge {
            let (fw, fh) = (forge.width as f32 / 2.0, (forge.height / frames) as f32 / 2.0);
            let angle = (elapsed.as_millis() / 10) as i64;
            let frame = (angle / 5) % *frames as i64;
            let offset = config.logo_offset as f32;
            let modelview = if config.rotate {
                let side = fw.max(fh);
                rotation(320.0 + half[0] - side - offset, 240.0 + half[1] - side - offset, angle as f32)
            } else {
                transform(320.0 + half[0] - fw - offset, 240.0 + half[1] - fh - offset, 1.0)
            };
            let (v0, v1) = (frame as f32 / *frames as f32, (frame + 1) as f32 / *frames as f32);
            b.quad([-fw, -fh, fw, fh], [0.0, v0, 1.0, v1], [1.0; 4], Some(T_FORGE), modelview);
        }
    }

    /// `SplashProgress.confirm`'s screen: dirt backdrop, warning lines, then the prompt.
    fn warning(&self, b: &mut Builder, [left, top, right, bottom]: [f32; 4], text: &str, prompt: &str) {
        if self.dirt.is_some() {
            let (us, vs) = ((right - left) / 64.0, (bottom - top) / 64.0);
            b.quad([left, top, right, bottom], [0.0, 0.0, us, vs], [0.25, 0.25, 0.25, 1.0], Some(T_DIRT),
                transform(0.0, 0.0, 1.0));
        }
        let mut y = 180.0;
        for (section, lines) in [(0, text), (1, prompt)] {
            for line in lines.split('\n') {
                if !line.is_empty() {
                    let width = b.width(&printable(line)) as f32;
                    b.text(line, 320.0 - width, y, 2.0, 0xFFFFFF);
                }
                y += 20.0;
            }
            if section == 0 {
                y += 10.0;
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    // Several tests exercise the process-global loading block; the harness runs
    // them concurrently, so serialize the ones that can dirty or consume it.
    static TEST_LOCK: Mutex<()> = Mutex::new(());

    fn snapshot() -> Snapshot {
        parse("cfg\tbackground\t0\ncfg\trotate\t1\nbar\tLoading\tmods\\nx\t3\t10\nbar\tPre-init\tfoo\t0\t0\nmem\t100\t200\t400\nwarn\tdupes\\nfound\tpress key\n")
    }

    #[test]
    fn parses_config_bars_memory_and_escaped_warning() {
        let s = snapshot();
        assert_eq!(s.config.background, 0);
        assert!(s.config.rotate);
        assert_eq!(s.bars.len(), 2);
        assert_eq!(s.bars[0], Bar { title: "Loading".into(), message: "mods\nx".into(), step: 3, steps: 10 });
        assert_eq!(s.memory, [100, 200, 400]);
        assert_eq!(s.warning, Some(("dupes\nfound".into(), "press key".into())));
    }

    #[test]
    fn block_seqlock_ignores_writes_in_progress_and_publishes_complete_ones() {
        let _guard = lock(&TEST_LOCK);
        let payload = b"bar\tA\tb\t1\t2\n";
        let seq = LOADING.seq.load(Ordering::Relaxed);
        LOADING.seq.store(seq + 1, Ordering::Relaxed);
        for (slot, byte) in LOADING.data.iter().zip(payload) {
            slot.store(*byte, Ordering::Relaxed);
        }
        LOADING.len.store(payload.len() as u32, Ordering::Relaxed);
        poll();
        assert!(!PRESENT.load(Ordering::Acquire), "odd seq = Java mid-write, nothing taken");
        LOADING.seq.store(seq + 2, Ordering::Release);
        assert!(active(), "even seq publishes and activates the screen");
        assert_eq!(SEEN.load(Ordering::Relaxed), seq + 2);
    }

    #[test]
    fn metrics_measure_rightmost_opaque_column() {
        let mut font = Image { width: 128, height: 128, rgba: vec![0; 128 * 128 * 4] };
        // 'A' (65) = cell (1, 4): opaque pixel at column 4 -> right = 5 -> width 6.
        font.rgba[((4 * 8) * 128 + (8 + 4)) * 4 + 3] = 255;
        let m = font_metrics(&font);
        assert_eq!(m.char_width[65], 6);
        assert_eq!(m.char_width[66], 1, "empty cells advance by one");
        assert_eq!(m.char_width[32], 4, "space is fixed");
    }

    #[test]
    fn frames_are_well_formed_and_every_draw_validates() {
        let _guard = lock(&TEST_LOCK);
        let mut screen = Screen::default();
        screen.font = Some(Image { width: 128, height: 128, rgba: vec![255; 128 * 128 * 4] });
        screen.metrics = screen.font.as_ref().map(|f| std::rc::Rc::new(font_metrics(f)));
        screen.key = Some((Vec::new(), "textures/font/ascii.png".into(), "fml:textures/gui/forge.png".into(), 0));
        *lock(&SNAPSHOT) = snapshot();
        for warning in [true, false] {
            if !warning {
                lock(&SNAPSHOT).warning = None;
            }
            let updates = screen.frame([854, 480], &FxHashMap::default());
            assert!(matches!(updates.first(), Some(Update::FrameBegin(_))));
            assert!(matches!(updates.last(), Some(Update::FrameEnd)));
            let mut draws = 0;
            for update in &updates {
                if let Update::GuiDraw(draw) | Update::GuiText(draw, _) = update {
                    draws += 1;
                    assert!(draw.valid(), "invalid loading draw: {draw:?}");
                }
            }
            // Warning: background + 3 text lines; splash: background, memory bar, 2 bars, labels, text.
            let expected = if warning { 4 } else { 12 };
            assert!(draws >= expected, "warning={warning}: expected >= {expected} draws, got {draws}");
        }
    }

    #[test]
    fn redraws_only_for_new_data_or_the_next_logo_frame_and_releases_once() {
        let _guard = lock(&TEST_LOCK);
        let mut screen = Screen::default();
        let start = Instant::now();
        assert!(screen.due(start, 0), "the first frame always draws");
        // A static screen (no animated logo): drawn once, then idle until data changes.
        screen.last = Some(start);
        DIRTY.store(false, Ordering::Release);
        screen.font = Some(Image { width: 1, height: 1, rgba: vec![0; 4] });
        screen.logo = Some(Image { width: 1, height: 1, rgba: vec![0; 4] });
        screen.dirt = Some(Image { width: 1, height: 1, rgba: vec![0; 4] });
        assert!(!screen.due(start + Duration::from_secs(5), 0));
        // A resource still missing while the store fills: every growth is due —
        // the redraw's `load` retries the decode (the frozen-bare-splash case).
        screen.logo = None;
        screen.key = Some((Vec::new(), String::new(), String::new(), 0));
        assert!(screen.due(start + Duration::from_secs(6), 5), "store grew past the last load");
        assert!(!screen.due(start + Duration::from_secs(6), 0), "same store size is not due");
        // An animated logo: redraw only when the sheet frame changes (every 50 ms).
        screen.logo = Some(Image { width: 1, height: 1, rgba: vec![0; 4] });
        screen.forge = Some((Image { width: 16, height: 64, rgba: vec![0; 16 * 64 * 4] }, 4));
        screen.started = Some(start);
        screen.last_anim = screen.anim_frame(start);
        assert!(!screen.due(start + Duration::from_millis(30), 0), "same sheet frame");
        assert!(screen.due(start + Duration::from_millis(60), 0), "next sheet frame");
        screen.uploaded.extend([T_FONT, T_LOGO]);
        let deletes = screen.release();
        assert_eq!(deletes.len(), 2);
        assert!(deletes.iter().all(|u| matches!(u, Update::EntityTextureDelete(_))));
        assert!(screen.forge.is_none() && screen.release().is_empty(), "freed, and only once");
    }
}
