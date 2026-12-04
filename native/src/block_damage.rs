//! Block-damage (dig-crack) overlay — the semantic form of vanilla's
//! `drawBlockDamageTexture`: Java sends `(pos, stage, state id, packed light,
//! side mask)` per damaged block; Rust rebuilds the retextured quads
//! `BakedQuadRetextured` produced — the state's own baked quads with every UV
//! re-interpolated from its source sprite into `destroy_stage_<n>` — and draws
//! them under the pass's fixed GL state. Java keeps the world queries
//! (`shouldSideBeRendered`, `getPackedLightmapCoords`); no BufferBuilder bytes
//! or captured draws cross for the overlay.
use rustc_hash::FxHashMap;

use glam::{IVec3, Mat4};

use crate::atlas::Rect;
use crate::world::Render;
use crate::{entity_fire::ATLAS_TEXTURE, entity_state, FrameCamera, GlElement, GlList, ListCall};

/// One damaged block (tag 69): world position, destroy stage (0..9), the
/// state id Java already resolved through `getActualState`, that state's
/// `getPackedLightmapCoords`, and `shouldSideBeRendered` per face
/// (`EnumFacing.getIndex` order — the `checkSides` answer).
#[derive(Clone, Copy, Debug)]
pub struct Damage {
    pub pos: IVec3,
    pub stage: u32,
    pub state: u32,
    pub light: u32,
    pub sides: u32,
}

/// The state `preRenderDamagedBlocks` draws the overlay with: multiply blend
/// (`dst * src`), polygon offset -3 pulling the crack forward, alpha > 0.1,
/// and the world pass's cull/depth/fog.
const STATE: entity_state::DrawState = entity_state::DrawState {
    flags: entity_state::CULL | entity_state::DEPTH_TEST | entity_state::DEPTH_WRITE
        | entity_state::BLEND | entity_state::ALPHA_TEST | entity_state::POLYGON_OFFSET
        | entity_state::FOG,
    depth: 515,
    blend: [774, 768, 1, 0, 32774, 32774],
    alpha_func: 516,
    alpha_ref: 0.1,
    blend_color: [0.0; 4],
    polygon_offset: [-3.0, -3.0],
};

/// Each damage record expands to one mesh (the state's quads retextured into
/// the stage sprite — interning dedups identical state+stage pairs) plus one
/// call per block carrying its position, light and cull mask.
pub fn expand(damages: &[Damage], renders: &[Option<Render>], rects: &FxHashMap<String, Rect>,
        camera: &FrameCamera) -> Vec<(GlList, ListCall)> {
    let mut out = Vec::new();
    for damage in damages {
        let stage = damage.stage.min(9);
        let Some(dst) = rects.get(&format!("minecraft:blocks/destroy_stage_{stage}")).copied() else {
            continue;
        };
        let Some(render) = renders.get(damage.state as usize).and_then(Option::as_ref) else {
            continue;
        };
        let mut bytes = Vec::with_capacity(render.quads.len() * 4 * 24);
        for quad in render.quads.iter() {
            if let Some(cull) = quad.cull
                && damage.sides & (1 << cull as usize) == 0
            {
                continue;
            }
            let Some(src) = source_rect(quad, rects) else {
                continue;
            };
            for i in 0..4 {
                for f in quad.pos[i].to_array().into_iter().chain(remap(quad.uv[i], src, dst)) {
                    bytes.extend_from_slice(&f.to_le_bytes());
                }
                bytes.extend_from_slice(&quad.color[i].to_le_bytes());
            }
        }
        if bytes.is_empty() {
            continue;
        }
        let vertices = bytes.len() as u32 / 24;
        let list = GlList {
            id: 0, mode: 7, vertices, stride: 24,
            elements: vec![
                GlElement { usage: 0, ty: 0, count: 3, offset: 0 },
                GlElement { usage: 3, ty: 0, count: 2, offset: 12 },
                GlElement { usage: 2, ty: 1, count: 4, offset: 20 },
            ],
            bytes,
        };
        let modelview = camera.view * Mat4::from_translation((damage.pos.as_dvec3() - camera.eye).as_vec3());
        out.push((list, ListCall {
            texture: ATLAS_TEXTURE, modelview: modelview.to_cols_array(), color: [1.0; 4],
            lightmap: [(damage.light & 0xffff) as f32, (damage.light >> 16) as f32],
            state: STATE, ..Default::default()
        }));
    }
    out
}

/// The atlas rect a quad's UVs were interpolated into at bake time — the
/// `quadSprite` of `BakedQuadRetextured`. Rects don't overlap, so the one
/// containing all four vertices is the sprite; UVs that escaped every rect
/// (wrapped/stretched UVs) take the nearest — the same extrapolation vanilla's
/// unclamped remap produces.
fn source_rect(quad: &crate::world::StateQuad, rects: &FxHashMap<String, Rect>) -> Option<Rect> {
    let mut best: Option<(usize, f32, Rect)> = None;
    for &rect in rects.values() {
        let inside = quad.uv.iter().filter(|&&[u, v]| rect.contains(u, v)).count();
        let dist = quad.uv.iter().map(|&[u, v]| rect.distance(u, v)).sum::<f32>();
        if inside > 0 && best.is_none_or(|(i0, d0, _)| inside > i0 || (inside == i0 && dist < d0)) {
            best = Some((inside, dist, rect));
        }
    }
    best.map(|(_, _, rect)| rect)
}

