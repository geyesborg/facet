//! Per-layer GL sampler state for terrain, published from the actual texture
//! parameters at the point each `BlockRenderLayer` draws. Vanilla toggles
//! `setBlurMipmap` per layer (mipped for CUTOUT_MIPPED, non-mipped for CUTOUT),
//! so policy is captured, not inferred from video settings.

/// GL texture parameters of one terrain layer's atlas sampler.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct SamplerState {
    /// `glTexParameteri(GL_TEXTURE_MIN_FILTER)`.
    pub min_filter: u32,
    /// `glTexParameteri(GL_TEXTURE_MAG_FILTER)`.
    pub mag_filter: u32,
    /// `glTexParameterf(GL_TEXTURE_MIN_LOD)` / `GL_TEXTURE_MAX_LOD`.
    pub min_lod: f32,
    pub max_lod: f32,
    /// `glTexParameterf(GL_TEXTURE_LOD_BIAS)` (clamped to the GL limit).
    pub lod_bias: f32,
    /// `glTexParameteri(GL_TEXTURE_MAX_LEVEL)`.
    pub max_level: u32,
    /// `glTexParameterf(GL_TEXTURE_MAX_ANISOTROPY_EXT)`: 1 when the game leaves
    /// anisotropic filtering off (or the driver lacks the extension).
    pub aniso: f32,
}

impl SamplerState {
    /// Default before any capture: NEAREST/NEAREST, base level only, no aniso.
    pub const BASE: Self = Self { min_filter: 9728, mag_filter: 9728, min_lod: 0.0, max_lod: 0.0, lod_bias: 0.0, max_level: 0, aniso: 1.0 };

    /// Published values are actual GL enums/floats; reject anything else.
    pub fn valid(self) -> bool {
        matches!(self.min_filter, 9728 | 9729 | 9984..=9987)
            && matches!(self.mag_filter, 9728 | 9729)
            && [self.min_lod, self.max_lod, self.lod_bias, self.aniso].iter().all(|x| x.is_finite())
            && self.aniso >= 1.0
            && self.max_level <= i32::MAX as u32
    }

    /// Applies the explicit `mips` debug override: force the whole chain on
    /// every mippable layer (0/1/3); CUTOUT (2) and captures stay untouched.
    pub fn effective(self, force_mips: bool, layer: usize) -> Self {
        if !force_mips || layer == 2 {
            return self;
        }
        Self {
            min_filter: match self.min_filter { 9728 => 9986, 9729 => 9987, v => v },
            min_lod: self.min_lod.min(crate::atlas::MIP_LEVELS as f32),
            max_lod: crate::atlas::MIP_LEVELS as f32,
            max_level: crate::atlas::MIP_LEVELS,
            ..self
        }
    }

