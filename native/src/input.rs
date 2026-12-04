//! Shared-memory input transport for the Rust window as the game's only window.
//!
//! Mirror of [`crate::feed`]'s discipline, reversed: Rust is the sole producer of
//! input events and window state (winit callbacks on the render thread), Java is
//! the sole consumer (the client thread draining `RustWindowBridge`). Commands go
//! the other way — Java writes, Rust applies them via winit each frame. No FFI
//! calls in either direction after the one-time `rv_input_block` mapping.
//!
//! Wire records carry SDL semantics, matching `WindowBridge.KeyEvent` /
//! `WindowBridge.MouseEvent` / `keyDown(sdlScancode)`: scancodes/keycodes/mods are
//! SDL's, mouse buttons are SDL's numbering (1 left, 2 middle, 3 right, 4/5 x).
//! The lwjgly adapters translate to LWJGL 2 constants exactly like the SDL
//! backend's `LegacyInputQueues` did.
//!
//! Layout (must match `RustWindowBridge`'s constants; `INPUT_ABI` version bumps
//! cover any change):
//! `u64 abi, u64 flags, u64 size(w<<32|h), u64 pos(x<<32|y), u64 mouse_xy`,
//! `i32 mouse_dx|dy|wheel (f32 bits, CAS-accumulated)`, `u64 edge, u64 buttons`,
//! `u64 key_states[8]` (held-scancode bitmask), then six `u64` ring cursors
//! (`key_write/key_read/mouse_write/mouse_read/cmd_write/cmd_read` — record
//! counts), `u64 icon_ack`, `u64 title[32]` (UTF-8, NUL-padded), then
//! `KeyRec keys[256]` (32 B), `MouseRec mice[256]` (40 B), `CmdRec cmds[64]` (64 B),
//! `u8 icon[ICON_CAP]` (RGBA image data for the ICON command), then
//! `u64 mode_count, u64 modes[64]` (packed `w<<48|h<<32|bpp<<16|hz` monitor modes).
//!
//! Fixed-capacity rings: a producer that runs 256+ events ahead drops the oldest
//! by bumping `read` itself — the same evict-oldest policy `LegacyInputQueues`
//! used at 1024.

use std::cell::UnsafeCell;
use std::sync::atomic::{AtomicI32, AtomicU64, Ordering};

/// Wire version exported to Java in `abi`; `RustWindowBridge` refuses mismatches.
pub const INPUT_ABI: u64 = 1;

pub const KEY_CAP: usize = 256;
pub const MOUSE_CAP: usize = 256;
pub const CMD_CAP: usize = 64;
pub const TITLE_CAP: usize = 256;
pub const ICON_CAP: usize = 256 * 1024;

// `flags` bits (Rust writes).
pub const F_FOCUSED: u64 = 1 << 0;
pub const F_INSIDE: u64 = 1 << 1;
pub const F_CLOSE: u64 = 1 << 2;
pub const F_FULLSCREEN: u64 = 1 << 3;
pub const F_RESIZABLE: u64 = 1 << 4;
pub const F_WINDOW_UP: u64 = 1 << 5;
pub const F_TEXT_INPUT: u64 = 1 << 6;
pub const F_GRABBED: u64 = 1 << 7;

// `edge` bits (Rust sets, Java clears via getAndSet): one-shot transitions.
pub const E_RESIZED: u64 = 1 << 0;

// Command op codes (Java writes in `CmdRec.op`).
pub const CMD_GRAB: u32 = 1;
pub const CMD_CURSOR_VISIBLE: u32 = 2;
pub const CMD_CURSOR_POS: u32 = 3;
pub const CMD_TEXT_INPUT: u32 = 4;
pub const CMD_TITLE: u32 = 5;
pub const CMD_SIZE: u32 = 6;
pub const CMD_POS: u32 = 7;
pub const CMD_FULLSCREEN: u32 = 8;
pub const CMD_RESIZABLE: u32 = 9;
pub const CMD_ICON: u32 = 10;
pub const CMD_VSYNC: u32 = 11;
pub const CMD_SHOW: u32 = 12;

/// Rust → Java key event (`WindowBridge.KeyEvent` fields in order).
#[repr(C)]
#[derive(Clone, Copy, Default)]
pub struct KeyRec {
    /// SDL scancode (physical position).
    pub scancode: i32,
    /// SDL keycode (`scancode | 0x4000_0000` for non-printables, ASCII otherwise).
    pub key: i32,
    /// SDL `SDL_Keymod` bits sampled from the held-scancode mask.
    pub mods: u32,
    /// bit 0 pressed, bit 1 repeat.
    pub flags: u32,
    /// UTF-16 code unit (Java `char`), 0 = none. Surrogate pairs arrive split
    /// across records exactly like `LegacyInputQueues.text` produced them.
    pub character: u16,
    pub _pad: u16,
    /// Nanoseconds since renderer start.
    pub timestamp: i64,
}

