//! Semantic font rendering: `TAG_GUI_TEXT` records carry a glyph list instead
//! of captured quads — ~12 bytes per glyph vs ~48–288 B of vertex data. Java
//! emits `{char, x, y, flags}` per `FontRenderer.renderChar` call at `glBegin`
//! time; the glyph list rides `Command::Text` into `GuiRenderer::prepare`,
//! where surviving glyphs pack into `GlyphInstance`s and `vs_font` (gui.wgsl)
//! expands their quads on-GPU from the exported `FontMetrics` using vanilla's
//! exact atlas math — no CPU vertex data, generated mesh, or arena upload.

/// One glyph instance from a `TAG_GUI_TEXT` record.
#[derive(Clone, Copy, Debug)]
pub struct Glyph {
    /// Draw origin in GUI space (`posX`/`posY` at the glyph's `glBegin`).
    pub x: f32,
    pub y: f32,
    /// UTF-16 code unit.
    pub c: u32,
    /// Bit 0: `renderDefaultChar` path (128px ascii.png atlas); otherwise the
    /// unicode-page path. Bit 1: italic skew.
    pub flags: u32,
}

pub const GLYPH_ASCII: u32 = 1;
#[allow(dead_code)] // Wire-flag documentation; the italic bit rides `packed` opaquely to the shader.
pub const GLYPH_ITALIC: u32 = 2;

/// `FontRenderer` metrics: `charWidth[256]` (ASCII advances) and
/// `glyphWidth[65536]` (packed nibbles: glyph left bound << 4 | right bound - 1).
pub struct FontMetrics {
    pub char_width: [i32; 256],
    pub glyph_width: Box<[u8; 65536]>,
}

/// One GPU-side glyph instance (16 B): the draw-space origin, the packed code
/// unit + flags, and the GUI uniform slot supplying the draw's captured state.
/// The vertex shader expands these into quads — no CPU vertex data per glyph.
#[repr(C)]
#[derive(Clone, Copy, bytemuck::Pod, bytemuck::Zeroable)]
pub struct GlyphInstance {
    pub x: f32,
    pub y: f32,
    /// UTF-16 code unit in bits 0..16; `Glyph::flags` in bits 16..32.
    pub packed: u32,
    /// Index into the GUI draw-uniform storage array.
    pub slot: u32,
}

/// `list`'s drop test — glyphs the metrics cannot expand (a missing unicode
/// bound byte, or an ASCII flag on a code unit above 255) never reach the
/// instance buffer.
pub fn expandable(metrics: &FontMetrics, g: &Glyph) -> bool {
    let c = (g.c & 0xffff) as usize;
    if g.flags & GLYPH_ASCII != 0 { c < 256 } else { metrics.glyph_width[c] != 0 }
}

/// Packs the metric arrays for `gui.wgsl`'s `FontMetrics`: `char_width` as
/// i32 words followed by `glyph_width` four bound-bytes per u32 word — one
/// storage upload per font reload.
pub fn pack_metrics(metrics: &FontMetrics) -> Vec<u32> {
    let mut packed = Vec::with_capacity(256 + 65536 / 4);
    packed.extend(metrics.char_width.iter().map(|w| *w as u32));
    packed.extend(metrics.glyph_width.chunks_exact(4)
        .map(|b| u32::from_le_bytes([b[0], b[1], b[2], b[3]])));
    packed
}

/// Immediate-mode vertex layout the GUI pipeline decodes: pos3, uv0, color4,
/// normal3 as f32 — 48 bytes, matching `GuiCapture`'s `IM_FLOATS` capture.
pub(crate) const ELEMENTS: [crate::GlElement; 4] = [
    crate::GlElement { usage: 0, ty: 0, count: 3, offset: 0 },
    crate::GlElement { usage: 3, ty: 0, count: 2, offset: 12 },
    crate::GlElement { usage: 2, ty: 0, count: 4, offset: 20 },
    crate::GlElement { usage: 1, ty: 0, count: 3, offset: 36 },
];

pub(crate) fn vert(bytes: &mut Vec<u8>, x: f32, y: f32, u: f32, v: f32, color: [f32; 4], normal: [f32; 3]) {
    vert_z(bytes, x, y, 0.0, u, v, color, normal);
}

#[allow(clippy::too_many_arguments)]
pub(crate) fn vert_z(bytes: &mut Vec<u8>, x: f32, y: f32, z: f32, u: f32, v: f32, color: [f32; 4], normal: [f32; 3]) {
    for f in [x, y, z, u, v, color[0], color[1], color[2], color[3], normal[0], normal[1], normal[2]] {
        bytes.extend_from_slice(&f.to_le_bytes());
    }
}

