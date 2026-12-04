//! Camera and per-frame view state shared through memory instead of calls.
//!
//! Java gets a pointer to [`CAMERA`] once (`rv_camera_block`) and writes it every frame
//! with a seqlock: bump `seq` to odd, store the fields, bump `seq` to even. The render
//! thread reads a consistent snapshot without locks or FFI calls. All fields are atomics,
//! so concurrent access is well-defined on both sides.
//!
//! Layout (392 bytes, must match `NativeRender.CAMERA_LAYOUT`):
//! `u32 seq, u32 pad, f64 x, f64 y, f64 z, f32 yaw, f32 pitch, f32 fov, f32 view_distance,
//! f32 fog_r, fog_g, fog_b, u32 pad, f32 lightmap_params[24], f32 sky[19], u32 pad, f32 view[16], f32 offset[3], u32 pad`
//! (sky layout in [`Sky`]). The fog colour is vanilla's
//! (`EntityRenderer.fogColorRed/Green/Blue`, also its clear colour); the lightmap params are
//! the scalars `updateLightmap` reads (sun brightness, flicker, dimension table, …) and Rust
//! regenerates the 256 texels itself — see [`crate::lightmap`].

use std::sync::atomic::{AtomicU32, AtomicU64, Ordering, fence};

use glam::{DVec3, Mat4, Vec3};

use crate::Camera;

#[repr(C)]
pub struct SharedCamera {
    seq: AtomicU32,
    _pad: u32,
    x: AtomicU64,
    y: AtomicU64,
    z: AtomicU64,
    yaw: AtomicU32,
    pitch: AtomicU32,
    fov: AtomicU32,
    view_distance: AtomicU32,
    fog: [AtomicU32; 3],
    _pad2: u32,
    lightmap_params: [AtomicU32; crate::lightmap::PARAMS],
    sky: [AtomicU32; SKY_FLOATS],
    _pad3: u32,
    view: [AtomicU32; 16],
    offset: [AtomicU32; 3],
    _pad4: u32,
    world_fog: [AtomicU32; 8],
    sky_fog: [AtomicU32; 8],
    /// Rust→Java word: debug-window surface size packed `width << 32 | height`.
    /// Java's seqlock writes never touch it; 0 until the surface is configured.
    surface_size: AtomicU64,
}

const SKY_FLOATS: usize = 19;
const _: () = assert!(size_of::<SharedCamera>() == 392);

/// Pre-first-frame lightmap params (overworld noon); Java overwrites them with
/// the live scalars on its first publish.
const fn default_lightmap_params() -> [AtomicU32; crate::lightmap::PARAMS] {
    let p = crate::lightmap::default_params();
    let mut out = [const { AtomicU32::new(0) }; crate::lightmap::PARAMS];
    let mut i = 0;
    while i < crate::lightmap::PARAMS {
        out[i] = AtomicU32::new(p[i].to_bits());
        i += 1;
    }
    out
}

pub fn view_rotation(yaw: f32, pitch: f32) -> Mat4 {
    Mat4::from_rotation_x(pitch.to_radians()) * Mat4::from_rotation_y((yaw + 180.0).to_radians())
}

/// What vanilla's `renderSky` / `renderClouds` read each frame (`NativeRender.SKY_FLOATS`).
#[derive(Clone, Copy, Debug, Default)]
pub struct Sky(pub [f32; SKY_FLOATS]);

impl Sky {
    pub fn celestial_angle(&self) -> f32 { self.0[0] }
    pub fn sky_color(&self) -> [f32; 3] { [self.0[1], self.0[2], self.0[3]] }
    /// `calcSunriseSunsetColors`, `None` outside sunrise/sunset.
    pub fn sunrise(&self) -> Option<[f32; 4]> { (self.0[7] > 0.0).then(|| [self.0[4], self.0[5], self.0[6], self.0[7]]) }
    pub fn star_brightness(&self) -> f32 { self.0[8] }
    pub fn rain(&self) -> f32 { self.0[9] }
    pub fn moon_phase(&self) -> u32 { self.0[10] as u32 }
    pub fn cloud_color(&self) -> [f32; 3] { [self.0[11], self.0[12], self.0[13]] }
    pub fn cloud_time(&self) -> f64 { f64::from(self.0[14]) }
    pub fn cloud_height(&self) -> f32 { self.0[15] }
    /// Eye height above `World.getHorizon` (below 0: the dark lower sky is drawn).
    pub fn above_horizon(&self) -> f64 { f64::from(self.0[16]) }
    pub fn flags(&self) -> u32 { self.0[17] as u32 }
    pub fn eye_height(&self) -> f32 { self.0[18] }
}

const fn fog_sentinel() -> [AtomicU32; 8] {
    let mut out = [const { AtomicU32::new(0) }; 8];
    out[0] = AtomicU32::new((-1f32).to_bits());
    out
}