/// Rust → Java mouse event (`WindowBridge.MouseEvent` fields in order).
#[repr(C)]
#[derive(Clone, Copy, Default)]
pub struct MouseRec {
    /// SDL button (0 for motion/wheel records).
    pub button: i32,
    /// bit 0 pressed (button records).
    pub flags: u32,
    pub x: f32,
    pub y: f32,
    /// Motion deltas: raw `DeviceEvent` deltas while grabbed, cursor deltas otherwise.
    pub dx: f32,
    pub dy: f32,
    /// Wheel ticks (line units).
    pub wheel: f32,
    pub timestamp: i64,
}

/// Java → Rust window command.
#[repr(C)]
#[derive(Clone, Copy, Default)]
pub struct CmdRec {
    pub op: u32,
    /// Int args: bools, size/pos pairs, icon image count.
    pub a: i32,
    pub b: i32,
    /// Float args (`CMD_CURSOR_POS`).
    pub c: f32,
    pub d: f32,
    /// Payload byte count in `title`/`icon` slots for TITLE/ICON commands.
    pub len: u64,
    /// Per-image `[w, h]` pairs for ICON (up to 4 images).
    pub icon_dims: [u32; 8],
}

#[repr(C, align(64))]
pub struct InputBlock {
    /// `INPUT_ABI` once the producer publishes.
    pub abi: AtomicU64,
    /// `F_*` window/input state bits.
    pub flags: AtomicU64,
    /// Physical surface size: `w << 32 | h`.
    pub size: AtomicU64,
    /// Window position: `x << 32 | y`.
    pub pos: AtomicU64,
    /// Cursor position: `x f32 bits << 32 | y f32 bits`.
    pub mouse_xy: AtomicU64,
    /// Accumulated deltas (f32 bits); Java drains with `getAndSet(0)`.
    pub mouse_dx: AtomicI32,
    pub mouse_dy: AtomicI32,
    pub mouse_wheel: AtomicI32,
    /// `E_*` one-shot edges; Java clears with `getAndSet(~bit)`.
    pub edge: AtomicU64,
    /// Currently-held SDL mouse buttons (bit = button id).
    pub buttons: AtomicU64,
    /// Currently-held SDL scancodes: `key_states[s >> 6] & (1 << (s & 63))`.
    pub key_states: [AtomicU64; 8],
    pub key_write: AtomicU64,
    pub key_read: AtomicU64,
    pub mouse_write: AtomicU64,
    pub mouse_read: AtomicU64,
    pub cmd_write: AtomicU64,
    pub cmd_read: AtomicU64,
    /// Set to the ICON command's ordinal once the icon applies; Java polls it to
    /// know the `icon` slot is safe to overwrite.
    pub icon_ack: AtomicU64,
    /// UTF-8 title bytes for `CMD_TITLE` (NUL-padded by the writer).
    pub title: UnsafeCell<[u8; TITLE_CAP]>,
    pub keys: UnsafeCell<[KeyRec; KEY_CAP]>,
    pub mice: UnsafeCell<[MouseRec; MOUSE_CAP]>,
    pub cmds: UnsafeCell<[CmdRec; CMD_CAP]>,
    /// Concatenated RGBA icon images referenced by `CmdRec::icon_dims`.
    pub icon: UnsafeCell<[u8; ICON_CAP]>,
    /// Published monitor modes for `videoModes()`: packed
    /// `w u16 << 48 | h u16 << 32 | bpp u16 << 16 | refresh u16`.
    pub mode_count: AtomicU64,
    pub modes: UnsafeCell<[u64; 64]>,
    /// Refresh rate of the monitor the window is on, in millihertz (0 = unknown):
    /// Java caps VSync framerates to it.
    pub refresh_mhz: AtomicU64,
}

// SAFETY: `keys`/`mice` are written by the render thread and read by Java's client
// thread through the publish cursors (release/acquire); `cmds`/`title`/`icon`
// reverse the roles. Plain cells are never touched outside each ring's
// producer/consumer discipline, matching `feed.rs`.
unsafe impl Sync for InputBlock {}

