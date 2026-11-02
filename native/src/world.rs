//! World mirror and mesher.
//!
//! Sections hold **state ids** (Java's per-world numbering, see `protocol.rs`), stored
//! palette-compressed: one id for uniform sections, otherwise a palette plus one- or
//! two-byte indices. The state table maps each id to what Java reported about it once.
//!
//! The mesher (flat colours until models arrive) emits one quad per visible face;
//! positions are section-local so the renderer can offset them camera-relative without
//! losing float precision.

use std::collections::{HashMap, HashSet};

use bytemuck::{Pod, Zeroable};
use glam::IVec3;

use crate::Update;

pub const SECTION_VOLUME: usize = 16 * 16 * 16;

/// `StateInfo::flags` bits; must match `StateTable.java`.
pub mod flags {
    /// Render type INVISIBLE (air, barrier, structure void).
    pub const INVISIBLE: u32 = 1;
    /// Render type LIQUID (drawn by the fluid renderer, no model).
    pub const LIQUID: u32 = 1 << 1;
    /// `isOpaqueCube`: hides the faces of neighbours touching it.
    pub const OPAQUE: u32 = 1 << 2;
    /// `isFullCube`.
    pub const FULL_CUBE: u32 = 1 << 3;
    /// Has a collision box (used to skip plants until models exist).
    pub const COLLIDES: u32 = 1 << 4;
    /// `BlockRenderLayer` ordinal: 0 solid, 1 cutout-mipped, 2 cutout, 3 translucent.
    #[expect(dead_code, reason = "read by the textured renderer")]
    pub const LAYER_SHIFT: u32 = 8;
    #[expect(dead_code, reason = "read by the textured renderer")]
    pub const LAYER_MASK: u32 = 0b11 << LAYER_SHIFT;
}

/// What Java reports once per state (see `STATE_DEF` in `protocol.rs`).
#[derive(Clone, Debug, PartialEq)]
pub struct StateInfo {
    pub flags: u32,
    /// `MapColor.colorValue`, `0xRRGGBB`; 0 for the "air" map colour.
    pub map_color: u32,
    /// Default tint (`BlockColors` with no world), `0xRRGGBB`, or `u32::MAX` for none.
    pub tint: u32,
    /// Model location, `namespace:path#variant`; empty when the block has no model
    /// (builtin renderers: fluids, chests, ...).
    pub model: String,
}

impl Default for StateInfo {
    fn default() -> Self {
        Self {
            flags: flags::INVISIBLE,
            map_color: 0,
            tint: u32::MAX,
            model: String::new(),
        }
    }
}

/// Colour for see-through blocks whose map colour is "air" (glass, ice...).
const GLASS_COLOR: u32 = 0xC8DCE6;

/// What the flat-colour mesher draws for a state: a cube of one colour.
#[derive(Clone, Copy, Debug, PartialEq)]
struct Cube {
    color: u32,
    opaque: bool,
}

impl StateInfo {
    /// Until models arrive, everything drawable is a cube: full blocks and liquids are
    /// drawn, non-colliding decorations (grass, flowers, torches) are skipped so they don't
    /// turn into solid cubes.
    fn cube(&self) -> Option<Cube> {
        let f = self.flags;
        let drawn = f & flags::INVISIBLE == 0 && f & (flags::LIQUID | flags::FULL_CUBE | flags::COLLIDES) != 0;
        drawn.then_some(Cube {
            color: if self.map_color == 0 { GLASS_COLOR } else { self.map_color },
            opaque: f & flags::OPAQUE != 0,
        })
    }
}

/// Block storage of one section.
#[derive(Clone, Debug)]
pub enum Blocks {
    Uniform(u32),
    Small { palette: Vec<u32>, cells: Box<[u8; SECTION_VOLUME]> },
    Large { palette: Vec<u32>, cells: Box<[u16; SECTION_VOLUME]> },
}

impl Blocks {
    /// Builds storage from a palette and each cell's palette index. Indices past the
    /// palette decode as id 0 (nothing).
    pub fn from_palette(mut palette: Vec<u32>, index: impl Fn(usize) -> usize) -> Self {
        let mut cells = vec![0u16; SECTION_VOLUME];
        let mut out_of_range = None;
        for (i, cell) in cells.iter_mut().enumerate() {
            let mut p = index(i);
            if p >= palette.len() {
                p = *out_of_range.get_or_insert_with(|| {
                    palette.push(0);
                    palette.len() - 1
                });
            }
            *cell = p as u16;
        }
        Self::compact(palette, &cells)
    }