impl SharedCamera {
    const fn new() -> Self {
        Self {
            seq: AtomicU32::new(0),
            _pad: 0,
            x: AtomicU64::new(0),
            y: AtomicU64::new(0),
            z: AtomicU64::new(0),
            yaw: AtomicU32::new(0),
            pitch: AtomicU32::new(0),
            fov: AtomicU32::new(70f32.to_bits()),
            view_distance: AtomicU32::new(192f32.to_bits()),
            fog: [const { AtomicU32::new(0) }; 3],
            _pad2: 0,
            lightmap_params: default_lightmap_params(),
            sky: [const { AtomicU32::new(0) }; SKY_FLOATS],
            _pad3: 0,
            view: [
                AtomicU32::new((-1f32).to_bits()), AtomicU32::new(0), AtomicU32::new(0), AtomicU32::new(0),
                AtomicU32::new(0), AtomicU32::new(1f32.to_bits()), AtomicU32::new(0), AtomicU32::new(0),
                AtomicU32::new(0), AtomicU32::new(0), AtomicU32::new((-1f32).to_bits()), AtomicU32::new(0),
                AtomicU32::new(0), AtomicU32::new(0), AtomicU32::new(0), AtomicU32::new(1f32.to_bits()),
            ],
            offset: [const { AtomicU32::new(0) }; 3],
            _pad4: 0,
            // -1 mode: unpublished sentinel until Java captures real GL fog.
            world_fog: fog_sentinel(),
            sky_fog: fog_sentinel(),
            surface_size: AtomicU64::new(0),
        }
    }

    /// Consistent snapshot; retries while a write is in progress.
    pub fn read(&self) -> Camera {
        loop {
            let before = self.seq.load(Ordering::Acquire);
            if before & 1 == 1 {
                std::hint::spin_loop();
                continue;
            }
            let f = |a: &AtomicU32| f32::from_bits(a.load(Ordering::Relaxed));
            let camera = Camera {
                pos: DVec3::new(
                    f64::from_bits(self.x.load(Ordering::Relaxed)),
                    f64::from_bits(self.y.load(Ordering::Relaxed)),
                    f64::from_bits(self.z.load(Ordering::Relaxed)),
                ),
                yaw: f(&self.yaw),
                pitch: f(&self.pitch),
                fov: f(&self.fov),
                view_distance: f(&self.view_distance),
                fog: [f(&self.fog[0]), f(&self.fog[1]), f(&self.fog[2])],
                lightmap_params: std::array::from_fn(|i| f(&self.lightmap_params[i])),
                sky: Sky(std::array::from_fn(|i| f(&self.sky[i]))),
                view: Mat4::from_cols_array(&std::array::from_fn(|i| f(&self.view[i]))),
                offset: Vec3::from_array(std::array::from_fn(|i| f(&self.offset[i]))),
                world_fog: crate::fog::Fog::from_raw(std::array::from_fn(|i| f(&self.world_fog[i]))),
                sky_fog: crate::fog::Fog::from_raw(std::array::from_fn(|i| f(&self.sky_fog[i]))),
            };
            fence(Ordering::Acquire);
            if self.seq.load(Ordering::Relaxed) == before {
                return camera;
            }
        }
    }

    /// Rust-side writer with the same protocol Java uses (tests only).
    #[cfg(test)]
    fn write(&self, c: &Camera) {
        let seq = self.seq.load(Ordering::Relaxed);
        self.seq.store(seq.wrapping_add(1), Ordering::Relaxed);
        fence(Ordering::Release);
        self.x.store(c.pos.x.to_bits(), Ordering::Relaxed);
        self.y.store(c.pos.y.to_bits(), Ordering::Relaxed);
        self.z.store(c.pos.z.to_bits(), Ordering::Relaxed);
        self.yaw.store(c.yaw.to_bits(), Ordering::Relaxed);
        self.pitch.store(c.pitch.to_bits(), Ordering::Relaxed);
        self.fov.store(c.fov.to_bits(), Ordering::Relaxed);
        self.view_distance.store(c.view_distance.to_bits(), Ordering::Relaxed);
        for (dst, src) in self.fog.iter().zip(c.fog) {
            dst.store(src.to_bits(), Ordering::Relaxed);
        }
        for (dst, src) in self.lightmap_params.iter().zip(c.lightmap_params) {
            dst.store(src.to_bits(), Ordering::Relaxed);
        }
        for (dst, src) in self.sky.iter().zip(c.sky.0) {
            dst.store(src.to_bits(), Ordering::Relaxed);
        }
        for (dst, src) in self.view.iter().zip(c.view.to_cols_array()) {
            dst.store(src.to_bits(), Ordering::Relaxed);
        }
        for (dst, src) in self.offset.iter().zip(c.offset.to_array()) {
            dst.store(src.to_bits(), Ordering::Relaxed);
        }
        let fog_raw = |fog: Option<crate::fog::Fog>| fog.map_or_else(|| [-1.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0], crate::fog::Fog::raw);
        for (dst, src) in self.world_fog.iter().zip(fog_raw(c.world_fog)) {
            dst.store(src.to_bits(), Ordering::Relaxed);
        }
        for (dst, src) in self.sky_fog.iter().zip(fog_raw(c.sky_fog)) {
            dst.store(src.to_bits(), Ordering::Relaxed);
        }
        self.seq.store(seq.wrapping_add(2), Ordering::Release);
    }
}

