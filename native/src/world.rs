//! World mirror and mesher.
//!
//! Sections are stored as Java sent them: 4096 packed block values per 16³ section.
//! A block value is `0` for nothing-to-draw, otherwise `PRESENT | [OPAQUE] | 0xRRGGBB`.
//! The mesher emits one quad per visible face; positions are section-local so the
//! renderer can offset them camera-relative without losing float precision.

use std::collections::{HashMap, HashSet};

use bytemuck::{Pod, Zeroable};
use glam::IVec3;

pub const SECTION_VOLUME: usize = 16 * 16 * 16;
const PRESENT: u32 = 1 << 24;
const OPAQUE: u32 = 1 << 25;

#[repr(C)]
#[derive(Clone, Copy, Pod, Zeroable)]
pub struct Vertex {
    pub pos: [f32; 3],
    pub color: [u8; 4],
}

#[derive(Default)]
pub struct Mesh {
    pub vertices: Vec<Vertex>,
    pub indices: Vec<u32>,
}

/// Face directions with their four corners, counter-clockwise seen from outside, and a
/// fixed shade so faces read apart without lighting.
const FACES: [(IVec3, [[u8; 3]; 4], f32); 6] = [
    (IVec3::new(1, 0, 0), [[1, 0, 1], [1, 0, 0], [1, 1, 0], [1, 1, 1]], 0.6),
    (IVec3::new(-1, 0, 0), [[0, 0, 0], [0, 0, 1], [0, 1, 1], [0, 1, 0]], 0.6),
    (IVec3::new(0, 1, 0), [[0, 1, 1], [1, 1, 1], [1, 1, 0], [0, 1, 0]], 1.0),
    (IVec3::new(0, -1, 0), [[0, 0, 0], [1, 0, 0], [1, 0, 1], [0, 0, 1]], 0.5),
    (IVec3::new(0, 0, 1), [[0, 0, 1], [1, 0, 1], [1, 1, 1], [0, 1, 1]], 0.8),
    (IVec3::new(0, 0, -1), [[1, 0, 0], [0, 0, 0], [0, 1, 0], [1, 1, 0]], 0.8),
];

fn index(x: i32, y: i32, z: i32) -> usize {
    ((y * 16 + z) * 16 + x) as usize
}

#[derive(Default)]
pub struct World {
    sections: HashMap<IVec3, Box<[u32; SECTION_VOLUME]>>,
}

impl World {
    /// Applies one update and records which sections need a new mesh (the section and its
    /// six neighbours, whose border faces may have changed).
    pub fn apply(&mut self, update: crate::Update, dirty: &mut HashSet<IVec3>, removed: &mut Vec<IVec3>) {
        use crate::Update;
        match update {
            Update::Section(pos, data) => {
                if data.iter().all(|&b| b == 0) {
                    self.sections.remove(&pos);
                } else {
                    self.sections.insert(pos, data);
                }
                mark_with_neighbours(pos, dirty);
            }
            Update::ClearSection(pos) => {
                if self.sections.remove(&pos).is_some() {
                    mark_with_neighbours(pos, dirty);
                }
            }
            Update::UnloadChunk(cx, cz) => {
                let gone: Vec<IVec3> = self.sections.keys().filter(|p| p.x == cx && p.z == cz).copied().collect();
                for pos in gone {
                    self.sections.remove(&pos);
                    dirty.remove(&pos);
                    removed.push(pos);
                }
            }
            Update::Reset => {
                removed.extend(self.sections.keys().copied());
                self.sections.clear();
                dirty.clear();
            }
        }
    }

    pub fn contains(&self, pos: IVec3) -> bool {
        self.sections.contains_key(&pos)
    }

    fn block(&self, section: IVec3, x: i32, y: i32, z: i32) -> u32 {
        let (sx, lx) = (x.div_euclid(16), x.rem_euclid(16));
        let (sy, ly) = (y.div_euclid(16), y.rem_euclid(16));
        let (sz, lz) = (z.div_euclid(16), z.rem_euclid(16));
        self.sections
            .get(&(section + IVec3::new(sx, sy, sz)))
            .map_or(0, |s| s[index(lx, ly, lz)])
    }

    /// Builds the mesh for one section. Returns an empty mesh for missing/fully hidden sections.
    pub fn mesh(&self, pos: IVec3) -> Mesh {
        let mut mesh = Mesh::default();
        let Some(blocks) = self.sections.get(&pos) else {
            return mesh;
        };
        for y in 0..16 {
            for z in 0..16 {
                for x in 0..16 {
                    let block = blocks[index(x, y, z)];
                    if block & PRESENT == 0 {
                        continue;
                    }
                    for (dir, corners, shade) in FACES {
                        let (nx, ny, nz) = (x + dir.x, y + dir.y, z + dir.z);
                        let neighbour = if (0..16).contains(&nx) && (0..16).contains(&ny) && (0..16).contains(&nz) {
                            blocks[index(nx, ny, nz)]
                        } else {
                            self.block(pos, nx, ny, nz)
                        };
                        if hides(neighbour, block) {
                            continue;
                        }
                        push_quad(&mut mesh, [x as u8, y as u8, z as u8], corners, color(block, shade));
                    }
                }
            }
        }
        mesh
    }
}