    /// wgpu descriptor for this state on an atlas with `available_level` levels.
    pub fn descriptor(self, available_level: u32) -> wgpu::SamplerDescriptor<'static> {
        let mipped = matches!(self.min_filter, 9984..=9987);
        let hi = if mipped { self.max_lod.clamp(0.0, self.max_level.min(available_level) as f32) } else { 0.0 };
        let lo = if mipped { self.min_lod.clamp(0.0, hi) } else { 0.0 };
        wgpu::SamplerDescriptor {
            label: Some("terrain layer"),
            min_filter: if matches!(self.min_filter, 9729 | 9985 | 9987) { wgpu::FilterMode::Linear } else { wgpu::FilterMode::Nearest },
            mag_filter: if self.mag_filter == 9729 { wgpu::FilterMode::Linear } else { wgpu::FilterMode::Nearest },
            mipmap_filter: if matches!(self.min_filter, 9986 | 9987) { wgpu::MipmapFilterMode::Linear } else { wgpu::MipmapFilterMode::Nearest },
            lod_min_clamp: lo,
            lod_max_clamp: hi,
            // Vanilla clamps the EXT value to the driver's max anisotropy; the
            // captured per-texture float rounds into wgpu's [1,16] u16 clamp.
            // GL only engages aniso during mipped sampling, so non-mipped
            // layers keep the default.
            anisotropy_clamp: if mipped { self.aniso.round().clamp(1.0, 16.0) as u16 } else { 1 },
            ..Default::default()
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn filters_map_to_wgpu_modes() {
        for min in [9728, 9729, 9984, 9985, 9986, 9987] {
            let d = SamplerState { min_filter: min, ..SamplerState::BASE }.descriptor(4);
            assert_eq!(d.min_filter, if matches!(min, 9729 | 9985 | 9987) { wgpu::FilterMode::Linear } else { wgpu::FilterMode::Nearest });
            assert_eq!(d.mag_filter, wgpu::FilterMode::Nearest);
            assert_eq!(d.mipmap_filter, if matches!(min, 9986 | 9987) { wgpu::MipmapFilterMode::Linear } else { wgpu::MipmapFilterMode::Nearest });
        }
        let d = SamplerState { mag_filter: 9729, ..SamplerState::BASE }.descriptor(4);
        assert_eq!(d.mag_filter, wgpu::FilterMode::Linear);
    }

    #[test]
    fn anisotropy_rounds_into_wgpu_clamp_on_mipped_layers() {
        let d = SamplerState { min_filter: 9987, aniso: 8.0, ..SamplerState::BASE }.descriptor(4);
        assert_eq!(d.anisotropy_clamp, 8);
        let d = SamplerState { min_filter: 9987, aniso: 100.0, ..SamplerState::BASE }.descriptor(4);
        assert_eq!(d.anisotropy_clamp, 16, "clamps into wgpu's [1,16] range");
        for min in [9728, 9729] {
            let d = SamplerState { min_filter: min, aniso: 8.0, ..SamplerState::BASE }.descriptor(4);
            assert_eq!(d.anisotropy_clamp, 1, "non-mipped layers keep the default");
        }
    }

    #[test]
    fn non_mipped_states_clamp_to_base_level() {
        for min in [9728, 9729] {
            let d = SamplerState { min_filter: min, min_lod: -100.0, max_lod: 100.0, max_level: 100, ..SamplerState::BASE }.descriptor(4);
            assert_eq!((d.lod_min_clamp, d.lod_max_clamp), (0.0, 0.0));
        }
    }

    #[test]
    fn lod_clamps_respect_max_level_and_available_level() {
        // max_level caps the requested max_lod; available_level caps max_level.
        let d = SamplerState { min_filter: 9984, min_lod: 1.0, max_lod: 100.0, max_level: 3, ..SamplerState::BASE }.descriptor(1);
        assert_eq!((d.lod_min_clamp, d.lod_max_clamp), (1.0, 1.0), "hi clamps to min(max_level, available)");
        // min_lod clamps down to hi rather than inverting the range.
        let d = SamplerState { min_filter: 9984, min_lod: 4.0, max_lod: 1.5, max_level: 4, ..SamplerState::BASE }.descriptor(4);
        assert_eq!((d.lod_min_clamp, d.lod_max_clamp), (1.5, 1.5));
        let d = SamplerState { min_filter: 9986, min_lod: 0.0, max_lod: 2.0, max_level: 2, ..SamplerState::BASE }.descriptor(4);
        assert_eq!((d.lod_min_clamp, d.lod_max_clamp), (0.0, 2.0));
    }

    #[test]
    fn invalid_states_are_rejected() {
        assert!(SamplerState::BASE.valid());
        for bad in [0, 9988, 1] {
            assert!(!SamplerState { min_filter: bad, ..SamplerState::BASE }.valid());
        }
        assert!(!SamplerState { mag_filter: 9984, ..SamplerState::BASE }.valid());
        assert!(!SamplerState { lod_bias: f32::NAN, ..SamplerState::BASE }.valid());
        assert!(!SamplerState { min_lod: f32::INFINITY, ..SamplerState::BASE }.valid());
        assert!(!SamplerState { max_level: u32::MAX, ..SamplerState::BASE }.valid());
        assert!(!SamplerState { aniso: f32::NAN, ..SamplerState::BASE }.valid());
        assert!(!SamplerState { aniso: 0.5, ..SamplerState::BASE }.valid());
    }

    #[test]
    fn force_mips_fills_the_chain_except_cutout() {
        let forced = SamplerState::BASE.effective(true, 0);
        assert_eq!((forced.min_filter, forced.max_level), (9986, crate::atlas::MIP_LEVELS));
        assert_eq!((forced.min_lod, forced.max_lod), (0.0, crate::atlas::MIP_LEVELS as f32));
        for layer in [1, 3] {
            assert_eq!(SamplerState::BASE.effective(true, layer).min_filter, 9986);
        }
        assert_eq!(SamplerState::BASE.effective(true, 2), SamplerState::BASE, "CUTOUT never mips");
        let linear = SamplerState { min_filter: 9729, ..SamplerState::BASE }.effective(true, 0);
        assert_eq!(linear.min_filter, 9987);
        assert_eq!(SamplerState::BASE.effective(false, 0), SamplerState::BASE, "off is a no-op");
    }
}