#[allow(clippy::declare_interior_mutable_const)]
const ZERO_KEY: KeyRec = KeyRec {
    scancode: 0,
    key: 0,
    mods: 0,
    flags: 0,
    character: 0,
    _pad: 0,
    timestamp: 0,
};
#[allow(clippy::declare_interior_mutable_const)]
const ZERO_MOUSE: MouseRec = MouseRec {
    button: 0,
    flags: 0,
    x: 0.0,
    y: 0.0,
    dx: 0.0,
    dy: 0.0,
    wheel: 0.0,
    timestamp: 0,
};
#[allow(clippy::declare_interior_mutable_const)]
const ZERO_CMD: CmdRec = CmdRec {
    op: 0,
    a: 0,
    b: 0,
    c: 0.0,
    d: 0.0,
    len: 0,
    icon_dims: [0; 8],
};

pub static INPUT: InputBlock = InputBlock {
    abi: AtomicU64::new(0),
    flags: AtomicU64::new(0),
    size: AtomicU64::new(0),
    pos: AtomicU64::new(0),
    mouse_xy: AtomicU64::new(0),
    mouse_dx: AtomicI32::new(0),
    mouse_dy: AtomicI32::new(0),
    mouse_wheel: AtomicI32::new(0),
    edge: AtomicU64::new(0),
    buttons: AtomicU64::new(0),
    key_states: [
        AtomicU64::new(0), AtomicU64::new(0), AtomicU64::new(0), AtomicU64::new(0),
        AtomicU64::new(0), AtomicU64::new(0), AtomicU64::new(0), AtomicU64::new(0),
    ],
    key_write: AtomicU64::new(0),
    key_read: AtomicU64::new(0),
    mouse_write: AtomicU64::new(0),
    mouse_read: AtomicU64::new(0),
    cmd_write: AtomicU64::new(0),
    cmd_read: AtomicU64::new(0),
    icon_ack: AtomicU64::new(0),
    title: UnsafeCell::new([0; TITLE_CAP]),
    keys: UnsafeCell::new([ZERO_KEY; KEY_CAP]),
    mice: UnsafeCell::new([ZERO_MOUSE; MOUSE_CAP]),
    cmds: UnsafeCell::new([ZERO_CMD; CMD_CAP]),
    icon: UnsafeCell::new([0; ICON_CAP]),
    mode_count: AtomicU64::new(0),
    modes: UnsafeCell::new([0; 64]),
    refresh_mhz: AtomicU64::new(0),
};

/// Publishes the current monitor's refresh rate (window creation and every move,
/// since the window can cross to a monitor with a different rate).
pub fn publish_refresh(monitor: Option<winit::monitor::MonitorHandle>) {
    let mhz = monitor.and_then(|m| m.refresh_rate_millihertz()).unwrap_or(0);
    INPUT.refresh_mhz.store(u64::from(mhz), Ordering::Relaxed);
}

/// Publishes the wire version; called by `rv_init` alongside `feed::publish_abi`.
pub fn publish_abi() {
    INPUT.abi.store(INPUT_ABI, Ordering::Relaxed);
}

// ---------------------------------------------------------------------------
// Producer side (render thread)
// ---------------------------------------------------------------------------

/// `Instant::elapsed` is per-value; events want one epoch — first call wins.
fn timestamp() -> i64 {
    use std::sync::OnceLock;
    use std::time::Instant;
    static START: OnceLock<Instant> = OnceLock::new();
    START.get_or_init(Instant::now).elapsed().as_nanos() as i64
}

fn push_key(rec: KeyRec) {
    let write = INPUT.key_write.load(Ordering::Relaxed);
    let read = INPUT.key_read.load(Ordering::Acquire);
    if write - read >= KEY_CAP as u64 {
        // Full: evict the oldest like LegacyInputQueues did.
        INPUT.key_read.store(read + 1, Ordering::Release);
    }
    // SAFETY: sole producer; the slot lies below `read` only after publish.
    unsafe { (*INPUT.keys.get())[(write % KEY_CAP as u64) as usize] = rec };
    INPUT.key_write.store(write + 1, Ordering::Release);
}

fn push_mouse(rec: MouseRec) {
    let write = INPUT.mouse_write.load(Ordering::Relaxed);
    let read = INPUT.mouse_read.load(Ordering::Acquire);
    if write - read >= MOUSE_CAP as u64 {
        INPUT.mouse_read.store(read + 1, Ordering::Release);
    }
    // SAFETY: sole producer; same SPSC discipline as `push_key`.
    unsafe { (*INPUT.mice.get())[(write % MOUSE_CAP as u64) as usize] = rec };
    INPUT.mouse_write.store(write + 1, Ordering::Release);
}

fn flag(bit: u64, on: bool) {
    if on {
        INPUT.flags.fetch_or(bit, Ordering::Relaxed);
    } else {
        INPUT.flags.fetch_and(!bit, Ordering::Relaxed);
    }
}