    /// Builds storage from one id per cell.
    pub fn from_ids(ids: &[u32]) -> Self {
        let mut palette = Vec::new();
        let mut slot: HashMap<u32, u16> = HashMap::new();
        let cells: Vec<u16> = ids
            .iter()
            .map(|&id| {
                *slot.entry(id).or_insert_with(|| {
                    palette.push(id);
                    (palette.len() - 1) as u16
                })
            })
            .collect();
        Self::compact(palette, &cells)
    }

    fn compact(palette: Vec<u32>, cells: &[u16]) -> Self {
        let first = cells[0];
        if cells.iter().all(|&c| c == first) {
            return Self::Uniform(palette[first as usize]);
        }
        if palette.len() <= 256 {
            let mut small = Box::new([0u8; SECTION_VOLUME]);
            for (dst, &src) in small.iter_mut().zip(cells) {
                *dst = src as u8;
            }
            Self::Small { palette, cells: small }
        } else {
            let mut large = Box::new([0u16; SECTION_VOLUME]);
            large.copy_from_slice(cells);
            Self::Large { palette, cells: large }
        }
    }

    pub fn get(&self, i: usize) -> u32 {
        match self {
            Self::Uniform(id) => *id,
            Self::Small { palette, cells } => palette[cells[i] as usize],
            Self::Large { palette, cells } => palette[cells[i] as usize],
        }
    }

    pub fn set(&mut self, i: usize, id: u32) {
        if self.get(i) == id {
            return;
        }
        match self {
            Self::Uniform(old) => {
                let mut cells = Box::new([0u8; SECTION_VOLUME]);
                cells[i] = 1;
                *self = Self::Small { palette: vec![*old, id], cells };
            }
            Self::Small { palette, cells } => match palette.iter().position(|&p| p == id) {
                Some(p) => cells[i] = p as u8,
                None if palette.len() < 256 => {
                    palette.push(id);
                    cells[i] = (palette.len() - 1) as u8;
                }
                None => {
                    let mut wide = Box::new([0u16; SECTION_VOLUME]);
                    for (dst, &src) in wide.iter_mut().zip(cells.iter()) {
                        *dst = u16::from(src);
                    }
                    let mut palette = std::mem::take(palette);
                    palette.push(id);
                    wide[i] = (palette.len() - 1) as u16;
                    *self = Self::Large { palette, cells: wide };
                }
            },
            Self::Large { palette, cells } => {
                let p = palette.iter().position(|&p| p == id).unwrap_or_else(|| {
                    palette.push(id);
                    palette.len() - 1
                });
                cells[i] = p as u16;
            }
        }
    }

    /// Bytes of block data held, for stats.
    pub fn heap_bytes(&self) -> usize {
        match self {
            Self::Uniform(_) => 0,
            Self::Small { palette, .. } => SECTION_VOLUME + 4 * palette.len(),
            Self::Large { palette, .. } => 2 * SECTION_VOLUME + 4 * palette.len(),
        }
    }
}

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

pub fn index(x: i32, y: i32, z: i32) -> usize {
    ((y * 16 + z) * 16 + x) as usize
}

#[derive(Default)]
pub struct World {
    sections: HashMap<IVec3, Blocks>,
    states: Vec<StateInfo>,
    asset_roots: Vec<String>,
}