/// `BakedQuadRetextured.remapQuad`: un-interpolate the UV within the source
/// sprite, then interpolate it into the destroy sprite — unclamped, like vanilla.
fn remap(uv: [f32; 2], src: Rect, dst: Rect) -> [f32; 2] {
    let u = dst.u0 + (uv[0] - src.u0) / (src.u1 - src.u0) * (dst.u1 - dst.u0);
    let v = dst.v0 + (uv[1] - src.v0) / (src.v1 - src.v0) * (dst.v1 - dst.v0);
    [u, v]
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::world::{Dir, StateInfo, StateQuad};

    const STONE: u32 = 1;

    fn quad(x0: f32, y0: f32, x1: f32, y1: f32, uv: [[f32; 2]; 4], cull: Option<Dir>) -> StateQuad {
        StateQuad {
            pos: [glam::Vec3::new(x0, y0, 0.0), glam::Vec3::new(x1, y0, 0.0),
                  glam::Vec3::new(x1, y1, 0.0), glam::Vec3::new(x0, y1, 0.0)],
            uv, color: [u32::MAX; 4], cull, face: None,
            diffuse: false, opaque: true, tinted: false, tint_index: 0, layer: None,
        }
    }

    fn render(quads: Vec<StateQuad>) -> Vec<Option<Render>> {
        let mut out = vec![None; (STONE + 1) as usize];
        out[STONE as usize] = crate::world::render_for(&StateInfo {
            flags: crate::world::flags::OPAQUE | crate::world::flags::FULL_CUBE | crate::world::flags::COLLIDES,
            quads: std::sync::Arc::new(quads),
            ..Default::default()
        });
        out
    }

    fn rects() -> FxHashMap<String, Rect> {
        FxHashMap::from_iter([
            ("minecraft:blocks/stone".into(), Rect { u0: 0.0, v0: 0.0, u1: 0.5, v1: 0.5 }),
            ("minecraft:blocks/destroy_stage_0".into(), Rect { u0: 0.5, v0: 0.5, u1: 0.75, v1: 0.75 }),
        ])
    }

    fn damage(pos: IVec3, sides: u32) -> Damage {
        Damage { pos, stage: 0, state: STONE, light: 0x00F0_0000, sides }
    }

    #[test]
    fn quads_remap_into_the_destroy_sprite() {
        let renders = render(vec![
            quad(0.0, 0.0, 1.0, 1.0, [[0.0, 0.0], [0.5, 0.0], [0.5, 0.5], [0.0, 0.5]], None),
        ]);
        let out = expand(&[damage(IVec3::ZERO, 0x3F)], &renders, &rects(), &FrameCamera::default());
        assert_eq!(out.len(), 1);
        let (list, call) = &out[0];
        assert_eq!((list.vertices, list.stride, list.mode), (4, 24, 7));
        // u0 -> dst u0, u1 -> dst u1 (the whole sprite maps across).
        let u = |i: usize| f32::from_le_bytes(list.bytes[i * 24 + 12..i * 24 + 16].try_into().unwrap());
        assert_eq!([u(0), u(1), u(2), u(3)], [0.5, 0.75, 0.75, 0.5]);
        assert_eq!(call.texture, ATLAS_TEXTURE);
        assert_eq!(call.state.blend[..4], [774, 768, 1, 0]);
        assert_eq!(call.state.polygon_offset, [-3.0, -3.0]);
        assert_eq!(call.lightmap, [0.0, 240.0]); // 0x00F0_0000: block 0, sky 15<<4
    }

    #[test]
    fn side_mask_culls_faces() {
        let renders = render(vec![
            quad(0.0, 0.0, 1.0, 1.0, [[0.1, 0.1], [0.2, 0.1], [0.2, 0.2], [0.1, 0.2]], Some(Dir::North)),
        ]);
        // North bit clear -> the face is hidden and dropped.
        assert!(expand(&[damage(IVec3::ZERO, !(1 << Dir::North as usize))],
            &renders, &rects(), &FrameCamera::default()).is_empty());
        // North bit set -> kept.
        assert_eq!(expand(&[damage(IVec3::ZERO, 1 << Dir::North as usize)],
            &renders, &rects(), &FrameCamera::default()).len(), 1);
    }

    #[test]
    fn unknown_state_and_missing_stage_sprite_skip() {
        assert!(expand(&[damage(IVec3::ZERO, 0x3F)], &[], &rects(), &FrameCamera::default()).is_empty());
        let mut missing = rects();
        missing.remove("minecraft:blocks/destroy_stage_0");
        let renders = render(vec![
            quad(0.0, 0.0, 1.0, 1.0, [[0.0, 0.0], [0.5, 0.0], [0.5, 0.5], [0.0, 0.5]], None),
        ]);
        assert!(expand(&[damage(IVec3::ZERO, 0x3F)], &renders, &missing, &FrameCamera::default()).is_empty());
    }
}