/// `SDL_KMOD_*` bits derived from the held-scancode mask, so left/right
/// distinction is exact rather than inferred from winit's combined modifiers.
fn current_mods() -> u32 {
    let down = |s: i32| -> bool {
        let idx = (s as usize) >> 6;
        idx < 8 && INPUT.key_states[idx].load(Ordering::Relaxed) >> (s & 63) & 1 != 0
    };
    let mut mods = 0u32;
    if down(225) { mods |= 0x0001; } // SDL_KMOD_LSHIFT
    if down(229) { mods |= 0x0002; } // SDL_KMOD_RSHIFT
    if down(224) { mods |= 0x0040; } // SDL_KMOD_LCTRL
    if down(228) { mods |= 0x0080; } // SDL_KMOD_RCTRL
    if down(226) { mods |= 0x0100; } // SDL_KMOD_LALT
    if down(230) { mods |= 0x0200; } // SDL_KMOD_RALT
    if down(227) { mods |= 0x0400; } // SDL_KMOD_LGUI
    if down(231) { mods |= 0x0800; } // SDL_KMOD_RGUI
    if down(83) { mods |= 0x1000; }  // SDL_KMOD_NUM
    if down(57) { mods |= 0x2000; }  // SDL_KMOD_CAPS
    mods
}

fn set_key_state(scancode: i32, down: bool) {
    if !(0..512).contains(&scancode) {
        return;
    }
    let idx = (scancode as usize) >> 6;
    let bit = 1u64 << (scancode & 63);
    if down {
        INPUT.key_states[idx].fetch_or(bit, Ordering::Relaxed);
    } else {
        INPUT.key_states[idx].fetch_and(!bit, Ordering::Relaxed);
    }
}

/// One `KeyboardInput`: emits the press/release record plus any text characters
/// beyond the first (matching `LegacyInputQueues.text`'s synthetic events).
/// `character` for a press follows that queue's rules: a control char under
/// Ctrl, the produced text char when present, the layout char only when text
/// input is off, else 0.
pub fn key_event(scancode: i32, character: u16, text: Option<&str>, pressed: bool, repeat: bool) {
    set_key_state(scancode, pressed);
    let keychar = scancode_key_char(scancode);
    let key = if keychar != 0 { keychar as i32 } else { scancode | 0x4000_0000 };
    let mut rec = KeyRec {
        scancode,
        key,
        mods: current_mods(),
        flags: (pressed as u32) | ((repeat as u32) << 1),
        character,
        _pad: 0,
        timestamp: timestamp(),
    };
    if let Some(text) = text.filter(|_| pressed) {
        let mut units = text.encode_utf16();
        // winit supplies `text` on every printable press — not only under text
        // input — so the press may already carry this char (the `logical_key`
        // char when text input is off, or a Ctrl char). The first unit always
        // fills or matches the press's character slot and must be consumed
        // either way; only the remaining units become synthetic char events,
        // matching `LegacyInputQueues.text`'s pending-character merge.
        let first = units.next().unwrap_or(0);
        if rec.character == 0 {
            rec.character = first;
        }
        let extra: Vec<u16> = units.collect();
        push_key(rec);
        for unit in extra {
            push_key(KeyRec { scancode: 0, key: 0, character: unit, ..rec });
        }
        return;
    }
    push_key(rec);
}

/// The ASCII char an SDL keycode carries for printable keys (used for `key`).
fn scancode_key_char(scancode: i32) -> u8 {
    // SDL letters A=4..Z=29, digits 1=30..9=38, 0=39.
    match scancode {
        4..=29 => return b'a' + (scancode as u8 - 4),
        30..=38 => return b'1' + (scancode as u8 - 30),
        39 => return b'0',
        _ => {}
    }
    // Punctuation scancodes map to their unshifted ASCII char.
    match scancode {
        40 => b'\r',
        41 => 0x1B,
        42 => 8,
        43 => b'\t',
        44 => b' ',
        45 => b'-',
        46 => b'=',
        47 => b'[',
        48 => b']',
        49 => b'\\',
        51 => b';',
        52 => b'\'',
        53 => b'`',
        54 => b',',
        55 => b'.',
        56 => b'/',
        _ => 0,
    }
}

/// Ctrl-shortcut character (ASCII control code) like `LegacyInputQueues.character`
/// resolves it, or 0 when the scancode isn't a letter/symbol key.
pub fn ctrl_character(scancode: i32) -> u16 {
    let c = scancode_key_char(scancode);
    if c.is_ascii_lowercase() || (b'@'..=b'_').contains(&c) {
        (c & 0x1F) as u16
    } else {
        0
    }
}

