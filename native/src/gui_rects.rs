//! Semantic GUI rectangles: `TAG_GUI_RECTS` carries vanilla `Gui` helper calls
//! (`drawRect`, `drawGradientRect`, `drawTexturedModalRect` and the custom-size
//! modal rects) as rectangles instead of captured vertex buffers. Text boxes,
//! buttons, sliders, settings screens, the HUD and most mod GUIs are built from
//! these. Java cancels the helper, so there is no Tessellator work or GL draw.
//! Quads are regenerated here in each helper's own corner order (so culling sees
//! vanilla's winding) and drawn through the regular GUI path.
//!
//! The run's state block is the caller's state; each kind applies the state its
//! helper sets itself: `drawRect` and `drawGradientRect` enable SRC_ALPHA blending
//! with texturing off (the gradient also disables the alpha test and shades
//! smoothly); textured rects use the caller's state, bound texture and current
//! colour unchanged.

use crate::entity_state::{ALPHA_TEST, BLEND};
use crate::gui::{Draw, FLAT, TextureStage};
use crate::gui_text::{ELEMENTS, vert_z};

pub const SOLID: u32 = 0;
pub const GRADIENT: u32 = 1;
pub const TEXTURED: u32 = 2;

/// One helper call: `pos = [x0, y0, x1, y1]` as the helper uses them (see
/// [`list`] for each kind's corner order), `uv = [u0, v0, u1, v1]` for
/// textured rects, ARGB `colors = [first, second]` (solid: both the fill;
/// gradient: top then bottom).
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Rect {
    pub pos: [f32; 4],
    pub z: f32,
    pub uv: [f32; 4],
    pub colors: [u32; 2],
}

impl Rect {
    pub fn valid(&self) -> bool {
        self.pos.iter().chain(self.uv.iter()).chain(std::iter::once(&self.z)).all(|v| v.is_finite())
    }
}

pub fn valid_kind(kind: u32) -> bool {
    kind <= TEXTURED
}

fn argb(color: u32) -> [f32; 4] {
    [
        (color >> 16 & 255) as f32 / 255.0,
        (color >> 8 & 255) as f32 / 255.0,
        (color & 255) as f32 / 255.0,
        (color >> 24 & 255) as f32 / 255.0,
    ]
}

/// Expands a run into a GL_QUADS list in the immediate-mode format.
pub fn list(id: u32, kind: u32, draw: &Draw, rects: &[Rect]) -> Option<crate::GlList> {
    if rects.is_empty() || !valid_kind(kind) {
        return None;
    }
    let normal = [draw.normal[0], draw.normal[1], draw.normal[2]];
    let mut bytes = Vec::with_capacity(rects.len() * 4 * 48);
    for r in rects {
        let [x0, y0, x1, y1] = r.pos;
        let z = r.z;
        match kind {
            // drawRect: (left, bottom), (right, bottom), (right, top), (left, top)
            // after its own swap, which `pos` already carries.
            SOLID => {
                let c = argb(r.colors[0]);
                vert_z(&mut bytes, x0, y1, z, 0.0, 0.0, c, normal);
                vert_z(&mut bytes, x1, y1, z, 0.0, 0.0, c, normal);
                vert_z(&mut bytes, x1, y0, z, 0.0, 0.0, c, normal);
                vert_z(&mut bytes, x0, y0, z, 0.0, 0.0, c, normal);
            }
            // drawGradientRect: (right, top), (left, top) in the start colour,
            // then (left, bottom), (right, bottom) in the end colour.
            GRADIENT => {
                let (top, bottom) = (argb(r.colors[0]), argb(r.colors[1]));
                vert_z(&mut bytes, x1, y0, z, 0.0, 0.0, top, normal);
                vert_z(&mut bytes, x0, y0, z, 0.0, 0.0, top, normal);
                vert_z(&mut bytes, x0, y1, z, 0.0, 0.0, bottom, normal);
                vert_z(&mut bytes, x1, y1, z, 0.0, 0.0, bottom, normal);
            }
            // drawTexturedModalRect & co: POSITION_TEX, so GL's current colour.
            _ => {
                let c = draw.color;
                let [u0, v0, u1, v1] = r.uv;
                vert_z(&mut bytes, x0, y1, z, u0, v1, c, normal);
                vert_z(&mut bytes, x1, y1, z, u1, v1, c, normal);
                vert_z(&mut bytes, x1, y0, z, u1, v0, c, normal);
                vert_z(&mut bytes, x0, y0, z, u0, v0, c, normal);
            }
        }
    }
    Some(crate::GlList {
        id,
        mode: 7,
        vertices: rects.len() as u32 * 4,
        stride: 48,
        elements: ELEMENTS.to_vec(),
        bytes,
    })
}

