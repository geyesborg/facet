//! Vanilla `EntityRenderer.updateLightmap` regenerated in Rust from scalars.
//!
//! The camera block carries [`PARAMS`] floats instead of the 256 baked texels:
//! Java reads the same fields vanilla's updateLightmap does (sun brightness,
//! torch flicker, lightning, dimension, night vision, gamma, boss darkening and
//! the provider's light-brightness table) and Rust runs the identical cell math
//! here — deleting the per-frame 1 KiB shared-memory copy and every Java-side
//! texel loop. The formula below is a direct port of `func_78472_g`.

/// Floats in `Camera::lightmap_params` / `NativeRender.LIGHTMAP_PARAMS`:
/// `[0]` sun brightness, `[1]` torchFlickerX, `[2]` lightning active,
/// `[3]` the-End flag, `[4]` night-vision strength (0 when inactive),
/// `[5]` gamma setting, `[6]` boss-darkening fade (0 when inactive),
/// `[7]` reserved, `[8..24]` the dimension's light-brightness table.
pub const PARAMS: usize = 24;

/// Reserved texture handle meaning "the frame's generated lightmap" in GUI
/// texture-stage records. Java's handle counter starts at 1 and can never
/// reach `i32::MAX`; bound via `Entities::set_external_texture`.
pub const TEXTURE_ID: u32 = i32::MAX as u32;

/// Sampler flags Java reports for the lightmap stage: linear min + mag,
/// clamp-to-edge on both axes (vanilla's `enableLightmap` GL params) —
/// `EntityTextures.LIGHTMAP_SAMPLER` on the Java side.
/// Vanilla `WorldProvider.generateLightBrightnessTable` default curve —
/// `table[i] = (i/15) / (3*(1 - i/15) + 1)`. Modded providers ship their own
/// table through the params.
pub const fn overworld_table() -> [f32; 16] {
    let mut t = [0.0; 16];
    let mut i = 0;
    while i < 16 {
        let f = 1.0 - i as f32 / 15.0;
        t[i] = (1.0 - f) / (f * 3.0 + 1.0);
        i += 1;
    }
    t
}

/// Params before Java's first publish: overworld noon. Any world frame
/// replaces them wholesale.
pub const fn default_params() -> [f32; PARAMS] {
    let mut p = [0.0; PARAMS];
    p[0] = 1.0;
    p[5] = 0.5;
    let t = overworld_table();
    let mut i = 0;
    while i < 16 {
        p[8 + i] = t[i];
        i += 1;
    }
    p
}