pub fn mouse_motion(x: f32, y: f32, dx: f32, dy: f32) {
    INPUT.mouse_xy.store(
        (x.to_bits() as u64) << 32 | y.to_bits() as u64,
        Ordering::Relaxed,
    );
    add_delta(&INPUT.mouse_dx, dx);
    add_delta(&INPUT.mouse_dy, dy);
    push_mouse(MouseRec { dx, dy, x, y, timestamp: timestamp(), ..MouseRec::default() });
}

pub fn mouse_button(button: i32, pressed: bool, x: f32, y: f32) {
    let bit = 1u64 << button.clamp(0, 63);
    if pressed {
        INPUT.buttons.fetch_or(bit, Ordering::Relaxed);
    } else {
        INPUT.buttons.fetch_and(!bit, Ordering::Relaxed);
    }
    push_mouse(MouseRec {
        button,
        flags: pressed as u32,
        x,
        y,
        timestamp: timestamp(),
        ..MouseRec::default()
    });
}

pub fn mouse_wheel(amount: f32) {
    add_delta(&INPUT.mouse_wheel, amount);
    let (x, y) = cursor();
    push_mouse(MouseRec { x, y, wheel: amount, timestamp: timestamp(), ..MouseRec::default() });
}

/// Device-level motion while grabbed: accumulates deltas without moving `x/y`.
pub fn grabbed_motion(dx: f32, dy: f32) {
    add_delta(&INPUT.mouse_dx, dx);
    add_delta(&INPUT.mouse_dy, dy);
    let (x, y) = cursor();
    push_mouse(MouseRec { x, y, dx, dy, timestamp: timestamp(), ..MouseRec::default() });
}

/// Grab transition: SDL's relative mode resets its delta accumulators, so the
/// first `getDX` after re-grabbing is clean. Without this, every ungrabbed
/// `CursorMoved` piled into the accumulator lands as one camera snap.
pub fn clear_deltas() {
    INPUT.mouse_dx.store(0, Ordering::Relaxed);
    INPUT.mouse_dy.store(0, Ordering::Relaxed);
}

fn cursor() -> (f32, f32) {
    let xy = INPUT.mouse_xy.load(Ordering::Relaxed);
    (f32::from_bits((xy >> 32) as u32), f32::from_bits(xy as u32))
}

fn add_delta(slot: &AtomicI32, v: f32) {
    let _ = slot.try_update(Ordering::Relaxed, Ordering::Relaxed, |old| {
        Some((f32::from_bits(old as u32) + v).to_bits() as i32)
    });
}

pub fn focused(on: bool) {
    flag(F_FOCUSED, on);
    if !on {
        // SDL synthesizes key-ups on focus loss; match it so held keys can't stick.
        for (idx, slot) in INPUT.key_states.iter().enumerate() {
            let held = slot.swap(0, Ordering::Relaxed);
            for bit in 0..64 {
                if held >> bit & 1 != 0 {
                    push_key(KeyRec {
                        scancode: (idx * 64 + bit) as i32,
                        key: 0,
                        mods: 0,
                        flags: 0,
                        character: 0,
                        _pad: 0,
                        timestamp: timestamp(),
                    });
                }
            }
        }
        INPUT.buttons.store(0, Ordering::Relaxed);
    }
}

pub fn inside(on: bool) {
    flag(F_INSIDE, on);
}

pub fn close_requested() {
    flag(F_CLOSE, true);
}

pub fn resized(w: u32, h: u32) {
    INPUT.size.store((w as u64) << 32 | h as u64, Ordering::Relaxed);
    INPUT.edge.fetch_or(E_RESIZED, Ordering::Relaxed);
}

pub fn moved(x: i32, y: i32) {
    INPUT.pos.store((x as u64 & 0xFFFF_FFFF) << 32 | (y as u64 & 0xFFFF_FFFF), Ordering::Relaxed);
}

/// Reflects a state bit Java reads back (`F_FULLSCREEN`/`F_RESIZABLE`).
pub fn state_flag(bit: u64, on: bool) {
    flag(bit, on);
}

pub fn window_up() {
    flag(F_WINDOW_UP, true);
}

pub fn text_input_active(on: bool) {
    flag(F_TEXT_INPUT, on);
}

// ---------------------------------------------------------------------------
// Consumer side of the command ring (Java → Rust), applied on the render thread
// ---------------------------------------------------------------------------

