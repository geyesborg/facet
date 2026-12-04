//! Native entity shadows (tag 55): vanilla `Render.renderShadow` geometry built here
//! from the per-block quads Java resolves (which blocks, their top, the faded
//! alpha) — no BufferBuilder, Tessellator or GL capture on the Java side.

use glam::{DVec3, Mat4};

use crate::{FrameCamera, GlElement, GlList, ListCall, entity_state};

/// Blocks a shadow may cover (vanilla's box is at most ~(2r+1)^2 x (r+1)).
pub const MAX_QUADS: usize = 4096;
/// Sampler flags: nearest filtering, clamp-to-edge on S (bits 2-3) and T (bits 4-5).
const CLAMP: u32 = 1 << 2 | 1 << 4;

#[derive(Clone, Debug)]
pub struct Shadow {
    pub entity: u32,
    /// Interpolated entity position: the shadow texture is centred on it.
    pub origin: DVec3,
    pub size: f32,
    pub texture: u32,
    pub lightmap: [f32; 2],
    /// Draw-state flags at the draw (GL mirror, blend on and depth writes off,
    /// as `renderShadow` sets them).
    pub flags: u32,
    /// Per block, relative to `origin`: `x1, x2, y, z1, z2, alpha`.
    pub quads: Vec<[f32; 6]>,
}

impl Shadow {
    pub fn valid(&self) -> bool {
        self.origin.is_finite() && self.size.is_finite() && self.size > 0.0 && self.size <= 64.0
            && self.lightmap.iter().all(|v| v.is_finite()) && self.quads.len() <= MAX_QUADS
            && self.quads.iter().all(|q| q.iter().all(|v| v.is_finite()) && (0.0..=1.0).contains(&q[5]))
    }

    /// `renderShadowSingle`'s quads: corners (x1,z1) (x1,z2) (x2,z2) (x2,z1), UVs
    /// `(entity - corner) / 2 / size + 0.5` with the entity at the origin, white
    /// with the faded alpha (BufferBuilder's float colour truncation).
    pub fn mesh(&self) -> GlList {
        let mut bytes = Vec::with_capacity(self.quads.len() * 4 * 24);
        let uv = |v: f32| -v / 2.0 / self.size + 0.5;
        for &[x1, x2, y, z1, z2, alpha] in &self.quads {
            let a = (alpha * 255.0) as u8;
            for (x, z) in [(x1, z1), (x1, z2), (x2, z2), (x2, z1)] {
                for value in [x, y, z, uv(x), uv(z)] {
                    bytes.extend(value.to_le_bytes());
                }
                bytes.extend([255, 255, 255, a]);
            }
        }
        GlList {
            id: 0, mode: 7, vertices: (self.quads.len() * 4) as u32, stride: 24,
            elements: vec![
                GlElement { usage: 0, ty: 0, count: 3, offset: 0 },
                GlElement { usage: 3, ty: 0, count: 2, offset: 12 },
                GlElement { usage: 2, ty: 1, count: 4, offset: 20 },
            ],
            bytes,
        }
    }

    /// The draw for mesh `list`, placed relative to the frame camera.
    pub fn call(&self, camera: FrameCamera, list: u32) -> ListCall {
        let modelview = camera.view * Mat4::from_translation((self.origin - camera.eye).as_vec3());
        ListCall {
            // shadow.png is clamped (its .mcmeta): block-sized quads run past the
            // disc's 0..1 UVs and must not repeat it.
            list, texture: self.texture, sampler: CLAMP, modelview: modelview.to_cols_array(), color: [1.0; 4],
            lightmap: self.lightmap,
            state: entity_state::DrawState { flags: self.flags, ..Default::default() },
            ..Default::default()
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn quads_match_render_shadow_single() {
        let shadow = Shadow {
            entity: 1, origin: DVec3::new(30_000_000.25, 65.0, -30_000_000.75), size: 0.5, texture: 7,
            lightmap: [240.0, 240.0], flags: entity_state::DEPTH_TEST | entity_state::BLEND,
            quads: vec![[-0.25, 0.75, -0.984375, -0.5, 0.5, 0.5]],
        };
        assert!(shadow.valid());
        let mesh = shadow.mesh();
        assert_eq!((mesh.vertices, mesh.bytes.len()), (4, 96));
        let f = |at: usize| f32::from_le_bytes(mesh.bytes[at..at + 4].try_into().unwrap());
        // First corner (x1, z1): uv ((0 - x1) / 2 / size + 0.5, (0 - z1) / 2 / size + 0.5).
        assert_eq!([f(0), f(4), f(8), f(12), f(16)], [-0.25, -0.984375, -0.5, 0.75, 1.0]);
        assert_eq!(mesh.bytes[23], 127, "alpha 0.5 truncates like BufferBuilder");
        // Third corner (x2, z2).
        assert_eq!([f(48), f(56), f(60), f(64)], [0.75, 0.5, -0.25, 0.0]);
        let camera = FrameCamera { eye: shadow.origin, ..Default::default() };
        let call = shadow.call(camera, 9);
        assert_eq!((call.list, call.texture, call.sampler), (9, 7, CLAMP));
        assert!(Mat4::from_cols_array(&call.modelview).abs_diff_eq(camera.view, 1e-6));
        assert!(!Shadow { size: 0.0, ..shadow.clone() }.valid());
        assert!(!Shadow { quads: vec![[0.0, 0.0, 0.0, 0.0, 0.0, 2.0]], ..shadow }.valid());
    }
}