/// The state each helper sets around its own draw.
pub fn apply_state(kind: u32, draw: &mut Draw) {
    if kind == TEXTURED {
        return;
    }
    draw.state.flags |= BLEND;
    draw.state.blend = [770, 771, 1, 0, 32774, 32774];
    draw.stages[0] = TextureStage::default();
    if kind == GRADIENT {
        draw.state.flags &= !ALPHA_TEST;
        draw.flags &= !FLAT;
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn rect() -> Rect {
        Rect { pos: [10.0, 20.0, 30.0, 40.0], z: 5.0, uv: [0.0, 0.25, 0.5, 1.0], colors: [0x80FF0000, 0xFF0000FF] }
    }

    /// `[x, y, z, u, v, r, g, b, a]` per 48-byte vertex.
    fn verts(list: &crate::GlList) -> Vec<[f32; 9]> {
        list.bytes.chunks_exact(48).map(|v| {
            let f = |i: usize| f32::from_le_bytes(v[i * 4..i * 4 + 4].try_into().unwrap());
            std::array::from_fn(|i| f(i))
        }).collect()
    }

    #[test]
    fn solid_rects_use_draw_rect_corner_order_and_argb_colour() {
        let v = verts(&list(1, SOLID, &Draw::default(), &[rect()]).unwrap());
        assert_eq!([v[0][0], v[0][1], v[0][2]], [10.0, 40.0, 5.0]);
        assert_eq!([v[2][0], v[2][1]], [30.0, 20.0]);
        assert_eq!(&v[0][5..9], &[1.0, 0.0, 0.0, 128.0 / 255.0]);
    }

    #[test]
    fn gradient_rects_shade_top_to_bottom() {
        let v = verts(&list(1, GRADIENT, &Draw::default(), &[rect()]).unwrap());
        assert_eq!([v[0][0], v[0][1]], [30.0, 20.0], "right, top first");
        assert_eq!(&v[1][5..9], &[1.0, 0.0, 0.0, 128.0 / 255.0], "top in the start colour");
        assert_eq!(&v[2][5..9], &[0.0, 0.0, 1.0, 1.0], "bottom in the end colour");
    }

    #[test]
    fn textured_rects_map_uvs_and_take_the_current_colour() {
        let draw = Draw { color: [0.5, 0.5, 0.5, 1.0], ..Draw::default() };
        let v = verts(&list(1, TEXTURED, &draw, &[rect(), rect()]).unwrap());
        assert_eq!(v.len(), 8);
        assert_eq!([v[0][3], v[0][4]], [0.0, 1.0], "(x0, y1) samples (u0, v1)");
        assert_eq!([v[2][3], v[2][4]], [0.5, 0.25], "(x1, y0) samples (u1, v0)");
        assert_eq!(&v[0][5..9], &[0.5, 0.5, 0.5, 1.0]);
    }

    #[test]
    fn helper_state_overrides_keep_draws_valid() {
        for kind in [SOLID, GRADIENT, TEXTURED] {
            let mut draw = Draw { mesh: 1, framebuffer: [854, 480], viewport: [0, 0, 854, 480], ..Draw::default() };
            draw.state.flags = ALPHA_TEST | crate::entity_state::DEPTH_TEST;
            apply_state(kind, &mut draw);
            assert!(draw.valid(), "kind {kind}: {draw:?}");
            assert_eq!(draw.state.flags & BLEND != 0, kind != TEXTURED);
        }
        assert!(list(1, 3, &Draw::default(), &[rect()]).is_none());
    }
}