fn mark_with_neighbours(pos: IVec3, dirty: &mut HashSet<IVec3>) {
    dirty.insert(pos);
    for (dir, _, _) in FACES {
        dirty.insert(pos + dir);
    }
}

/// A face is hidden behind an opaque neighbour, or between two identical see-through
/// blocks (water next to water, glass next to glass).
fn hides(neighbour: u32, block: u32) -> bool {
    neighbour & PRESENT != 0 && (neighbour & OPAQUE != 0 || neighbour == block)
}

fn color(block: u32, shade: f32) -> [u8; 4] {
    let channel = |shift: u32| (((block >> shift) & 0xFF) as f32 * shade) as u8;
    let alpha = if block & OPAQUE != 0 { 255 } else { 200 };
    [channel(16), channel(8), channel(0), alpha]
}

fn push_quad(mesh: &mut Mesh, origin: [u8; 3], corners: [[u8; 3]; 4], color: [u8; 4]) {
    let base = mesh.vertices.len() as u32;
    for c in corners {
        mesh.vertices.push(Vertex {
            pos: [
                f32::from(origin[0] + c[0]),
                f32::from(origin[1] + c[1]),
                f32::from(origin[2] + c[2]),
            ],
            color,
        });
    }
    mesh.indices.extend_from_slice(&[base, base + 1, base + 2, base, base + 2, base + 3]);
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::Update;

    const STONE: u32 = PRESENT | OPAQUE | 0x707070;
    const WATER: u32 = PRESENT | 0x4040FF;

    fn section_with(blocks: &[(i32, i32, i32, u32)]) -> Box<[u32; SECTION_VOLUME]> {
        let mut data = Box::new([0u32; SECTION_VOLUME]);
        for &(x, y, z, b) in blocks {
            data[index(x, y, z)] = b;
        }
        data
    }

    fn world_with(sections: Vec<(IVec3, Box<[u32; SECTION_VOLUME]>)>) -> World {
        let mut world = World::default();
        let (mut dirty, mut removed) = (HashSet::new(), Vec::new());
        for (pos, data) in sections {
            world.apply(Update::Section(pos, data), &mut dirty, &mut removed);
        }
        world
    }

    #[test]
    fn single_block_has_six_faces() {
        let world = world_with(vec![(IVec3::ZERO, section_with(&[(5, 5, 5, STONE)]))]);
        let mesh = world.mesh(IVec3::ZERO);
        assert_eq!(mesh.vertices.len(), 24);
        assert_eq!(mesh.indices.len(), 36);
    }

    #[test]
    fn touching_opaque_blocks_hide_shared_faces() {
        let world = world_with(vec![(IVec3::ZERO, section_with(&[(5, 5, 5, STONE), (6, 5, 5, STONE)]))]);
        assert_eq!(world.mesh(IVec3::ZERO).vertices.len(), 10 * 4);
    }

    #[test]
    fn faces_across_section_borders_are_culled() {
        let world = world_with(vec![
            (IVec3::ZERO, section_with(&[(15, 0, 0, STONE)])),
            (IVec3::X, section_with(&[(0, 0, 0, STONE)])),
        ]);
        assert_eq!(world.mesh(IVec3::ZERO).vertices.len(), 5 * 4);
    }

    #[test]
    fn water_hides_water_but_not_stone() {
        let world = world_with(vec![(IVec3::ZERO, section_with(&[(5, 5, 5, WATER), (6, 5, 5, WATER), (5, 6, 5, STONE)]))]);
        let mesh = world.mesh(IVec3::ZERO);
        // Each water block: 6 faces - 1 shared water face - (first one only) 1 face under stone.
        // Stone: 6 faces, none hidden by see-through water.
        assert_eq!(mesh.vertices.len(), (4 + 5 + 6) * 4);
    }

    #[test]
    fn faces_point_outward() {
        for (dir, corners, _) in FACES {
            let p = corners.map(|c| glam::Vec3::new(c[0] as f32, c[1] as f32, c[2] as f32));
            let normal = (p[1] - p[0]).cross(p[2] - p[0]).normalize();
            assert_eq!(normal, dir.as_vec3(), "face {dir}");
        }
    }

    #[test]
    fn unload_removes_column() {
        let mut world = world_with(vec![
            (IVec3::new(2, 0, 3), section_with(&[(0, 0, 0, STONE)])),
            (IVec3::new(2, 5, 3), section_with(&[(0, 0, 0, STONE)])),
            (IVec3::new(9, 0, 9), section_with(&[(0, 0, 0, STONE)])),
        ]);
        let (mut dirty, mut removed) = (HashSet::new(), Vec::new());
        world.apply(Update::UnloadChunk(2, 3), &mut dirty, &mut removed);
        assert_eq!(removed.len(), 2);
        assert!(world.contains(IVec3::new(9, 0, 9)));
    }
}