/// The 256 `0xAARRGGBB` texels, index `sky * 16 + block` — byte-identical to
/// vanilla's `lightmapColors` for the same inputs.
pub fn colors(p: &[f32; PARAMS]) -> [u32; 256] {
    let sun = p[0];
    let flick = p[1];
    let lightning = p[2] > 0.0;
    let is_end = p[3] > 0.0;
    let night_vision = p[4];
    let gamma = p[5];
    let boss_fade = p[6];
    let table = &p[8..24];

    let sky_scale = sun * 0.95 + 0.05;
    let mut out = [0u32; 256];
    for (i, cell) in out.iter_mut().enumerate() {
        let sky = i / 16;
        let block = i % 16;
        let mut sky_b = table[sky] * sky_scale;
        let block_b = table[block] * (flick * 0.1 + 1.5);
        if lightning {
            sky_b = table[sky];
        }
        let sky_term = sun * 0.65 + 0.35;
        let (br, bg, bb) = (
            block_b,
            block_b * ((block_b * 0.6 + 0.4) * 0.6 + 0.4),
            block_b * (block_b * block_b * 0.6 + 0.4),
        );
        let mut r = (sky_b * sky_term + br) * 0.96 + 0.03;
        let mut g = (sky_b * sky_term + bg) * 0.96 + 0.03;
        let mut b = (sky_b + bb) * 0.96 + 0.03;
        if boss_fade > 0.0 {
            r = r * (1.0 - boss_fade) + r * 0.7 * boss_fade;
            g = g * (1.0 - boss_fade) + g * 0.6 * boss_fade;
            b = b * (1.0 - boss_fade) + b * 0.6 * boss_fade;
        }
        if is_end {
            r = 0.22 + br * 0.75;
            g = 0.28 + bg * 0.75;
            b = 0.25 + bb * 0.75;
        }
        if night_vision > 0.0 {
            let mut scale = 1.0 / r;
            if scale > 1.0 / g {
                scale = 1.0 / g;
            }
            if scale > 1.0 / b {
                scale = 1.0 / b;
            }
            r = r * (1.0 - night_vision) + r * scale * night_vision;
            g = g * (1.0 - night_vision) + g * scale * night_vision;
            b = b * (1.0 - night_vision) + b * scale * night_vision;
        }
        r = r.min(1.0);
        g = g.min(1.0);
        b = b.min(1.0);
        // Gamma: blend each channel toward 1 - (1 - c)^4.
        let (x, y, z) = (1.0 - r, 1.0 - g, 1.0 - b);
        let (x, y, z) = (1.0 - x * x * x * x, 1.0 - y * y * y * y, 1.0 - z * z * z * z);
        r = r * (1.0 - gamma) + x * gamma;
        g = g * (1.0 - gamma) + y * gamma;
        b = b * (1.0 - gamma) + z * gamma;
        r = (r * 0.96 + 0.03).clamp(0.0, 1.0);
        g = (g * 0.96 + 0.03).clamp(0.0, 1.0);
        b = (b * 0.96 + 0.03).clamp(0.0, 1.0);
        *cell = 0xFF00_0000
            | ((r * 255.0) as u32) << 16
            | ((g * 255.0) as u32) << 8
            | (b * 255.0) as u32;
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    fn params() -> [f32; PARAMS] {
        default_params()
    }

    #[test]
    fn overworld_table_matches_vanilla() {
        let t = overworld_table();
        assert_eq!(t[15], 1.0);
        assert_eq!(t[0], 0.0);
        // i=14: f=1/15, (14/15) / (3/15 + 1) = (14/15)/(18/15) = 14/18.
        assert!((t[14] - 14.0 / 18.0).abs() < 1e-7);
    }

    #[test]
    fn noon_overworld_bright_corner_is_white() {
        let c = colors(&params());
        // sky 15, block 15 → index 255; all terms saturate but vanilla's
        // *0.96+0.03 ambient scale caps the texel at 252, never 255.
        assert_eq!(c[255], 0xFFFC_FCFC);
        // sky 0, block 0 → only the ambient floor and gamma lift remain.
        let dark = c[0];
        let r = (dark >> 16) & 0xFF;
        assert!(r > 0 && r < 60, "dark corner {dark:#x}");
    }

    #[test]
    fn night_world_is_darker_than_noon() {
        let mut night = params();
        night[0] = 0.0; // midnight sun brightness
        let noon = colors(&params());
        let dark = colors(&night);
        // sky 15, block 0 → index 240 is sky-dominated: darker at midnight.
        assert!(dark[240] < noon[240], "{:#x} vs {:#x}", dark[240], noon[240]);
        // sky 0, block 15 stays lit by torches regardless of time.
        assert_eq!(dark[15], noon[15]);
    }

    #[test]
    fn end_dimension_has_purple_floor() {
        let mut p = params();
        p[3] = 1.0;
        let c = colors(&p);
        // End floors 0.22/0.28/0.25 + 0.75*block terms; cell 0 (no light)
        // keeps the pure tint — green-dominant purple, never dark.
        let r = (c[0] >> 16) & 0xFF;
        let g = (c[0] >> 8) & 0xFF;
        let b = c[0] & 0xFF;
        assert!(g > r && g >= b, "end tint {c:#x}", c = c[0]);
        assert!(r >= 56 && g >= 71 && b >= 63);
    }

    #[test]
    fn full_night_vision_brightens_everything() {
        let mut p = params();
        p[0] = 0.0;
        let mut nv = p;
        nv[4] = 1.0;
        let dark = colors(&p);
        let lit = colors(&nv);
        assert!(lit[0] > dark[0], "night vision should raise the dark corner");
        assert_eq!(lit[0] >> 24, 0xFF);
    }
}