pub static CAMERA: SharedCamera = SharedCamera::new();

/// Publishes the debug window's surface size for Java (`NativeRender.surfaceSize`).
/// Once the GL window stops being the GUI layout authority, Java sizes
/// `ScaledResolution` from this instead of the Minecraft framebuffer.
pub fn set_surface_size(width: u32, height: u32) {
    CAMERA.surface_size.store((u64::from(width) << 32) | u64::from(height), Ordering::Relaxed);
}

impl Default for Camera {
    fn default() -> Self {
        Self {
            pos: DVec3::ZERO,
            yaw: 0.0,
            pitch: 0.0,
            fov: 70.0,
            view_distance: 192.0,
            fog: [0.62, 0.75, 1.0],
            lightmap_params: crate::lightmap::default_params(),
            sky: Sky::default(),
            view: view_rotation(0.0, 0.0),
            offset: Vec3::ZERO,
            world_fog: None,
            sky_fog: None,
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::mem::offset_of;

    #[test]
    fn layout_matches_java() {
        assert_eq!(offset_of!(SharedCamera, x), 8);
        assert_eq!(offset_of!(SharedCamera, z), 24);
        assert_eq!(offset_of!(SharedCamera, yaw), 32);
        assert_eq!(offset_of!(SharedCamera, view_distance), 44);
        assert_eq!(offset_of!(SharedCamera, fog), 48);
        assert_eq!(offset_of!(SharedCamera, lightmap_params), 64);
        assert_eq!(offset_of!(SharedCamera, sky), 160);
        assert_eq!(offset_of!(SharedCamera, view), 240);
        assert_eq!(offset_of!(SharedCamera, offset), 304);
        assert_eq!(offset_of!(SharedCamera, world_fog), 320);
        assert_eq!(offset_of!(SharedCamera, sky_fog), 352);
        assert_eq!(size_of::<SharedCamera>(), 392);
    }

    /// Raw shared-memory image written by CameraBridgeCheck: the published fog
    /// snapshots at offsets 1248/1280 must come back as the same `Fog` values.
    #[test]
    #[ignore = "run Gradle entityBridgeCheck first"]
    fn camera_environment_fixture_reads_fog() {
        let bytes = std::fs::read(concat!(env!("CARGO_MANIFEST_DIR"), "/../build/bridge-check/camera-environment.bin")).unwrap();
        assert_eq!(bytes.len(), 392);
        let mut shared = SharedCamera::new();
        // Fixture contains only scalar/atomic scalar fields. Copy into correctly aligned,
        // exclusively owned storage before any atomic access.
        unsafe {
            std::ptr::copy_nonoverlapping(bytes.as_ptr(),
                (&mut shared as *mut SharedCamera).cast::<u8>(), size_of::<SharedCamera>());
        }
        let camera = shared.read();
        assert_eq!(camera.world_fog, Some(crate::fog::Fog {
            params: [2.0, 0.0, 64.0, 0.1], color: [0.2, 0.3, 0.4, 1.0] }));
        assert_eq!(camera.sky_fog, Some(crate::fog::Fog {
            params: [1.0, 0.0, 192.0, 0.0], color: [0.6, 0.7, 0.8, 0.0] }));
        assert_eq!(camera.lightmap_params[0], 1.0);
    }

    #[test]
    fn concurrent_reads_never_tear() {
        let shared = SharedCamera::new();
        shared.write(&Camera { yaw: 0.0, view_distance: 0.0, fog: [0.0; 3], lightmap_params: [0.0; crate::lightmap::PARAMS], ..Camera::default() });
        std::thread::scope(|s| {
            s.spawn(|| {
                for i in 0..20_000u32 {
                    let v = f64::from(i);
                    shared.write(&Camera {
                        pos: DVec3::splat(v),
                        yaw: i as f32,
                        pitch: i as f32,
                        fov: i as f32,
                        view_distance: i as f32,
                        fog: [i as f32; 3],
                        lightmap_params: [i as f32; crate::lightmap::PARAMS],
                        sky: Sky::default(),
                        view: view_rotation(i as f32, i as f32),
                        offset: Vec3::splat(i as f32),
                        world_fog: None,
                        sky_fog: None,
                    });
                }
            });
            for _ in 0..20_000 {
                let c = shared.read();
                assert!(c.pos.x == c.pos.y && c.pos.y == c.pos.z && c.pos.x as f32 == c.yaw && c.yaw == c.view_distance);
                assert!(c.lightmap_params.iter().all(|&l| l == c.lightmap_params[0]) && c.fog[0] == c.yaw && c.lightmap_params[0] == c.yaw);
                assert_eq!(c.view, view_rotation(c.yaw, c.pitch));
                assert_eq!(c.offset, Vec3::splat(c.yaw));
            }
        });
    }
}
