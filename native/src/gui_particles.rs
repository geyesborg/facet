//! Semantic particle rendering: `TAG_PARTICLES` carries one Tessellator batch
//! of vanilla `Particle.renderParticle` quads as per-particle records —
//! camera-relative position, scale, angle pair, atlas-space uv rect, rgba and
//! packed lightmap — plus the batch's billboard basis. Java only emits the
//! record when every vertex in the batch came from a claimed base
//! `renderParticle` call, so custom renderers keep the captured path.
//!
//! The quads are regenerated with vanilla's math: four billboard corners
//! scaled by `0.1 * particleScale`, optionally rotated in-plane by a
//! quaternion built from the interpolated `particleAngle` about
//! `cameraViewDir`, then positioned at the camera-relative position. Each
//! vertex carries the particle's colour and its own lightmap coords (the
//! GUI pipeline's per-vertex `uv1`).

/// Batch billboard basis: `renderParticles`'s five rotation args
/// (`rotationX, rotationZ, rotationYZ, rotationXY, rotationXZ`), the
/// `cameraViewDir` rotation axis (the view entity's look vector), and
/// partialTicks. Java compares them across claims — one basis per record.
#[derive(Clone, Copy, Debug)]
pub struct Basis {
    pub rot: [f32; 5],
    pub axis: [f32; 3],
    pub partial: f32,
}

/// One particle from a `TAG_PARTICLES` record.
#[derive(Clone, Copy, Debug)]
pub struct Particle {
    /// Interpolated position relative to the view entity (the same space
    /// `interpPos*` puts the captured batch's vertices in).
    pub pos: [f32; 3],
    /// `particleScale`; the quad's half-size is `0.1 * scale`.
    pub scale: f32,
    /// `particleAngle` — the in-plane roll. Zero means unrotated, which is
    /// also what makes `prev_angle` meaningful: the interpolation only runs
    /// when `angle != 0`.
    pub angle: f32,
    /// `prevParticleAngle`.
    pub prev_angle: f32,
    /// Atlas-space uv rect `[u0, v0, u1, v1]`.
    pub uv: [f32; 4],
    pub rgba: [f32; 4],
    /// Raw `getBrightnessForRender` int; `& 0xffff` is uv1.x (block),
    /// `>>> 16` is uv1.y (sky) — the same order the entity path ships.
    pub lightmap: u32,
}

/// Vertex layout: pos3, uv0, rgba4, uv1 lightmap — all f32, 44 bytes. There
/// is no normal element, matching the captured particle format; the draw's
/// uniform normal applies.
const ELEMENTS: [crate::GlElement; 4] = [
    crate::GlElement { usage: 0, ty: 0, count: 3, offset: 0 },
    crate::GlElement { usage: 3, ty: 0, count: 2, offset: 12 },
    crate::GlElement { usage: 2, ty: 0, count: 4, offset: 20 },
    crate::GlElement { usage: 3 + 256, ty: 0, count: 2, offset: 36 },
];

const STRIDE: usize = 44;

fn vert(bytes: &mut Vec<u8>, pos: [f32; 3], uv: [f32; 2], rgba: [f32; 4], lm: [f32; 2]) {
    for f in [pos[0], pos[1], pos[2], uv[0], uv[1], rgba[0], rgba[1], rgba[2], rgba[3], lm[0], lm[1]] {
        bytes.extend_from_slice(&f.to_le_bytes());
    }
}