/// One decoded command, applied by the caller via winit.
#[derive(Clone, Copy, Debug)]
pub enum Command {
    Grab(bool),
    CursorVisible(bool),
    CursorPos(f32, f32),
    TextInput(bool),
    /// Title bytes length in `INPUT.title`.
    Title(u64),
    Size(i32, i32),
    Pos(i32, i32),
    Fullscreen(bool),
    Resizable(bool),
    /// Image count (≤4), `[w,h]` dims per image, byte length in `INPUT.icon`,
    /// and the ring index to echo back through `icon_done` once applied.
    Icon(u32, [u32; 8], u64, u64),
    Vsync(bool),
    /// Make the window visible (it is created hidden), with its client area at
    /// `[x, y, width, height]` — the game window's own rect — when width > 0.
    Show([i32; 4]),
}

/// Drains every pending command into `apply`. Returns how many were consumed.
pub fn drain_commands(mut apply: impl FnMut(Command)) -> u32 {
    let read = INPUT.cmd_read.load(Ordering::Acquire);
    let write = INPUT.cmd_write.load(Ordering::Acquire);
    let mut n = 0u32;
    // SAFETY: sole consumer; records below `write` are stable under the acquire load.
    for i in read..write {
        let cmd = unsafe { (*INPUT.cmds.get())[(i % CMD_CAP as u64) as usize] };
        let on = cmd.a != 0;
        let command = match cmd.op {
            CMD_GRAB => Command::Grab(on),
            CMD_CURSOR_VISIBLE => Command::CursorVisible(on),
            CMD_CURSOR_POS => Command::CursorPos(cmd.c, cmd.d),
            CMD_TEXT_INPUT => Command::TextInput(on),
            CMD_TITLE => Command::Title(cmd.len),
            CMD_SIZE => Command::Size(cmd.a, cmd.b),
            CMD_POS => Command::Pos(cmd.a, cmd.b),
            CMD_FULLSCREEN => Command::Fullscreen(on),
            CMD_RESIZABLE => Command::Resizable(on),
            CMD_ICON => Command::Icon(cmd.a as u32, cmd.icon_dims, cmd.len, i),
            CMD_VSYNC => Command::Vsync(on),
            CMD_SHOW => Command::Show(std::array::from_fn(|i| cmd.icon_dims[i] as i32)),
            _ => continue,
        };
        apply(command);
        n += 1;
    }
    INPUT.cmd_read.store(write, Ordering::Release);
    n
}

/// The title bytes for a consumed `Command::Title`.
pub fn title_bytes(len: usize) -> Vec<u8> {
    let len = len.min(TITLE_CAP);
    // SAFETY: read only after the TITLE command was consumed, before ack.
    unsafe { (&*INPUT.title.get())[..len].to_vec() }
}

/// The icon pixel bytes for a consumed `Command::Icon`.
pub fn icon_bytes(len: usize) -> Vec<u8> {
    let len = len.min(ICON_CAP);
    // SAFETY: read only after the ICON command was consumed, before ack.
    unsafe { (&*INPUT.icon.get())[..len].to_vec() }
}

/// Acknowledges the last ICON command so Java may reuse the slot.
pub fn icon_done(seq: u64) {
    INPUT.icon_ack.store(seq, Ordering::Release);
}

/// Publishes the current monitor's video modes for `videoModes()`.
#[cfg(windows)]
pub fn publish_video_modes(monitor: &winit::monitor::MonitorHandle) {
    let mut n = 0usize;
    // SAFETY: sole writer; Java only reads entries below `mode_count`.
    let modes = unsafe { &mut *INPUT.modes.get() };
    for mode in monitor.video_modes() {
        if n >= modes.len() {
            break;
        }
        let size = mode.size();
        modes[n] = ((size.width as u64) << 48)
            | ((size.height as u64) << 32)
            | ((mode.bit_depth() as u64) << 16)
            | (mode.refresh_rate_millihertz() as u64 / 1000);
        n += 1;
    }
    INPUT.mode_count.store(n as u64, Ordering::Release);
}

/// No modes to enumerate outside Windows builds; Java degrades to the window size.
#[cfg(not(windows))]
pub fn publish_video_modes(_monitor: &winit::monitor::MonitorHandle) {}

// ---------------------------------------------------------------------------
// winit → SDL scancode table
// ---------------------------------------------------------------------------

