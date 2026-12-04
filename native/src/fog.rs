//! Fixed-function fog parity: GL_LINEAR/EXP/EXP2 with eye-plane or radial
//! distance, shared by terrain, sky, and entities. Published as an 8-float
//! snapshot through the shared camera; `-1` mode is the unpublished sentinel
//! (0 is a meaningful "disabled" value, not "absent").

#[repr(C)]
#[derive(Clone, Copy, Debug, Default, PartialEq, bytemuck::Pod, bytemuck::Zeroable)]
pub struct Fog {
    /// mode: 0 off / 1 linear / 2 EXP / 3 EXP2; start, end, density.
    pub params: [f32; 4],
    /// RGB + coordinate mode: 0 eye-plane absolute, 1 eye radial.
    pub color: [f32; 4],
}

impl Fog {
    /// From a published `[f32; 8]`: mode 0..=3, non-negative density, coord flag 0/1.
    pub fn from_raw(raw: [f32; 8]) -> Option<Self> {
        (raw.iter().all(|v| v.is_finite())
            && matches!(raw[0], 0.0 | 1.0 | 2.0 | 3.0)
            && raw[3] >= 0.0
            && matches!(raw[7], 0.0 | 1.0))
            .then(|| Self { params: raw[..4].try_into().unwrap(), color: raw[4..].try_into().unwrap() })
    }

    pub fn linear(start: f32, end: f32, color: [f32; 3]) -> Self {
        Self { params: [1.0, start, end, 0.0], color: [color[0], color[1], color[2], 1.0] }
    }

    pub fn disabled() -> Self {
        Self { params: [0.0; 4], color: [0.0; 4] }
    }

    pub fn raw(self) -> [f32; 8] {
        [
            self.params[0], self.params[1], self.params[2], self.params[3],
            self.color[0], self.color[1], self.color[2], self.color[3],
        ]
    }
}

// Shared WGSL fog math (`fog.wgsl`): prefixed via `concat!(include_str!("fog.wgsl"), ...)`
// at each shader site — const concat requires the literal there.

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn from_raw_validates_the_snapshot() {
        let linear = Fog::linear(4.0, 64.0, [0.2, 0.3, 0.4]);
        assert_eq!(Fog::from_raw(linear.raw()), Some(linear));
        // All modes are meaningful; 0 is a real "off", not "missing".
        for mode in 0..4 {
            let mut raw = linear.raw();
            raw[0] = mode as f32;
            assert_eq!(Fog::from_raw(raw).unwrap().params[0], mode as f32);
        }
        // -1 is the unpublished sentinel, never a valid state.
        assert_eq!(Fog::from_raw([-1.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0]), None);
        assert_eq!(Fog::from_raw([1.0, 0.0, 64.0, f32::NAN, 0.2, 0.3, 0.4, 0.0]), None, "NaN rejected");
        assert_eq!(Fog::from_raw([1.0, 0.0, 64.0, f32::INFINITY, 0.2, 0.3, 0.4, 0.0]), None, "inf rejected");
        assert_eq!(Fog::from_raw([1.0, 0.0, 64.0, -0.5, 0.2, 0.3, 0.4, 0.0]), None, "negative density rejected");
        assert_eq!(Fog::from_raw([1.0, 0.0, 64.0, 0.0, 0.2, 0.3, 0.4, 2.0]), None, "coordinate flag 2 rejected");
        assert_eq!(Fog::from_raw([9.0, 0.0, 64.0, 0.0, 0.2, 0.3, 0.4, 0.0]), None, "unknown mode rejected");
        assert_eq!(Fog::from_raw(Fog::disabled().raw()), Some(Fog::disabled()), "mode 0 is valid disabled");
        assert_eq!(Fog::from_raw(Fog::linear(64.0, 4.0, [0.0; 3]).raw()).unwrap().params[1..3], [64.0, 4.0], "reversed linear range allowed");
    }
}
