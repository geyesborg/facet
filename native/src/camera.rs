//! Camera shared through memory instead of calls.
//!
//! Java gets a pointer to [`CAMERA`] once (`rv_camera_block`) and writes it every frame
//! with a seqlock: bump `seq` to odd, store the fields, bump `seq` to even. The render
//! thread reads a consistent snapshot without locks or FFI calls. All fields are atomics,
//! so concurrent access is well-defined on both sides.
//!
//! Layout (48 bytes, must match `NativeRender.CAMERA_LAYOUT`):
//! `u32 seq, u32 pad, f64 x, f64 y, f64 z, f32 yaw, f32 pitch, f32 fov, f32 view_distance`.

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
}

const _: () = assert!(size_of::<SharedCamera>() == 48);

pub static CAMERA: SharedCamera = SharedCamera {
    seq: AtomicU32::new(0),
    _pad: 0,
    x: AtomicU64::new(0),
    y: AtomicU64::new(0),
    z: AtomicU64::new(0),
    yaw: AtomicU32::new(0),
    pitch: AtomicU32::new(0),
    fov: AtomicU32::new(70f32.to_bits()),
    view_distance: AtomicU32::new(192f32.to_bits()),
};

impl SharedCamera {
    /// Consistent snapshot; retries while a write is in progress.
    pub fn read(&self) -> Camera {
        loop {
            let before = self.seq.load(Ordering::Acquire);
            if before & 1 == 1 {
                std::hint::spin_loop();
                continue;
            }
            let camera = Camera {
                pos: DVec3::new(
                    f64::from_bits(self.x.load(Ordering::Relaxed)),
                    f64::from_bits(self.y.load(Ordering::Relaxed)),
                    f64::from_bits(self.z.load(Ordering::Relaxed)),
                ),
                yaw: f32::from_bits(self.yaw.load(Ordering::Relaxed)),
                pitch: f32::from_bits(self.pitch.load(Ordering::Relaxed)),
                fov: f32::from_bits(self.fov.load(Ordering::Relaxed)),
                view_distance: f32::from_bits(self.view_distance.load(Ordering::Relaxed)),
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
        self.seq.store(seq.wrapping_add(2), Ordering::Release);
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
    }

    #[test]
    fn concurrent_reads_never_tear() {
        let shared = SharedCamera {
            seq: AtomicU32::new(0),
            _pad: 0,
            x: AtomicU64::new(0),
            y: AtomicU64::new(0),
            z: AtomicU64::new(0),
            yaw: AtomicU32::new(0),
            pitch: AtomicU32::new(0),
            fov: AtomicU32::new(0),
            view_distance: AtomicU32::new(0),
        };
        std::thread::scope(|s| {
            s.spawn(|| {
                for i in 0..200_000u32 {
                    let v = f64::from(i);
                    shared.write(&Camera {
                        pos: DVec3::splat(v),
                        yaw: i as f32,
                        pitch: i as f32,
                        fov: i as f32,
                        view_distance: i as f32,
                    });
                }
            });
            for _ in 0..200_000 {
                let c = shared.read();
                assert!(c.pos.x == c.pos.y && c.pos.y == c.pos.z && c.pos.x as f32 == c.yaw && c.yaw == c.view_distance);
            }
        });
    }
}