/// Expands a particle batch into a GL_QUADS list. Vanilla emits the four
/// corners TL,BL,BR,TR — already the perimeter order mode-7 triangulation
/// expects, so no reorder like `gui_text` needed.
pub fn list(id: u32, basis: &Basis, particles: &[Particle]) -> Option<crate::GlList> {
    let [rx, rz, ryz, rxy, rxz] = basis.rot;
    let mut bytes = Vec::with_capacity(particles.len() * 4 * STRIDE);
    let mut vertices = 0u32;
    for p in particles {
        let s = 0.1 * p.scale;
        // renderParticle's avec3d: two billboard axes — (rx,rz,ryz) the
        // diagonal pair and (rxy,0,rxz) the horizontal — combined per corner.
        let mut c = [
            [-rx * s - rxy * s, -rz * s, -ryz * s - rxz * s],
            [-rx * s + rxy * s, rz * s, -ryz * s + rxz * s],
            [rx * s + rxy * s, rz * s, ryz * s + rxz * s],
            [rx * s - rxy * s, -rz * s, ryz * s - rxz * s],
        ];
        if p.angle != 0.0 {
            // Quaternion rotation about the camera's look axis — vanilla's
            // exact formula (MathHelper's table trig is approximated here
            // with real f32 trig; the delta is far below one texel).
            let th = p.angle + (p.angle - p.prev_angle) * basis.partial;
            let w = (th * 0.5).cos();
            let f = (th * 0.5).sin();
            let u = [basis.axis[0] * f, basis.axis[1] * f, basis.axis[2] * f];
            let uu = u[0] * u[0] + u[1] * u[1] + u[2] * u[2];
            let s2 = w * w - uu;
            for v in &mut c {
                let duv = 2.0 * (v[0] * u[0] + v[1] * u[1] + v[2] * u[2]);
                let (cx, cy, cz) = (
                    2.0 * w * (u[1] * v[2] - u[2] * v[1]),
                    2.0 * w * (u[2] * v[0] - u[0] * v[2]),
                    2.0 * w * (u[0] * v[1] - u[1] * v[0]),
                );
                *v = [
                    u[0] * duv + v[0] * s2 + cx,
                    u[1] * duv + v[1] * s2 + cy,
                    u[2] * duv + v[2] * s2 + cz,
                ];
            }
        }
        // Same split as the entity path: uv1.x = low half (block), uv1.y =
        // high half (sky) — matching what `.lightmap(j, k)` puts on the wire.
        let lm = [(p.lightmap & 0xffff) as f32, ((p.lightmap >> 16) & 0xffff) as f32];
        let (px, py, pz) = (p.pos[0], p.pos[1], p.pos[2]);
        let (u0, v0, u1, v1) = (p.uv[0], p.uv[1], p.uv[2], p.uv[3]);
        // Vanilla's vert->uv pairing: corner0 (u1,v1), 1 (u1,v0), 2 (u0,v0), 3 (u0,v1).
        for (i, uv) in [[u1, v1], [u1, v0], [u0, v0], [u0, v1]].iter().enumerate() {
            vert(&mut bytes, [px + c[i][0], py + c[i][1], pz + c[i][2]], *uv, p.rgba, lm);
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
        stride: STRIDE as u32,
        elements: ELEMENTS.to_vec(),
        bytes,
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    fn basis() -> Basis {
        // Camera looking down -Z, up +Y: the vanilla renderParticles args are
        // rx=1, rz=1, ryz=0, rxy=0, rxz=0 — corners land in the XY plane,
        // perpendicular to the look axis.
        Basis { rot: [1.0, 1.0, 0.0, 0.0, 0.0], axis: [0.0, 0.0, -1.0], partial: 0.0 }
    }

    fn particle() -> Particle {
        Particle {
            pos: [10.0, 20.0, 30.0],
            scale: 2.0,
            angle: 0.0,
            prev_angle: 0.0,
            uv: [0.25, 0.5, 0.75, 1.0],
            rgba: [0.1, 0.2, 0.3, 0.4],
            lightmap: 0x00f0_00e0,
        }
    }

    /// `[pos x,y,z, uv0 s,t, rgba, lm u,v]` unpacked per 44-byte vertex.
    fn verts(list: &crate::GlList) -> Vec<[f32; 15]> {
        let (chunks, _) = list.bytes.as_chunks::<STRIDE>();
        chunks.iter().map(|v| {
            let f = |i: usize| f32::from_le_bytes(v[i * 4..i * 4 + 4].try_into().unwrap());
            [
                f(0), f(1), f(2), f(3), f(4), f(5), f(6), f(7), f(8), f(9), f(10),
                f(0), f(1), f(2), f(3),
            ]
        }).collect()
    }

    #[test]
    fn unrotated_particle_expands_to_vanilla_corners() {
        let list = list(1, &basis(), &[particle()]).unwrap();
        assert_eq!((list.mode, list.vertices, list.stride), (7, 4, 44));
        let v = verts(&list);
        // s = 0.2; vanilla corners in the XY billboard plane.
        let s = 0.2;
        let expect = [
            [10.0 - s, 20.0 - s, 30.0],
            [10.0 - s, 20.0 + s, 30.0],
            [10.0 + s, 20.0 + s, 30.0],
            [10.0 + s, 20.0 - s, 30.0],
        ];
        let expect_uv = [[0.75, 1.0], [0.75, 0.5], [0.25, 0.5], [0.25, 1.0]];
        for (i, (e, euv)) in expect.iter().zip(expect_uv).enumerate() {
            for k in 0..3 {
                assert!((v[i][k] - e[k]).abs() < 1e-5, "v{i} axis {k}: {} != {}", v[i][k], e[k]);
            }
            assert!((v[i][3] - euv[0]).abs() < 1e-6 && (v[i][4] - euv[1]).abs() < 1e-6,
                "v{i} uv: [{}, {}] != {euv:?}", v[i][3], v[i][4]);
            // Colour and lightmap flow per-vertex.
            assert!((v[i][5] - 0.1).abs() < 1e-6 && (v[i][8] - 0.4).abs() < 1e-6);
            // Wire lm.x = low half (block), lm.y = high half (sky).
            assert_eq!(v[i][9], 224.0);
            assert_eq!(v[i][10], 240.0);
        }
        // Perimeter order → consistent winding for mode-7 triangulation.
        let cross = |a: [f32; 15], b: [f32; 15], c: [f32; 15]| {
            (b[0] - a[0]) * (c[1] - a[1]) - (b[1] - a[1]) * (c[0] - a[0])
        };
        let w0 = cross(v[0], v[1], v[2]);
        let w1 = cross(v[0], v[2], v[3]);
        assert!(w0 * w1 > 0.0, "both triangles wind the same way ({w0}, {w1})");
    }

    #[test]
    fn angled_particle_rotates_in_view_plane() {
        let mut p = particle();
        p.angle = std::f32::consts::FRAC_PI_2;
        p.prev_angle = std::f32::consts::FRAC_PI_2;
        let list = list(1, &basis(), &[p]).unwrap();
        let v = verts(&list);
        // theta = pi/2 about axis (0,0,-1): each corner maps onto its
        // neighbour's position — c0 (-s,-s) lands at (-s,+s).
        let s = 0.2;
        let expect = [
            [10.0 - s, 20.0 + s, 30.0],
            [10.0 + s, 20.0 + s, 30.0],
            [10.0 + s, 20.0 - s, 30.0],
            [10.0 - s, 20.0 - s, 30.0],
        ];
        for (i, e) in expect.iter().enumerate() {
            for k in 0..3 {
                assert!((v[i][k] - e[k]).abs() < 1e-5, "v{i} axis {k}: {} != {}", v[i][k], e[k]);
            }
        }
    }

    #[test]
    fn empty_batch_emits_nothing() {
        assert!(list(1, &basis(), &[]).is_none());
    }
}
