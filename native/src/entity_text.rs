//! World-space entity text (tag 61): `Render.renderLivingLabel` nameplates.
//! Java stays authoritative for the distance guard, billboard transform,
//! format codes and the see-through/sneak passes — each arrives as a
//! same-material glyph run — while the quad expansion happens here against
//! the shared `FontMetrics`, exactly like `gui_text` does for GUI text.
//! The background plate is synthesized from `half_width` (vanilla's rect is
//! always `(-w-1,-1) → (w+1,8)` at 25% black).

use glam::{DVec3, Mat4};

use crate::gui_text::{FontMetrics, GLYPH_ASCII, GLYPH_ITALIC};
use crate::{FrameCamera, GlElement, GlList, ListCall};

pub const MAX_NAMEPLATE_GLYPHS: usize = 4096;

#[derive(Clone, Debug)]
pub struct NameGlyph {
    pub x: f32,
    pub y: f32,
    /// UTF-16 code unit in bits 0..16, `gui_text` flags in bits 16..32.
    pub packed: u32,
    /// RGBA8 the glyph drew under (§-segments recolour mid-string).
    pub rgba: u32,
}

#[derive(Clone, Debug)]
pub struct Nameplate {
    pub entity: u32,
    /// Label anchor, world space — `renderLivingLabel`'s (x, y, z) plus the
    /// render origin.
    pub origin: DVec3,
    /// The label's accumulated GL transform at draw time: billboard rotation
    /// plus the `-0.025` unit scale — pen-space verts pass straight through.
    pub root: Mat4,
    pub texture: u32,
    pub sampler: u32,
    /// The labelled entity's packed brightness (block, sky).
    pub lightmap: [f32; 2],
    pub state: crate::entity_state::DrawState,
    /// `getStringWidth / 2` for the plate; 0 on later same-label passes.
    pub bg_width: f32,
    pub glyphs: Vec<NameGlyph>,
}

/// One expanded glyph quad in pen space with atlas UVs — the same corners
/// `gui_text::list` emits, shared so the two expansion paths cannot drift.
fn expand(metrics: &FontMetrics, x: f32, c: u32, flags: u32) -> Option<([f32; 4], [f32; 4])> {
    let c = (c & 0xffff) as usize;
    let italic = if flags & GLYPH_ITALIC != 0 { 1.0f32 } else { 0.0 };
    if flags & GLYPH_ASCII != 0 {
        if c >= 256 {
            return None;
        }
        let i = ((c % 16) * 8) as f32;
        let j = ((c / 16) * 8) as f32;
        let w = metrics.char_width[c] as f32 - 0.01;
        Some((
            [x + italic, x - italic, x + w - 1.0 - italic, x + w - 1.0 + italic],
            [i / 128.0, j / 128.0, (i + w - 1.0) / 128.0, (j + 7.99) / 128.0],
        ))
    } else {
        let i = metrics.glyph_width[c] as i8 as i32;
        if i == 0 {
            return None;
        }
        let left = (i >> 4) as f32;
        let right = (i & 15) as f32 + 1.0;
        let f2 = (c % 16) as f32 * 16.0 + left;
        let f3 = ((c & 255) / 16) as f32 * 16.0;
        let f4 = right - left - 0.02;
        let half = f4 * 0.5;
        Some((
            [x + italic, x - italic, x + half - italic, x + half + italic],
            [f2 / 256.0, f3 / 256.0, (f2 + f4) / 256.0, (f3 + 15.98) / 256.0],
        ))
    }
}

impl Nameplate {
    pub fn valid(&self) -> bool {
        self.origin.is_finite() && crate::entity_models::valid_root_matrix(self.root)
            && self.lightmap.iter().all(|v| v.is_finite()) && self.state.valid()
            && crate::entity_textures::valid_sampler(self.sampler)
            && self.bg_width.is_finite() && self.bg_width >= 0.0 && self.bg_width <= 1e4
            && self.glyphs.len() <= MAX_NAMEPLATE_GLYPHS
            && self.glyphs.iter().all(|g| g.x.is_finite() && g.y.is_finite())
    }

