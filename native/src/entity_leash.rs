//! Native leashes (tag 62): vanilla `RenderLiving.renderLeash` tessellates two
//! TRIANGLE_STRIP ribbons over a fixed 25-segment catenary. Java resolves the
//! attach points and the entity's brightness; the strip geometry is built here
//! — no BufferBuilder, Tessellator or pass-mesh snapshot on the Java side.

use glam::{DVec3, Mat4};

use crate::{FrameCamera, GlElement, GlList, ListCall};

#[derive(Clone, Copy, Debug)]
pub struct Leash {
    pub entity: u32,
    /// Holder's hand attach point, world space (yaw/pitch-interpolated).
    pub holder: DVec3,
    /// Leashed entity's neck attach point, world space, with `renderLeash`'s
    /// `(1.6 - height) * 0.5` height adjustment already applied.
    pub neck: DVec3,
    /// The leashed entity's packed brightness — vanilla leaves it on the
    /// lightmap unit while the untextured strips modulate through texEnv.
    pub lightmap: [f32; 2],
    /// Draw-state flags at the draw (depth test/write, fog): `renderLeash`
    /// disables texture, lighting and cull, so those bits never arrive set.
    pub flags: u32,
}

impl Leash {
    pub fn valid(&self) -> bool {
        self.holder.is_finite() && self.neck.is_finite()
            && self.lightmap.iter().all(|v| v.is_finite())
    }

    /// `renderLeash`'s two ribbons: 25 segments each, interpolated linearly in
    /// x/z and on `(t²+t)/2` in y, plus the `(24-j)/18 + 0.125` neck→hand
    /// ramp. The pair at segment `j` joins `j+1`'s into one quad — cull stays
    /// off as vanilla leaves it, so quad winding is irrelevant.
    pub fn mesh(&self) -> GlList {
        let dx = (self.holder.x - self.neck.x) as f32;
        let dy = (self.holder.y - self.neck.y) as f32;
        let dz = (self.holder.z - self.neck.z) as f32;
        // BufferBuilder's float→byte colour truncation, both segment colours.
        let colors: [[u8; 4]; 2] = [
            [(0.5 * 255.0) as u8, (0.4 * 255.0) as u8, (0.3 * 255.0) as u8, 255],
            [(0.35 * 255.0) as u8, (0.28 * 255.0) as u8, (0.21 * 255.0) as u8, 255],
        ];
        let at = |top: bool, j: u32, b: bool| -> [f32; 3] {
            let t = j as f32 / 24.0;
            let y = dy * (t * t + t) * 0.5 + (24.0 - j as f32) / 18.0 + 0.125;
            let (mut x, mut y, mut z) = (dx * t, y, dz * t);
            match (top, b) {
                (false, false) => {}
                (false, true) => { x += 0.025; y += 0.025; }
                (true, false) => { y += 0.025; }
                (true, true) => { x += 0.025; z += 0.025; }
            }
            [x, y, z]
        };
        let mut bytes = Vec::with_capacity(2 * 24 * 4 * 24);
        for top in [false, true] {
            for j in 0..24u32 {
                let color = colors[(j % 2) as usize];
                for (j, b) in [(j, false), (j, true), (j + 1, true), (j + 1, false)] {
                    let [x, y, z] = at(top, j, b);
                    for value in [x, y, z, 0.0, 0.0] {
                        bytes.extend(value.to_le_bytes());
                    }
                    bytes.extend(color);
                }
            }
        }
        GlList {
            id: 0, mode: 7, vertices: 2 * 24 * 4, stride: 24,
            elements: vec![
                GlElement { usage: 0, ty: 0, count: 3, offset: 0 },
                GlElement { usage: 3, ty: 0, count: 2, offset: 12 },
                GlElement { usage: 2, ty: 1, count: 4, offset: 20 },
            ],
            bytes,
        }
    }

    /// The draw for mesh `list`: untextured (white fallback), vertex-coloured,
    /// modulated by the leashed entity's lightmap — `renderLeash`'s own state.
    pub fn call(&self, camera: FrameCamera, list: u32) -> ListCall {
        let modelview = camera.view * Mat4::from_translation((self.neck - camera.eye).as_vec3());
        ListCall {
            list, texture: 0, sampler: 0, modelview: modelview.to_cols_array(), color: [1.0; 4],
            lightmap: self.lightmap,
            state: crate::entity_state::DrawState { flags: self.flags, ..Default::default() },
            ..Default::default()
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn strips_match_render_leash_layout() {
        let leash = Leash {
            entity: 1,
            holder: DVec3::new(5.0, 70.0, 5.0),
            neck: DVec3::new(0.0, 65.0, 0.0),
            lightmap: [240.0, 240.0],
            flags: crate::entity_state::DEPTH_TEST | crate::entity_state::DEPTH_WRITE,
        };
        assert!(leash.valid());
        let mesh = leash.mesh();
        assert_eq!((mesh.vertices, mesh.bytes.len()), (192, 192 * 24));
        let f = |v: usize, i: usize| f32::from_le_bytes(mesh.bytes[v * 24 + i * 4..v * 24 + i * 4 + 4].try_into().unwrap());
        // Strip-1, segment 0, corner a: (0, (24/18)+0.125, 0) relative to neck.
        assert_eq!([f(0, 0), f(0, 1), f(0, 2)], [0.0, 24.0 / 18.0 + 0.125, 0.0]);
        // Corner b of segment 0: (+0.025, +0.025, 0).
        assert_eq!([f(1, 0), f(1, 1), f(1, 2)], [0.025, 24.0 / 18.0 + 0.15, 0.0]);
        // Segment-0 colour is the bright tone; segment-1's quad (verts 4..8)
        // takes the dark tone — alternating stripes.
        assert_eq!(mesh.bytes[20..24], [127, 102, 76, 255]);
        assert_eq!(mesh.bytes[4 * 24 + 20..4 * 24 + 24], [89, 71, 53, 255]);
        assert!(!Leash { holder: DVec3::NAN, ..leash }.valid());
    }
}