/// SDL scancode for a winit `KeyCode` (USB-position semantics — both tables
/// derive from the same HID usage ids). 0 = unmapped.
pub fn sdl_scancode(code: winit::keyboard::KeyCode) -> i32 {
    use winit::keyboard::KeyCode as K;
    match code {
        K::KeyA => 4, K::KeyB => 5, K::KeyC => 6, K::KeyD => 7, K::KeyE => 8,
        K::KeyF => 9, K::KeyG => 10, K::KeyH => 11, K::KeyI => 12, K::KeyJ => 13,
        K::KeyK => 14, K::KeyL => 15, K::KeyM => 16, K::KeyN => 17, K::KeyO => 18,
        K::KeyP => 19, K::KeyQ => 20, K::KeyR => 21, K::KeyS => 22, K::KeyT => 23,
        K::KeyU => 24, K::KeyV => 25, K::KeyW => 26, K::KeyX => 27, K::KeyY => 28,
        K::KeyZ => 29,
        K::Digit1 => 30, K::Digit2 => 31, K::Digit3 => 32, K::Digit4 => 33,
        K::Digit5 => 34, K::Digit6 => 35, K::Digit7 => 36, K::Digit8 => 37,
        K::Digit9 => 38, K::Digit0 => 39,
        K::Enter => 40, K::Escape => 41, K::Backspace => 42, K::Tab => 43,
        K::Space => 44, K::Minus => 45, K::Equal => 46, K::BracketLeft => 47,
        K::BracketRight => 48, K::Backslash => 49, K::Semicolon => 51,
        K::Quote => 52, K::Backquote => 53, K::Comma => 54, K::Period => 55,
        K::Slash => 56, K::CapsLock => 57,
        K::F1 => 58, K::F2 => 59, K::F3 => 60, K::F4 => 61, K::F5 => 62,
        K::F6 => 63, K::F7 => 64, K::F8 => 65, K::F9 => 66, K::F10 => 67,
        K::F11 => 68, K::F12 => 69, K::F13 => 104, K::F14 => 105, K::F15 => 106,
        K::F16 => 107, K::F17 => 108, K::F18 => 109, K::F19 => 110, K::F20 => 111,
        K::F21 => 112, K::F22 => 113, K::F23 => 114, K::F24 => 115,
        K::PrintScreen => 70, K::ScrollLock => 71, K::Pause => 72,
        K::Insert => 73, K::Home => 74, K::PageUp => 75, K::Delete => 76,
        K::End => 77, K::PageDown => 78, K::ArrowRight => 79, K::ArrowLeft => 80,
        K::ArrowDown => 81, K::ArrowUp => 82,
        K::NumLock => 83, K::NumpadDivide => 84, K::NumpadMultiply => 85,
        K::NumpadSubtract => 86, K::NumpadAdd => 87, K::NumpadEnter => 88,
        K::Numpad1 => 89, K::Numpad2 => 90, K::Numpad3 => 91, K::Numpad4 => 92,
        K::Numpad5 => 93, K::Numpad6 => 94, K::Numpad7 => 95, K::Numpad8 => 96,
        K::Numpad9 => 97, K::Numpad0 => 98, K::NumpadDecimal => 99,
        K::IntlBackslash => 100, K::ContextMenu => 101,
        K::NumpadEqual => 103, K::NumpadComma => 133,
        K::NumpadParenLeft => 182, K::NumpadParenRight => 183,
        K::NumpadBackspace => 187,
        K::ControlLeft => 224, K::ShiftLeft => 225, K::AltLeft => 226,
        K::SuperLeft => 227, K::ControlRight => 228, K::ShiftRight => 229,
        K::AltRight => 230, K::SuperRight => 231,
        K::AudioVolumeMute => 127, K::AudioVolumeUp => 128, K::AudioVolumeDown => 129,
        K::MediaTrackNext => 258, K::MediaTrackPrevious => 259, K::MediaStop => 260,
        K::MediaPlayPause => 261, K::MediaSelect => 263,
        K::BrowserSearch => 268, K::BrowserHome => 269, K::BrowserBack => 270,
        K::BrowserForward => 271, K::BrowserStop => 272, K::BrowserRefresh => 273,
        K::BrowserFavorites => 274,
        K::Eject => 281, K::Sleep => 282,
        K::LaunchApp1 => 283, K::LaunchApp2 => 284,
        K::Lang1 => 144, K::Lang2 => 145, K::Lang3 => 146, K::Lang4 => 147,
        K::Lang5 => 148,
        K::NonConvert => 148, K::Convert => 144,
        K::KanaMode => 146, K::IntlRo => 135, K::IntlYen => 137,
        _ => 0,
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::mem::offset_of;
    use std::sync::{Mutex, OnceLock};

    #[test]
    fn layout_is_stable() {
        assert_eq!(offset_of!(InputBlock, abi), 0);
        assert_eq!(offset_of!(InputBlock, flags), 8);
        assert_eq!(offset_of!(InputBlock, size), 16);
        assert_eq!(offset_of!(InputBlock, pos), 24);
        assert_eq!(offset_of!(InputBlock, mouse_xy), 32);
        assert_eq!(offset_of!(InputBlock, mouse_dx), 40);
        assert_eq!(offset_of!(InputBlock, mouse_dy), 44);
        assert_eq!(offset_of!(InputBlock, mouse_wheel), 48);
        assert_eq!(offset_of!(InputBlock, edge), 56);
        assert_eq!(offset_of!(InputBlock, buttons), 64);
        assert_eq!(offset_of!(InputBlock, key_states), 72);
        assert_eq!(offset_of!(InputBlock, key_write), 136);
        assert_eq!(offset_of!(InputBlock, key_read), 144);
        assert_eq!(offset_of!(InputBlock, mouse_write), 152);
        assert_eq!(offset_of!(InputBlock, mouse_read), 160);
        assert_eq!(offset_of!(InputBlock, cmd_write), 168);
        assert_eq!(offset_of!(InputBlock, cmd_read), 176);
        assert_eq!(offset_of!(InputBlock, icon_ack), 184);
        assert_eq!(offset_of!(InputBlock, title), 192);
        assert_eq!(offset_of!(InputBlock, keys), 448);
        // Strides include repr(C) padding; `RustWindowBridge` mirrors them.
        assert_eq!(size_of::<KeyRec>(), 32);
        assert_eq!(size_of::<MouseRec>(), 40);
        assert_eq!(size_of::<CmdRec>(), 64);
        assert_eq!(offset_of!(InputBlock, mice), 448 + 32 * KEY_CAP);
        assert_eq!(offset_of!(InputBlock, cmds), 448 + 32 * KEY_CAP + 40 * MOUSE_CAP);
        assert_eq!(offset_of!(InputBlock, icon), 448 + 32 * KEY_CAP + 40 * MOUSE_CAP + 64 * CMD_CAP);
        assert_eq!(
            offset_of!(InputBlock, mode_count),
            448 + 32 * KEY_CAP + 40 * MOUSE_CAP + 64 * CMD_CAP + ICON_CAP
        );
    }

    #[test]
    fn ctrl_character_matches_lwjgl_semantics() {
        assert_eq!(ctrl_character(4), 1); // A → ^A
        assert_eq!(ctrl_character(29), 26); // Z → ^Z
        assert_eq!(ctrl_character(41), 0); // Escape has no ctrl char
    }

    #[test]
    fn sdl_keycode_formula() {
        // Printable: ASCII; non-printable: scancode | 0x40000000.
        assert_eq!(4 | 0x4000_0000, 0x4000_0004);
    }

    fn with_key_ring(f: impl FnOnce() -> Vec<u16>) -> Vec<u16> {
        static KEY_RING_LOCK: OnceLock<Mutex<()>> = OnceLock::new();
        let _guard = KEY_RING_LOCK.get_or_init(|| Mutex::new(())).lock().unwrap();
        let wr = INPUT.key_write.swap(0, Ordering::Relaxed);
        INPUT.key_read.store(0, Ordering::Relaxed);
        let chars = f();
        INPUT.key_write.store(wr, Ordering::Relaxed);
        chars
    }

    fn drain_chars() -> Vec<u16> {
        let n = INPUT.key_write.load(Ordering::Relaxed) as usize;
        let keys: &[KeyRec] = unsafe { &*INPUT.keys.get() };
        keys[..n].iter().map(|r| r.character).collect()
    }

    #[test]
    fn text_first_unit_fills_press_slot_not_synthetic() {
        // Text input on (press carries no char): first unit merges into the press.
        let chars = with_key_ring(|| {
            key_event(4, 0, Some("e"), true, false);
            drain_chars()
        });
        assert_eq!(chars, vec![b'e' as u16]);
    }

    #[test]
    fn text_first_unit_consumed_when_press_has_char() {
        // Text input off: winit still supplies `text`, but the press already
        // carries the char via `logical_key` — emitting it again as a synthetic
        // event doubled typed characters in chat.
        let chars = with_key_ring(|| {
            key_event(4, b'e' as u16, Some("e"), true, false);
            drain_chars()
        });
        assert_eq!(chars, vec![b'e' as u16]);
    }

    #[test]
    fn text_extra_units_become_synthetic() {
        // Multi-unit text (IME commit): first merges, rest are synthetic events.
        let chars = with_key_ring(|| {
            key_event(0, 0, Some("abc"), true, false);
            drain_chars()
        });
        assert_eq!(chars, vec![b'a' as u16, b'b' as u16, b'c' as u16]);
    }
}