impl World {
    /// Applies one update and records which sections need a new mesh: the section itself,
    /// and the neighbours whose border faces may have changed.
    pub fn apply(&mut self, update: Update, dirty: &mut HashSet<IVec3>, removed: &mut Vec<IVec3>) {
        match update {
            Update::Section(pos, blocks) => {
                if matches!(blocks, Blocks::Uniform(0)) {
                    if self.sections.remove(&pos).is_some() {
                        mark_with_neighbours(pos, dirty);
                    }
                } else {
                    self.sections.insert(pos, blocks);
                    mark_with_neighbours(pos, dirty);
                }
            }
            Update::SetBlock(block, id) => {
                let (pos, local) = (block.div_euclid(IVec3::splat(16)), block.rem_euclid(IVec3::splat(16)));
                self.sections
                    .entry(pos)
                    .or_insert(Blocks::Uniform(0))
                    .set(index(local.x, local.y, local.z), id);
                dirty.insert(pos);
                for (dir, _, _) in FACES {
                    let n = local + dir;
                    if n.min_element() < 0 || n.max_element() > 15 {
                        dirty.insert(pos + dir);
                    }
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
            Update::StateDef(id, info) => {
                let id = id as usize;
                if id >= self.states.len() {
                    self.states.resize(id + 1, StateInfo::default());
                }
                self.states[id] = info;
            }
            Update::AssetRoots(roots) => self.asset_roots = roots,
            Update::Reset => {
                removed.extend(self.sections.keys().copied());
                self.sections.clear();
                self.states.clear();
                dirty.clear();
            }
        }
    }

    pub fn contains(&self, pos: IVec3) -> bool {
        self.sections.contains_key(&pos)
    }

    pub fn state(&self, id: u32) -> &StateInfo {
        static UNKNOWN: std::sync::LazyLock<StateInfo> = std::sync::LazyLock::new(StateInfo::default);
        self.states.get(id as usize).unwrap_or(&UNKNOWN)
    }

    #[expect(dead_code, reason = "read by the asset loader")]
    pub fn asset_roots(&self) -> &[String] {
        &self.asset_roots
    }

    /// Sections, defined states, and bytes of block data, for stats.
    pub fn stats(&self) -> (usize, usize, usize) {
        (self.sections.len(), self.states.len(), self.sections.values().map(Blocks::heap_bytes).sum())
    }

    fn cube_at(&self, section: IVec3, x: i32, y: i32, z: i32) -> Option<Cube> {
        let offset = IVec3::new(x.div_euclid(16), y.div_euclid(16), z.div_euclid(16));
        let blocks = self.sections.get(&(section + offset))?;
        let id = blocks.get(index(x.rem_euclid(16), y.rem_euclid(16), z.rem_euclid(16)));
        self.state(id).cube()
    }

    /// Builds the mesh for one section. Returns an empty mesh for missing/fully hidden sections.
    pub fn mesh(&self, pos: IVec3) -> Mesh {
        let mut mesh = Mesh::default();
        let Some(blocks) = self.sections.get(&pos) else {
            return mesh;
        };
        // Look each palette entry up once instead of once per block.
        let cubes: HashMap<u32, Option<Cube>> = match blocks {
            Blocks::Uniform(id) => [(*id, self.state(*id).cube())].into(),
            Blocks::Small { palette, .. } | Blocks::Large { palette, .. } => {
                palette.iter().map(|&id| (id, self.state(id).cube())).collect()
            }
        };
        if cubes.values().all(Option::is_none) {
            return mesh;
        }
        let local = |x: i32, y: i32, z: i32| cubes[&blocks.get(index(x, y, z))];
        for y in 0..16 {
            for z in 0..16 {
                for x in 0..16 {
                    let Some(cube) = local(x, y, z) else {
                        continue;
                    };
                    for (dir, corners, shade) in FACES {
                        let (nx, ny, nz) = (x + dir.x, y + dir.y, z + dir.z);
                        let neighbour = if (0..16).contains(&nx) && (0..16).contains(&ny) && (0..16).contains(&nz) {
                            local(nx, ny, nz)
                        } else {
                            self.cube_at(pos, nx, ny, nz)
                        };
                        if hides(neighbour, cube) {
                            continue;
                        }
                        push_quad(&mut mesh, [x as u8, y as u8, z as u8], corners, color(cube, shade));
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
fn hides(neighbour: Option<Cube>, cube: Cube) -> bool {
    neighbour.is_some_and(|n| n.opaque || n == cube)
}

fn color(cube: Cube, shade: f32) -> [u8; 4] {
    let channel = |shift: u32| (((cube.color >> shift) & 0xFF) as f32 * shade) as u8;
    [channel(16), channel(8), channel(0), if cube.opaque { 255 } else { 200 }]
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

    const AIR: u32 = 1;
    const STONE: u32 = 2;
    const WATER: u32 = 3;
    const WATER_LOW: u32 = 4;
    const GRASS_PLANT: u32 = 5;

    fn world() -> World {
        let mut w = World::default();
        let (mut d, mut r) = (HashSet::new(), Vec::new());
        let def = |flags, map_color| StateInfo { flags, map_color, tint: u32::MAX, model: String::new() };
        for (id, info) in [
            (AIR, def(flags::INVISIBLE, 0)),
            (STONE, def(flags::OPAQUE | flags::FULL_CUBE | flags::COLLIDES, 0x707070)),
            (WATER, def(flags::LIQUID, 0x4040FF)),
            (WATER_LOW, def(flags::LIQUID, 0x4040FF)),
            (GRASS_PLANT, def(0, 0x7FB238)),
        ] {
            w.apply(Update::StateDef(id, info), &mut d, &mut r);
        }
        w
    }

    fn put(w: &mut World, pos: IVec3, blocks: &[(i32, i32, i32, u32)]) {
        let mut ids = vec![AIR; SECTION_VOLUME];
        for &(x, y, z, id) in blocks {
            ids[index(x, y, z)] = id;
        }
        w.apply(Update::Section(pos, Blocks::from_ids(&ids)), &mut HashSet::new(), &mut Vec::new());
    }

    fn faces(w: &World, pos: IVec3) -> usize {
        w.mesh(pos).vertices.len() / 4
    }

    #[test]
    fn single_block_has_six_faces() {
        let mut w = world();
        put(&mut w, IVec3::ZERO, &[(5, 5, 5, STONE)]);
        assert_eq!(faces(&w, IVec3::ZERO), 6);
        assert_eq!(w.mesh(IVec3::ZERO).indices.len(), 36);
    }

    #[test]
    fn touching_opaque_blocks_hide_shared_faces() {
        let mut w = world();
        put(&mut w, IVec3::ZERO, &[(5, 5, 5, STONE), (6, 5, 5, STONE)]);
        assert_eq!(faces(&w, IVec3::ZERO), 10);
    }

    #[test]
    fn faces_across_section_borders_are_culled() {
        let mut w = world();
        put(&mut w, IVec3::ZERO, &[(15, 0, 0, STONE)]);
        put(&mut w, IVec3::X, &[(0, 0, 0, STONE)]);
        assert_eq!(faces(&w, IVec3::ZERO), 5);
    }

    #[test]
    fn water_hides_water_of_any_level_but_not_stone() {
        let mut w = world();
        put(&mut w, IVec3::ZERO, &[(5, 5, 5, WATER), (6, 5, 5, WATER_LOW), (5, 6, 5, STONE)]);
        // Water: 6 - 1 shared - 1 under stone; low water: 6 - 1 shared; stone: all 6.
        assert_eq!(faces(&w, IVec3::ZERO), 4 + 5 + 6);
    }

    #[test]
    fn plants_and_air_are_not_drawn() {
        let mut w = world();
        put(&mut w, IVec3::ZERO, &[(1, 1, 1, GRASS_PLANT)]);
        assert_eq!(faces(&w, IVec3::ZERO), 0);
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
    fn storage_picks_the_smallest_form_and_grows_on_set() {
        assert!(matches!(Blocks::from_ids(&[7; SECTION_VOLUME]), Blocks::Uniform(7)));
        let mut ids = vec![0u32; SECTION_VOLUME];
        ids[10] = 9;
        let mut b = Blocks::from_ids(&ids);
        assert!(matches!(b, Blocks::Small { .. }));
        assert_eq!((b.get(10), b.get(11)), (9, 0));
        for i in 0..300u32 {
            b.set(i as usize, 1000 + i);
        }
        assert!(matches!(b, Blocks::Large { .. }));
        assert_eq!((b.get(0), b.get(299), b.get(300)), (1000, 1299, 0));
        let mut u = Blocks::Uniform(4);
        u.set(4095, 5);
        assert_eq!((u.get(0), u.get(4095)), (4, 5));
    }

    #[test]
    fn set_block_creates_sections_and_dirties_border_neighbours() {
        let mut w = world();
        let mut dirty = HashSet::new();
        w.apply(Update::SetBlock(IVec3::new(-1, 20, 31), STONE), &mut dirty, &mut Vec::new());
        // Block (-1, 20, 31) is in section (-1, 1, 1) at local (15, 4, 15).
        let expected: HashSet<IVec3> =
            [IVec3::new(-1, 1, 1), IVec3::new(0, 1, 1), IVec3::new(-1, 1, 2)].into();
        assert_eq!(dirty, expected);
        assert_eq!(faces(&w, IVec3::new(-1, 1, 1)), 6);
    }

    #[test]
    fn unload_removes_column_and_reset_drops_states() {
        let mut w = world();
        put(&mut w, IVec3::new(2, 0, 3), &[(0, 0, 0, STONE)]);
        put(&mut w, IVec3::new(2, 5, 3), &[(0, 0, 0, STONE)]);
        put(&mut w, IVec3::new(9, 0, 9), &[(0, 0, 0, STONE)]);
        let mut removed = Vec::new();
        w.apply(Update::UnloadChunk(2, 3), &mut HashSet::new(), &mut removed);
        assert_eq!(removed.len(), 2);
        assert!(w.contains(IVec3::new(9, 0, 9)));
        w.apply(Update::Reset, &mut HashSet::new(), &mut removed);
        assert_eq!(w.stats().1, 0);
        assert_eq!(*w.state(STONE), StateInfo::default());
    }
}
