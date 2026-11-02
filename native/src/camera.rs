//! Camera and per-frame view state shared through memory instead of calls.
//!
//! Java gets a pointer to [`CAMERA`] once (`rv_camera_block`) and writes it every frame
//! with a seqlock: bump `seq` to odd, store the fields, bump `seq` to even. The render
//! thread reads a consistent snapshot without locks or FFI calls. All fields are atomics,
//! so concurrent access is well-defined on both sides.
//!
//! Layout (1088 bytes, must match `NativeRender.CAMERA_LAYOUT`):
//! `u32 seq, u32 pad, f64 x, f64 y, f64 z, f32 yaw, f32 pitch, f32 fov, f32 view_distance,
//! f32 fog_r, fog_g, fog_b, u32 pad, u32 lightmap[256], f32 sky[19], u32 pad` (sky layout in
//! [`Sky`]). The fog colour is vanilla's
//! (`EntityRenderer.fogColorRed/Green/Blue`, also its clear colour) and the lightmap is
//! vanilla's `lightmapColors` (`0xAARRGGBB`, index `sky * 16 + block`), copied as-is.

use std::sync::atomic::{AtomicU32, AtomicU64, Ordering, fence};

use glam::DVec3;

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
    lightmap: [AtomicU32; 256],
    sky: [AtomicU32; SKY_FLOATS],
    _pad3: u32,
}

const SKY_FLOATS: usize = 19;
const _: () = assert!(size_of::<SharedCamera>() == 1168);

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
            // Until Java's first frame: full brightness.
            lightmap: [const { AtomicU32::new(0xFFFF_FFFF) }; 256],
            sky: [const { AtomicU32::new(0) }; SKY_FLOATS],
            _pad3: 0,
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
                lightmap: std::array::from_fn(|i| self.lightmap[i].load(Ordering::Relaxed)),
                sky: Sky(std::array::from_fn(|i| f(&self.sky[i]))),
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
        for (dst, &src) in self.lightmap.iter().zip(&c.lightmap) {
            dst.store(src, Ordering::Relaxed);
        }
        self.seq.store(seq.wrapping_add(2), Ordering::Release);
    }
}

pub static CAMERA: SharedCamera = SharedCamera::new();

impl Default for Camera {
    fn default() -> Self {
        Self {
            pos: DVec3::ZERO,
            yaw: 0.0,
            pitch: 0.0,
            fov: 70.0,
            view_distance: 192.0,
            fog: [0.62, 0.75, 1.0],
            lightmap: [0xFFFF_FFFF; 256],
            sky: Sky::default(),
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
        assert_eq!(offset_of!(SharedCamera, lightmap), 64);
        assert_eq!(offset_of!(SharedCamera, sky), 1088);
    }

    #[test]
    fn concurrent_reads_never_tear() {
        let shared = SharedCamera::new();
        shared.write(&Camera { yaw: 0.0, view_distance: 0.0, fog: [0.0; 3], lightmap: [0; 256], ..Camera::default() });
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
                        lightmap: [i; 256],
                        sky: Sky::default(),
                    });
                }
            });
            for _ in 0..20_000 {
                let c = shared.read();
                assert!(c.pos.x == c.pos.y && c.pos.y == c.pos.z && c.pos.x as f32 == c.yaw && c.yaw == c.view_distance);
                assert!(c.lightmap.iter().all(|&l| l == c.lightmap[0]) && c.fog[0] == c.yaw && c.lightmap[0] as f32 == c.yaw);
            }
        });
    }
}