/// Expands a text record into a GL_QUADS list in the immediate-mode format.
/// Vanilla draws each glyph as a TRIANGLE_STRIP over the same four corners.
/// Reference quad expansion — production draws glyphs instanced on-GPU
/// (`vs_font` in `gui.wgsl`); this stays for the math regression tests.
#[cfg(test)]
pub fn list(id: u32, draw: &crate::gui::Draw, metrics: &FontMetrics, glyphs: &[Glyph]) -> Option<crate::GlList> {
    let normal = [draw.normal[0], draw.normal[1], draw.normal[2]];
    let color = draw.color;
    let mut bytes = Vec::with_capacity(glyphs.len() * 4 * 48);
    let mut vertices = 0u32;
    for g in glyphs {
        let c = g.c & 0xffff;
        let italic = if g.flags & GLYPH_ITALIC != 0 { 1.0f32 } else { 0.0 };
        let (x, y) = (g.x, g.y);
        if g.flags & GLYPH_ASCII != 0 {
            if c >= 256 {
                continue;
            }
            // renderDefaultChar: 8x8 cells in the 128x128 ascii.png atlas.
            // Vanilla draws TL,BL,TR,BR as a strip; GL_QUADS mode 7 needs the
            // perimeter order TL,BL,BR,TR for consistent triangle winding.
            let i = ((c % 16) * 8) as f32;
            let j = ((c / 16) * 8) as f32;
            let w = metrics.char_width[c as usize] as f32 - 0.01;
            vert(&mut bytes, x + italic, y, i / 128.0, j / 128.0, color, normal);
            vert(&mut bytes, x - italic, y + 7.99, i / 128.0, (j + 7.99) / 128.0, color, normal);
            vert(&mut bytes, x + w - 1.0 - italic, y + 7.99, (i + w - 1.0) / 128.0, (j + 7.99) / 128.0, color, normal);
            vert(&mut bytes, x + w - 1.0 + italic, y, (i + w - 1.0) / 128.0, j / 128.0, color, normal);
        } else {
            // renderUnicodeChar: 16x16 cells in the 256x256 unicode page. The
            // metrics byte sign-extends exactly like Java's `byte` reads.
            let i = metrics.glyph_width[c as usize] as i8 as i32;
            if i == 0 {
                continue;
            }
            let left = (i >> 4) as f32;
            let right = (i & 15) as f32 + 1.0;
            let f2 = (c % 16) as f32 * 16.0 + left;
            let f3 = ((c & 255) / 16) as f32 * 16.0;
            let f4 = right - left - 0.02;
            let half = f4 * 0.5;
            vert(&mut bytes, x + italic, y, f2 / 256.0, f3 / 256.0, color, normal);
            vert(&mut bytes, x - italic, y + 7.99, f2 / 256.0, (f3 + 15.98) / 256.0, color, normal);
            vert(&mut bytes, x + half - italic, y + 7.99, (f2 + f4) / 256.0, (f3 + 15.98) / 256.0, color, normal);
            vert(&mut bytes, x + half + italic, y, (f2 + f4) / 256.0, f3 / 256.0, color, normal);
        }
        vertices += 4;
    }
    if vertices == 0 {
        return None;
    }
    Some(crate::GlList {
        id,
        mode: 7,
        vertices,
        stride: 48,
        elements: ELEMENTS.to_vec(),
        bytes,
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    /// 'A' at width 6 in the ASCII atlas; unicode char 0x1234 with bounds
    /// nibble 0x4B (left 4, right 12).
    fn metrics() -> FontMetrics {
        let mut char_width = [5; 256];
        char_width[b'A' as usize] = 6;
        let mut glyph_width = Box::new([0u8; 65536]);
        glyph_width[0x1234] = 0x4B;
        FontMetrics { char_width, glyph_width }
    }

    /// `[x, y, u, v]` per 48-byte vertex.
    fn verts(list: &crate::GlList) -> Vec<[f32; 4]> {
        list.bytes.chunks_exact(48).map(|v| {
            let f = |i: usize| f32::from_le_bytes(v[i * 4..i * 4 + 4].try_into().unwrap());
            [f(0), f(1), f(3), f(4)]
        }).collect()
    }

    fn draw() -> crate::gui::Draw {
        crate::gui::Draw { normal: [0.0, 0.0, -1.0, 0.0], ..Default::default() }
    }

    /// Signed z of the quad's two GL_QUADS triangles `(0,1,2)` and `(0,2,3)` —
    /// opposite signs mean one half back-face culls (the strip-order bug).
    fn windings(v: &[[f32; 4]]) -> [f32; 2] {
        let cross = |a: [f32; 4], b: [f32; 4], c: [f32; 4]| {
            (b[0] - a[0]) * (c[1] - a[1]) - (b[1] - a[1]) * (c[0] - a[0])
        };
        [cross(v[0], v[1], v[2]), cross(v[0], v[2], v[3])]
    }

    #[test]
    fn ascii_glyph_quad_matches_vanilla_geometry_and_winds_consistently() {
        let list = list(1, &draw(), &metrics(), &[Glyph { x: 10.0, y: 20.0, c: b'A' as u32, flags: GLYPH_ASCII }]).unwrap();
        assert_eq!((list.mode, list.vertices, list.stride), (7, 4, 48));
        let v = verts(&list);
        // Cell (1,4): i=8, j=32; width 6-0.01 → quad spans x+0..x+4.99,
        // perimeter order TL,BL,BR,TR (vanilla's strip corners reordered).
        let expect = [
            [10.0, 20.0, 8.0 / 128.0, 32.0 / 128.0],
            [10.0, 27.99, 8.0 / 128.0, 39.99 / 128.0],
            [14.99, 27.99, 12.99 / 128.0, 39.99 / 128.0],
            [14.99, 20.0, 12.99 / 128.0, 32.0 / 128.0],
        ];
        for (got, want) in v.iter().zip(expect) {
            for (g, w) in got.iter().zip(want) {
                assert!((g - w).abs() < 1e-5, "{got:?} != {want:?}");
            }
        }
        let [a, b] = windings(&v);
        assert!(a * b > 0.0, "both GL_QUADS triangles must face the same way ({a}, {b})");
    }

    #[test]
    fn italic_glyph_shears_top_edge_only() {
        let v = verts(&list(1, &draw(), &metrics(), &[Glyph {
            x: 10.0, y: 20.0, c: b'A' as u32, flags: GLYPH_ASCII | GLYPH_ITALIC,
        }]).unwrap());
        assert_eq!(v[0][0], 11.0, "top-left shears right");
        assert_eq!(v[1][0], 9.0, "bottom-left shears left");
        assert_eq!(v[3][0], 15.99, "top-right shears right");
    }

    #[test]
    fn unicode_glyph_uses_packed_nibble_bounds() {
        let v = verts(&list(1, &draw(), &metrics(), &[Glyph {
            x: 10.0, y: 20.0, c: 0x1234, flags: 0,
        }]).unwrap());
        // 0x4B: left=4, right=12 → f2=4*16+4=68, f3=(0x34/16)*16=48,
        // f4=12-4-0.02=7.98, half=3.99.
        let expect = [
            [10.0, 20.0, 68.0 / 256.0, 48.0 / 256.0],
            [10.0, 27.99, 68.0 / 256.0, 63.98 / 256.0],
            [13.99, 27.99, 75.98 / 256.0, 63.98 / 256.0],
            [13.99, 20.0, 75.98 / 256.0, 48.0 / 256.0],
        ];
        for (got, want) in v.iter().zip(expect) {
            for (g, w) in got.iter().zip(want) {
                assert!((g - w).abs() < 1e-5, "{got:?} != {want:?}");
            }
        }
        let [a, b] = windings(&v);
        assert!(a * b > 0.0, "unicode quads wind consistently too");
    }

    #[test]
    fn unexpandable_glyphs_are_dropped_and_empty_runs_emit_nothing() {
        let m = metrics();
        // glyph_width 0 (no glyph) and an ASCII flag on a char >= 256 both
        // fall out; a run of only those produces no list.
        assert!(list(1, &draw(), &m, &[
            Glyph { x: 0.0, y: 0.0, c: 0x5678, flags: 0 },
            Glyph { x: 0.0, y: 0.0, c: 0x300, flags: GLYPH_ASCII },
        ]).is_none());
        // Mixed runs keep the good glyph.
        let list = list(1, &draw(), &m, &[
            Glyph { x: 0.0, y: 0.0, c: 0x5678, flags: 0 },
            Glyph { x: 3.0, y: 0.0, c: b'A' as u32, flags: GLYPH_ASCII },
        ]).unwrap();
        assert_eq!(list.vertices, 4);
        assert_eq!(verts(&list)[0][0], 3.0);
    }
}