    /// Pen-space quads: the plate first (untextured), then each glyph's four
    /// corners TL, BL, BR, TR — GL_QUADS perimeter, matching `gui_text::list`.
    pub fn mesh(&self, metrics: &FontMetrics) -> Option<GlList> {
        let mut bytes = Vec::with_capacity((4 + self.glyphs.len() * 4) * 24);
        let mut vertices = 0u32;
        if self.bg_width > 0.0 {
            let (w, a) = (self.bg_width + 1.0, 63u8);
            for (x, y) in [(-w, -1.0), (-w, 8.0), (w, 8.0), (w, -1.0)] {
                for value in [x, y, 0.0, 0.0, 0.0] {
                    bytes.extend(value.to_le_bytes());
                }
                bytes.extend([0, 0, 0, a]);
            }
            vertices += 4;
        }
        for g in &self.glyphs {
            let flags = g.packed >> 16;
            let Some((xs, uv)) = expand(metrics, g.x, g.packed & 0xffff, flags) else {
                continue;
            };
            let rgba = g.rgba.to_be_bytes();
            for (i, &x) in xs.iter().enumerate() {
                let y = if i == 0 || i == 3 { g.y } else { g.y + 7.99 };
                let (u, v) = (if i == 0 || i == 1 { uv[0] } else { uv[2] },
                              if i == 0 || i == 3 { uv[1] } else { uv[3] });
                for value in [x, y, 0.0, u, v] {
                    bytes.extend(value.to_le_bytes());
                }
                bytes.extend(rgba);
            }
            vertices += 4;
        }
        if vertices == 0 {
            return None;
        }
        Some(GlList {
            id: 0, mode: 7, vertices, stride: 24,
            elements: vec![
                GlElement { usage: 0, ty: 0, count: 3, offset: 0 },
                GlElement { usage: 3, ty: 0, count: 2, offset: 12 },
                GlElement { usage: 2, ty: 1, count: 4, offset: 20 },
            ],
            bytes,
        })
    }

    /// The draw for mesh `list`: `view * T(origin - eye) * root` — the pose
    /// composition — with the run's captured pass state and font texture.
    pub fn call(&self, camera: FrameCamera, list: u32) -> ListCall {
        let modelview = camera.view
            * Mat4::from_translation((self.origin - camera.eye).as_vec3()) * self.root;
        ListCall {
            list, texture: self.texture, sampler: self.sampler,
            modelview: modelview.to_cols_array(), color: [1.0; 4], lightmap: self.lightmap,
            state: self.state, ..Default::default()
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn metrics() -> FontMetrics {
        let mut char_width = [5; 256];
        char_width[b'A' as usize] = 6;
        FontMetrics { char_width, glyph_width: Box::new([0u8; 65536]) }
    }

    fn plate(glyphs: Vec<NameGlyph>) -> Nameplate {
        Nameplate {
            entity: 1, origin: DVec3::new(0.0, 65.0, 0.0), root: Mat4::IDENTITY,
            texture: 7, sampler: 0, lightmap: [240.0, 240.0],
            state: Default::default(), bg_width: 10.0, glyphs,
        }
    }

    #[test]
    fn plate_and_glyph_quads_expand_in_pen_space() {
        let mesh = plate(vec![NameGlyph { x: 0.0, y: 0.0, packed: (b'A' as u32) | (GLYPH_ASCII << 16), rgba: 0xFF8040FF }])
            .mesh(&metrics()).unwrap();
        assert_eq!((mesh.vertices, mesh.bytes.len()), (8, 192));
        let f = |v: usize, i: usize| f32::from_le_bytes(mesh.bytes[v * 24 + i * 4..v * 24 + i * 4 + 4].try_into().unwrap());
        // Plate: (-11, -1) → (11, 8) at 25% black.
        assert_eq!([f(0, 0), f(0, 1), f(0, 2)], [-11.0, -1.0, 0.0]);
        assert_eq!(mesh.bytes[20..24], [0, 0, 0, 63]);
        // 'A' glyph, width 6: TL(0,0) BL(0,7.99) BR(4.99,7.99) TR(4.99,0) —
        // atlas cell (1,4): u 8/128..12.99/128, v 32/128..39.99/128.
        assert_eq!([f(4, 0), f(4, 1), f(4, 3), f(4, 4)], [0.0, 0.0, 8.0 / 128.0, 32.0 / 128.0]);
        assert_eq!([f(7, 0), f(7, 1)], [4.99, 0.0]);
        assert_eq!(mesh.bytes[4 * 24 + 20..4 * 24 + 24], [0xFF, 0x80, 0x40, 0xFF]);
        // No plate and no glyphs → no mesh.
        assert!(Nameplate { bg_width: 0.0, ..plate(Vec::new()) }.mesh(&metrics()).is_none());
    }
}
