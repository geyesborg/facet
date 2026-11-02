//! World mirror and mesher.
//!
//! Sections hold **state ids** (Java's per-world numbering, see `protocol.rs`), stored
//! palette-compressed: one id for uniform sections, otherwise a palette plus one- or
//! two-byte indices. The state table maps each id to what Java reported about it once.
//!
//! Each state draws a model baked on the Rust side (`models.rs`) from the asset roots;
//! the mesher emits its quads, culled against neighbours, with section-local positions so
//! the renderer can offset them camera-relative without losing float precision.

use std::collections::{HashMap, HashSet};
use std::sync::Arc;

use bytemuck::{Pod, Zeroable};
use glam::{IVec3, Vec3};

use crate::Update;
use crate::assets::Assets;
use crate::atlas::{Atlas, Image, decode_png};
use crate::models::{self, BakedQuad, BlockModel, Dir, Models};
use crate::noise;

/// Biome flag: grass colour follows the swamp noise (`BiomeSwamp.getGrassColorAtPos`).
const BIOME_SWAMP_NOISE: u32 = 1;
/// Biome flag: colour varies by position; real per-column colours arrive separately.
const BIOME_DYNAMIC: u32 = 2;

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
    /// Has a collision box (decides the flat-colour fallback).
    pub const COLLIDES: u32 = 1 << 4;
    /// Hides faces against the same state (glass, ice). Leaves don't: fancy leaves draw
    /// their inner faces, fast leaves are opaque anyway.
    pub const SELF_CULL: u32 = 1 << 5;
    /// `Block.EnumOffsetType`: random per-position offset (flowers, tall grass).
    pub const OFFSET_XZ: u32 = 1 << 6;
    pub const OFFSET_XYZ: u32 = 1 << 7;
    /// `BlockRenderLayer` ordinal: 0 solid, 1 cutout-mipped, 2 cutout, 3 translucent.
    pub const LAYER_SHIFT: u32 = 8;
    pub const LAYER_MASK: u32 = 0b11 << LAYER_SHIFT;
    /// Tinted quads take the biome's grass / foliage / water colour (blended 3x3) instead
    /// of the fixed default tint.
    pub const TINT_GRASS: u32 = 1 << 10;
    pub const TINT_FOLIAGE: u32 = 1 << 11;
    pub const TINT_WATER: u32 = 1 << 12;
    /// Tint varies by position in a way only Java knows; per-block colours arrive as tint records.
    pub const TINT_CUSTOM: u32 = 1 << 13;
    /// `isBlockNormalCube`: AO value 0.2.
    pub const NORMAL_CUBE: u32 = 1 << 14;
    /// `getLightOpacity() < 15`: light passes (Forge light matrix).
    pub const LIGHT_PASSES: u32 = 1 << 15;
    /// Bits 16..19: the state's own light emission (`getLightValue`).
    pub const LIGHT_SHIFT: u32 = 16;
    /// Bits 20..23: `BlockLiquid.LEVEL`.
    pub const LEVEL_SHIFT: u32 = 20;
    /// `Material.blocksMovement`.
    pub const BLOCKS_MOVEMENT: u32 = 1 << 24;
    /// Side face shape is `BlockFaceShape.SOLID`.
    pub const FACE_SOLID: u32 = 1 << 25;
    /// `Material.isSolid`.
    pub const MATERIAL_SOLID: u32 = 1 << 26;
}

/// Which biome colour a state's tinted quads use: index into a biome's `[grass, foliage, water]`.
fn biome_tint(flags: u32) -> Option<usize> {
    [flags::TINT_GRASS, flags::TINT_FOLIAGE, flags::TINT_WATER].iter().position(|&f| flags & f != 0)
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
const WHITE: u32 = 0xFFFFFF;
/// Model location prefix Java uses for fluids: `fluid:<still texture>`.
const FLUID_PREFIX: &str = "fluid:";

impl StateInfo {
    fn opaque(&self) -> bool {
        self.flags & flags::OPAQUE != 0
    }

    fn liquid(&self) -> bool {
        self.flags & flags::LIQUID != 0
    }

    /// Whether the flat-colour fallback should draw this state: full blocks, colliding blocks
    /// and liquids; non-colliding decorations without a model would otherwise become cubes.
    fn fallback_drawn(&self) -> bool {
        self.flags & flags::INVISIBLE == 0 && self.flags & (flags::LIQUID | flags::FULL_CUBE | flags::COLLIDES) != 0
    }

    fn fallback_color(&self) -> u32 {
        if self.map_color == 0 { GLASS_COLOR } else { self.map_color }
    }

    fn tint_or_white(&self) -> u32 {
        if self.tint == u32::MAX { WHITE } else { self.tint }
    }

    /// Vertex-alpha layer code: 0 solid (no alpha test), 64 translucent (blended, alpha test
    /// 0.1), 128 cutout-mipped (alpha test 0.5), 255 cutout (alpha test 0.5, no mipmapping,
    /// like vanilla's CUTOUT layer).
    fn layer_alpha(&self) -> u8 {
        match (self.flags & flags::LAYER_MASK) >> flags::LAYER_SHIFT {
            0 => 0,
            1 => 128,
            2 => 255,
            _ => TRANSLUCENT_LAYER,
        }
    }

    /// Vanilla `Block.getOffset`: a per-column pseudo-random shift for flowers and grass.
    fn offset(&self, block: IVec3) -> Vec3 {
        let xyz = self.flags & flags::OFFSET_XYZ != 0;
        if !xyz && self.flags & flags::OFFSET_XZ == 0 {
            return Vec3::ZERO;
        }
        let r = coordinate_random(block.x, 0, block.z);
        let nibble = |shift: u32| ((r >> shift) & 15) as f32 / 15.0;
        Vec3::new(
            (nibble(16) - 0.5) * 0.5,
            if xyz { (nibble(20) - 1.0) * 0.2 } else { 0.0 },
            (nibble(24) - 0.5) * 0.5,
        )
    }
}

/// `MathHelper.getCoordinateRandom`, overflow behaviour included (`x * 3129871` is an int multiply).
fn coordinate_random(x: i32, y: i32, z: i32) -> i64 {
    let mut i = i64::from(x.wrapping_mul(3_129_871)) ^ i64::from(z).wrapping_mul(116_129_781) ^ i64::from(y);
    i = i.wrapping_mul(i).wrapping_mul(42_317_861).wrapping_add(i.wrapping_mul(11));
    i
}

/// How a state is drawn: a baked model and the colour its tinted quads are multiplied by.
#[derive(Clone, Debug)]
struct Render {
    model: Arc<BlockModel>,
    tint: u32,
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
    /// Atlas coordinates.
    pub uv: [f32; 2],
    /// sRGB tint × shade; multiplies the texture. Alpha: 255 alpha-tested, 0 solid.
    pub color: [u8; 4],
    /// Packed lightmap coordinates (block, sky; level * 16, smoothed), unused, unused. The
    /// shader looks them up in vanilla's lightmap, so day/night needs no remesh.
    pub light: [u8; 4],
}

#[derive(Default)]
pub struct Mesh {
    pub vertices: Vec<Vertex>,
    pub indices: Vec<u32>,
    /// Translucent-layer quads, four vertices each, in mesh order; the renderer sorts them
    /// back to front for the camera (`BufferBuilder.sortVertexData`).
    pub translucent: Vec<Vertex>,
}

impl Mesh {
    /// Opaque and translucent vertices together (diagnostics).
    pub fn all_vertices(&self) -> Vec<Vertex> {
        self.vertices.iter().chain(&self.translucent).copied().collect()
    }

    pub fn is_empty(&self) -> bool {
        self.indices.is_empty() && self.translucent.is_empty()
    }
}

pub fn index(x: i32, y: i32, z: i32) -> usize {
    ((y * 16 + z) * 16 + x) as usize
}

pub struct World {
    sections: HashMap<IVec3, Blocks>,
    /// Biome id per column of each chunk, `z * 16 + x`.
    columns: HashMap<(i32, i32), Box<[u32; 256]>>,
    /// `[grass, foliage, water]` per biome id, `0xRRGGBB`.
    biomes: HashMap<u32, ([u32; 3], u32)>,
    /// Real per-block colours of `TINT_CUSTOM` states, per section and cell.
    tints: HashMap<IVec3, HashMap<u16, u32>>,
    /// Per section: block light nibbles then sky light nibbles, `NibbleArray` layout.
    light: HashMap<IVec3, Box<[u8; 4096]>>,
    /// Real `[grass, foliage]` per column for position-dependent biomes.
    column_colors: HashMap<(i32, i32), HashMap<u8, [u32; 2]>>,
    states: Vec<StateInfo>,
    /// Parallel to `states`: what each state draws, `None` for nothing.
    renders: Vec<Option<Render>>,
    asset_roots: Vec<String>,
    assets: Option<Assets>,
    atlas: Atlas,
    /// `textures/environment/{sun, moon_phases, clouds}.png`, loaded with the atlas.
    env: [Option<Arc<Image>>; 3],
    /// Bumped whenever the atlas is rebuilt, so the renderer re-uploads it.
    atlas_version: u64,
    models: Models,
}

impl Default for World {
    fn default() -> Self {
        Self {
            sections: HashMap::new(),
            columns: HashMap::new(),
            biomes: HashMap::new(),
            tints: HashMap::new(),
            light: HashMap::new(),
            column_colors: HashMap::new(),
            states: Vec::new(),
            renders: Vec::new(),
            asset_roots: Vec::new(),
            assets: None,
            atlas: Atlas::empty(),
            env: [None, None, None],
            atlas_version: 0,
            models: Models::default(),
        }
    }
}

impl World {
    /// Applies one update and records which sections need a new mesh: the section itself,
    /// and the neighbours whose border faces may have changed.
    pub fn apply(&mut self, update: Update, dirty: &mut HashSet<IVec3>, removed: &mut Vec<IVec3>) {
        match update {
            Update::Section(pos, blocks) => {
                // A full resend carries its own tint records.
                self.tints.remove(&pos);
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
                for dir in Dir::ALL {
                    let n = local + dir.offset();
                    if n.min_element() < 0 || n.max_element() > 15 {
                        dirty.insert(pos + dir.offset());
                    }
                }
            }
            Update::Overrides(pos, cells) => {
                if let Some(blocks) = self.sections.get_mut(&pos) {
                    for (cell, id) in cells {
                        blocks.set(usize::from(cell), id);
                    }
                    dirty.insert(pos);
                }
            }
            Update::Light(pos, light) => {
                self.light.insert(pos, light);
                mark_with_neighbours(pos, dirty);
            }
            Update::Probe(block) => {
                let (section, local) = (block.div_euclid(IVec3::splat(16)), block.rem_euclid(IVec3::splat(16)));
                let id = self.id_at(section, local);
                let state = self.state(id).clone();
                let m = self.light_matrix(section, local, &state);
                let fmt = |g: &[[[[f32; 2]; 2]; 2]; 3]| {
                    g.iter().flatten().flatten().flatten().map(|v| format!("{:.2}", v * 65535.0 / 32.0)).collect::<Vec<_>>().join(" ")
                };
                let ao: String = m.ao.iter().flatten().flatten().map(|&a| if a < 0.5 { '#' } else { '.' }).collect();
                log::info!(target: "rustvulkan", "rust probe {block} {} sky [{}] block [{}] ao {ao}", state.model, fmt(&m.sky), fmt(&m.block));
                let l = local.as_vec3();
                let top: Vec<String> = self
                    .mesh(section)
                    .all_vertices()
                    .into_iter()
                    .filter(|v| {
                        let p = Vec3::from(v.pos) - l;
                        p.x.abs() < 0.01 && (-0.001..=1.001).contains(&p.y) && (-0.001..=1.001).contains(&p.z)
                    })
                    .map(|v| {
                        let p = Vec3::from(v.pos) - l;
                        format!("({:.2},{:.2} rgb {},{},{} lm {},{})", p.y, p.z, v.color[0], v.color[1], v.color[2], v.light[0], v.light[1])
                    })
                    .collect();
                log::info!(target: "rustvulkan", "rust top {}", top.join(" "));
                let feet = block + IVec3::Y;
                let mut area = String::new();
                for dy in -1..=1 {
                    for dz in -3..=3 {
                        for dx in -3..=3 {
                            let p = feet + IVec3::new(dx, dy, dz);
                            let id = self.id_at(p.div_euclid(IVec3::splat(16)), p.rem_euclid(IVec3::splat(16)));
                            let m = &self.state(id).model;
                            let short = m.rsplit('/').next().unwrap_or(m);
                            area.push_str(if id == 0 { "air" } else { short });
                            area.push('#');
                            area.push_str(&((self.state(id).flags >> flags::LEVEL_SHIFT) & 15).to_string());
                            area.push(' ');
                        }
                        area.push('|');
                    }
                }
                log::info!(target: "rustvulkan", "rust area {feet} {area}");
            }
            Update::Tints(pos, cells) => {
                self.tints.entry(pos).or_default().extend(cells);
                dirty.insert(pos);
            }
            Update::Biome(id, colors, biome_flags) => {
                log::debug!(target: "rustvulkan", "biome {id}: grass {:06X} foliage {:06X} water {:06X} flags {biome_flags}", colors[0], colors[1], colors[2]);
                self.biomes.insert(id, (colors, biome_flags));
            }
            Update::ColumnColors(cx, cz, cols) => {
                self.column_colors.insert((cx, cz), cols.into_iter().collect());
                dirty.extend(
                    self.sections.keys().filter(|p| (p.x - cx).abs() <= 1 && (p.z - cz).abs() <= 1).copied(),
                );
            }
            Update::ChunkBiomes(cx, cz, ids) => {
                self.columns.insert((cx, cz), ids);
                // Blending reaches one block into neighbouring chunks.
                dirty.extend(
                    self.sections.keys().filter(|p| (p.x - cx).abs() <= 1 && (p.z - cz).abs() <= 1).copied(),
                );
            }
            Update::UnloadChunk(cx, cz) => {
                self.columns.remove(&(cx, cz));
                self.tints.retain(|p, _| p.x != cx || p.z != cz);
                self.light.retain(|p, _| p.x != cx || p.z != cz);
                self.column_colors.remove(&(cx, cz));
                let gone: Vec<IVec3> = self.sections.keys().filter(|p| p.x == cx && p.z == cz).copied().collect();
                for pos in gone {
                    self.sections.remove(&pos);
                    dirty.remove(&pos);
                    removed.push(pos);
                }
            }
            Update::StateDef(id, info) => {
                let tint_bits = info.flags & (flags::TINT_GRASS | flags::TINT_FOLIAGE | flags::TINT_WATER | flags::TINT_CUSTOM);
                if tint_bits != 0 || info.tint != u32::MAX {
                    log::debug!(target: "rustvulkan", "state {id} {}: tint kind {:#x}, default tint {:06X}", info.model, tint_bits >> 10, info.tint);
                }
                let id = id as usize;
                if id >= self.states.len() {
                    self.states.resize(id + 1, StateInfo::default());
                    self.renders.resize(id + 1, None);
                }
                self.renders[id] = self.render_for(&info);
                self.states[id] = info;
            }
            Update::AssetRoots(roots) => {
                if roots != self.asset_roots {
                    self.load_assets(roots);
                    for i in 0..self.states.len() {
                        self.renders[i] = self.render_for(&self.states[i].clone());
                    }
                    dirty.extend(self.sections.keys().copied());
                }
            }
            Update::Reset => {
                removed.extend(self.sections.keys().copied());
                self.sections.clear();
                self.columns.clear();
                self.biomes.clear();
                self.tints.clear();
                self.light.clear();
                self.column_colors.clear();
                // The next asset roots record reloads textures and models even if the paths
                // are unchanged (a resource reload sends reset + roots again).
                self.asset_roots.clear();
                self.states.clear();
                self.renders.clear();
                dirty.clear();
            }
        }
    }

    fn load_assets(&mut self, roots: Vec<String>) {
        let started = std::time::Instant::now();
        let mut assets = Assets::open(&roots);
        self.atlas = Atlas::build(&mut assets);
        self.env = ["sun", "moon_phases", "clouds"].map(|name| {
            let path = format!("assets/minecraft/textures/environment/{name}.png");
            assets.read(&path).and_then(|b| decode_png(&b).ok()).map(Arc::new)
        });
        self.atlas_version += 1;
        self.models = Models::default();
        self.assets = Some(assets);
        self.asset_roots = roots;
        log::info!(target: "rustvulkan", "assets loaded in {:?}", started.elapsed());
    }

    /// Bakes what a state draws. Models come from the asset roots; fluids get a cube of
    /// their still texture; anything without a usable model falls back to a flat-colour cube.
    fn render_for(&mut self, info: &StateInfo) -> Option<Render> {
        if info.flags & flags::INVISIBLE != 0 {
            return None;
        }
        if let Some(texture) = info.model.strip_prefix(FLUID_PREFIX) {
            let tile = self.atlas.tile(texture).unwrap_or(Atlas::MISSING);
            return Some(Render { model: Arc::new(models::cube(&self.atlas, tile, true)), tint: info.tint_or_white() });
        }
        if !info.model.is_empty()
            && let Some(assets) = self.assets.as_mut()
            && let Some(model) = self.models.bake(&info.model, assets, &self.atlas)
            && !model.quads.is_empty()
        {
            return Some(Render { model, tint: info.tint_or_white() });
        }
        info.fallback_drawn().then(|| Render {
            model: Arc::new(models::cube(&self.atlas, Atlas::WHITE, true)),
            tint: info.fallback_color(),
        })
    }

    pub fn contains(&self, pos: IVec3) -> bool {
        self.sections.contains_key(&pos)
    }

    pub fn state(&self, id: u32) -> &StateInfo {
        static UNKNOWN: std::sync::LazyLock<StateInfo> = std::sync::LazyLock::new(StateInfo::default);
        self.states.get(id as usize).unwrap_or(&UNKNOWN)
    }

    fn render(&self, id: u32) -> Option<&Render> {
        self.renders.get(id as usize).and_then(Option::as_ref)
    }

    pub fn atlas(&self) -> (&Atlas, u64) {
        (&self.atlas, self.atlas_version)
    }

    /// Sun, moon phases and clouds textures (same version as the atlas).
    pub fn environment(&self) -> &[Option<Arc<Image>>; 3] {
        &self.env
    }

    /// Sections, defined states, and bytes of block data, for stats.
    pub fn stats(&self) -> (usize, usize, usize) {
        (self.sections.len(), self.states.len(), self.sections.values().map(Blocks::heap_bytes).sum())
    }

    /// The state id at a position relative to `section`'s origin; 0 outside loaded sections.
    fn id_at(&self, section: IVec3, p: IVec3) -> u32 {
        let local = p.rem_euclid(IVec3::splat(16));
        self.sections
            .get(&(section + p.div_euclid(IVec3::splat(16))))
            .map_or(0, |b| b.get(index(local.x, local.y, local.z)))
    }

    /// Whether the neighbour `other` hides a face of `id` that touches it: opaque cubes hide
    /// everything; self-culling blocks (glass, ice) hide their own kind; liquids of the same
    /// kind hide each other whatever their level.
    fn hides(&self, other: u32, id: u32) -> bool {
        if other == 0 {
            return false;
        }
        let (n, s) = (self.state(other), self.state(id));
        if n.opaque() || (other == id && s.flags & flags::SELF_CULL != 0) {
            return true;
        }
        n.liquid() && s.liquid() && n.model == s.model
    }

    /// Biome colour `kind` (0 grass, 1 foliage, 2 water) at a block column, averaged over the
    /// 3x3 columns around it like `BiomeColorHelper`; `None` where no biome data is loaded.
    fn biome_color(&self, x: i32, z: i32, kind: usize) -> Option<u32> {
        let (mut sum, mut n) = ([0u32; 3], 0u32);
        for dz in -1..=1 {
            for dx in -1..=1 {
                let (bx, bz) = (x + dx, z + dz);
                let Some(ids) = self.columns.get(&(bx.div_euclid(16), bz.div_euclid(16))) else {
                    continue;
                };
                let id = ids[(bz.rem_euclid(16) * 16 + bx.rem_euclid(16)) as usize];
                let Some((colors, biome_flags)) = self.biomes.get(&id) else {
                    continue;
                };
                let (cx, cz, col) = (bx.div_euclid(16), bz.div_euclid(16), (bz.rem_euclid(16) * 16 + bx.rem_euclid(16)) as u8);
                let real = (kind < 2 && biome_flags & BIOME_DYNAMIC != 0)
                    .then(|| self.column_colors.get(&(cx, cz)).and_then(|c| c.get(&col)).map(|c| c[kind]))
                    .flatten();
                let c = match real {
                    Some(c) => c,
                    None if kind == 0 && biome_flags & BIOME_SWAMP_NOISE != 0 => noise::swamp_grass(bx, bz),
                    None => colors[kind],
                };
                sum = [sum[0] + (c >> 16 & 0xFF), sum[1] + (c >> 8 & 0xFF), sum[2] + (c & 0xFF)];
                n += 1;
            }
        }
        (n > 0).then(|| ((sum[0] / n) << 16) | ((sum[1] / n) << 8) | (sum[2] / n))
    }

    /// Per kind, the blended biome colour of each of a section's 16x16 columns (only kinds
    /// the section's states use).
    fn section_tints(&self, pos: IVec3, palette: &[u32]) -> [Option<Box<[Option<u32>; 256]>>; 3] {
        let mut out: [Option<Box<[Option<u32>; 256]>>; 3] = [None, None, None];
        for &id in palette {
            if let Some(kind) = biome_tint(self.state(id).flags)
                && out[kind].is_none()
            {
                let mut grid = Box::new([None; 256]);
                for (i, cell) in grid.iter_mut().enumerate() {
                    *cell = self.biome_color(pos.x * 16 + (i % 16) as i32, pos.z * 16 + (i / 16) as i32, kind);
                }
                out[kind] = Some(grid);
            }
        }
        out
    }

    /// (block, sky) light at a position relative to `section`. Sections without light data
    /// (air above the terrain) count as open sky.
    fn light_pair(&self, section: IVec3, p: IVec3) -> (u8, u8) {
        let local = p.rem_euclid(IVec3::splat(16));
        let Some(light) = self.light.get(&(section + p.div_euclid(IVec3::splat(16)))) else {
            return (0, 15);
        };
        let i = index(local.x, local.y, local.z);
        let nibble = |base: usize| (light[base + i / 2] >> ((i & 1) * 4)) & 15;
        (nibble(0), nibble(2048))
    }

    /// Forge `BlockInfo.updateLightMatrix` for the block at `here` (section-relative): the 3x3x3
    /// neighbourhood's light-passes flags, packed light (each cell's own emission) and AO
    /// values, folded into per-corner sky and block light matrices.
    fn light_matrix(&self, section: IVec3, here: IVec3, state: &StateInfo) -> LightMatrix {
        let mut t = [[[false; 3]; 3]; 3];
        let mut s = [[[0i32; 3]; 3]; 3];
        let mut b = [[[0i32; 3]; 3]; 3];
        let mut ao = [[[1.0f32; 3]; 3]; 3];
        for x in 0..3 {
            for y in 0..3 {
                for z in 0..3 {
                    let p = here + IVec3::new(x as i32 - 1, y as i32 - 1, z as i32 - 1);
                    let id = self.id_at(section, p);
                    let cell = self.state(id);
                    // getLightOpacity < 15 (air passes light).
                    t[x][y][z] = id == 0 || cell.flags & flags::LIGHT_PASSES != 0;
                    // Each cell's own getPackedLightmapCoords: liquids take the brighter of
                    // themselves and the cell above (BlockLiquid), others their stored light.
                    let (mut bl, mut sl) = self.light_pair(section, p);
                    if cell.liquid() {
                        let (ab, asl) = self.light_pair(section, p + IVec3::Y);
                        bl = bl.max(ab);
                        sl = sl.max(asl);
                    }
                    s[x][y][z] = i32::from(sl);
                    b[x][y][z] = i32::from(bl.max(((cell.flags >> flags::LIGHT_SHIFT) & 15) as u8));
                    ao[x][y][z] = if cell.flags & flags::NORMAL_CUBE != 0 { 0.2 } else { 1.0 };
                }
            }
        }
        // doesSideBlockRendering (isOpaqueCube by default): sides that don't hide the
        // neighbour get at least the centre's light minus one.
        if !state.opaque() {
            for dir in Dir::ALL {
                let o = dir.offset() + IVec3::ONE;
                let (x, y, z) = (o.x as usize, o.y as usize, o.z as usize);
                s[x][y][z] = (s[1][1][1] - 1).max(s[x][y][z]);
                b[x][y][z] = (b[1][1][1] - 1).max(b[x][y][z]);
            }
        }
        let combine = |c: i32, s1: i32, s2: i32, s3: i32, t0: bool, t1: bool, t2: bool, t3: bool| -> f32 {
            let c = if c == 0 && !t0 { (s1.max(s2) - 1).max(0) } else { c };
            let s1 = if s1 == 0 && !t1 { (c - 1).max(0) } else { s1 };
            let s2 = if s2 == 0 && !t2 { (c - 1).max(0) } else { s2 };
            let s3 = if s3 == 0 && !t3 { (s1.max(s2) - 1).max(0) } else { s3 };
            (c + s1 + s2 + s3) as f32 * 32.0 / (4.0 * 65535.0)
        };
        let mut m = LightMatrix { sky: [[[[0.0; 2]; 2]; 2]; 3], block: [[[[0.0; 2]; 2]; 2]; 3], ao };
        for x in 0..2 {
            for y in 0..2 {
                for z in 0..2 {
                    let (x1, y1, z1) = (x * 2, y * 2, z * 2);
                    for (grid, out) in [(&s, &mut m.sky), (&b, &mut m.block)] {
                        let v = |a: usize, b2: usize, c: usize| grid[a][b2][c];
                        let (xyz, txyz) = (v(x1, y1, z1), t[x1][y1][z1]);
                        let (xz, xy, yz) = (v(x1, 1, z1), v(x1, y1, 1), v(1, y1, z1));
                        let (txz, txy, tyz) = (t[x1][1][z1], t[x1][y1][1], t[1][y1][z1]);
                        let (sx, sy, sz) = (v(x1, 1, 1), v(1, y1, 1), v(1, 1, z1));
                        let (tx, ty, tz) = (t[x1][1][1], t[1][y1][1], t[1][1][z1]);
                        out[0][x][y][z] = combine(sx, xz, xy, if txz || txy { xyz } else { sx }, tx, txz, txy, if txz || txy { txyz } else { tx });
                        out[1][x][y][z] = combine(sy, xy, yz, if txy || tyz { xyz } else { sy }, ty, txy, tyz, if txy || tyz { txyz } else { ty });
                        out[2][x][y][z] = combine(sz, yz, xz, if tyz || txz { xyz } else { sz }, tz, tyz, txz, if tyz || txz { txyz } else { tz });
                    }
                }
            }
        }
        m
    }

    /// Forge `BlockInfo.updateFlatLighting`: packed light of the block's own cell and its six
    /// neighbours, all with the drawn block's emission (`state.getPackedLightmapCoords`).
    fn flat_lights(&self, section: IVec3, here: IVec3, emission: u8) -> [(u8, u8); 7] {
        let at = |p: IVec3| {
            let (b, s) = self.light_pair(section, p);
            (b.max(emission), s)
        };
        let mut out = [at(here); 7];
        for (i, dir) in FORGE_SIDES.iter().enumerate() {
            out[i + 1] = at(here + dir.offset());
        }
        out
    }
    fn same_fluid(&self, other: u32, id: u32) -> bool {
        let (a, b) = (self.state(other), self.state(id));
        a.liquid() && a.model == b.model
    }

    fn level(&self, id: u32) -> i32 {
        ((self.state(id).flags >> flags::LEVEL_SHIFT) & 15) as i32
    }

    /// `BlockLiquid.getRenderedDepth`: the level (falling counts as 0), -1 for other materials.
    fn rendered_depth(&self, other: u32, id: u32) -> i32 {
        if !self.same_fluid(other, id) {
            return -1;
        }
        let l = self.level(other);
        if l >= 8 { 0 } else { l }
    }

    /// `BlockFluidRenderer.getFluidHeight` for the corner at `p` (section-relative).
    fn fluid_height(&self, section: IVec3, p: IVec3, id: u32) -> f32 {
        let (mut count, mut sum) = (0i32, 0.0f32);
        for j in 0..4 {
            let q = p + IVec3::new(-(j & 1), 0, -((j >> 1) & 1));
            if self.same_fluid(self.id_at(section, q + IVec3::Y), id) {
                return 1.0;
            }
            let other = self.id_at(section, q);
            if self.same_fluid(other, id) {
                let k = self.level(other);
                // getLiquidHeightPercent: (level, falling as 0) + 1, over 9.
                let percent = ((if k >= 8 { 0 } else { k }) + 1) as f32 / 9.0;
                if k >= 8 || k == 0 {
                    sum += percent * 10.0;
                    count += 10;
                }
                sum += percent;
                count += 1;
            } else if other == 0 || self.state(other).flags & flags::MATERIAL_SOLID == 0 {
                sum += 1.0;
                count += 1;
            }
        }
        1.0 - sum / count as f32
    }

    /// `BlockLiquid.getSlopeAngle` via `getFlow`: the flow direction's angle, or -1000 when
    /// still. (The downward-current term only rescales the vector, so it can't change the angle.)
    fn slope_angle(&self, section: IVec3, p: IVec3, id: u32) -> f32 {
        let depth = self.rendered_depth(id, id);
        let (mut dx, mut dz) = (0.0f64, 0.0f64);
        // EnumFacing.Plane.HORIZONTAL order: north, east, south, west.
        for off in [IVec3::NEG_Z, IVec3::X, IVec3::Z, IVec3::NEG_X] {
            let n = p + off;
            let other = self.id_at(section, n);
            let mut j = self.rendered_depth(other, id);
            if j < 0 {
                let blocks = other != 0 && self.state(other).flags & flags::BLOCKS_MOVEMENT != 0;
                if !blocks {
                    j = self.rendered_depth(self.id_at(section, n - IVec3::Y), id);
                    if j >= 0 {
                        let k = j - (depth - 8);
                        dx += f64::from(off.x * k);
                        dz += f64::from(off.z * k);
                    }
                }
            } else {
                let l = j - depth;
                dx += f64::from(off.x * l);
                dz += f64::from(off.z * l);
            }
        }
        if dx == 0.0 && dz == 0.0 { -1000.0 } else { (dz.atan2(dx) - std::f64::consts::FRAC_PI_2) as f32 }
    }

    /// `BlockLiquid.getPackedLightmapCoords`: per component, the max of the cell and the one above.
    fn fluid_light(&self, section: IVec3, p: IVec3) -> [u8; 2] {
        let (b0, s0) = self.light_pair(section, p);
        let (b1, s1) = self.light_pair(section, p + IVec3::Y);
        [b0.max(b1) * 16, s0.max(s1) * 16]
    }

    /// Port of `BlockFluidRenderer.renderFluid` (vanilla liquids).
    fn fluid(&self, mesh: &mut Mesh, section: IVec3, here: IVec3, id: u32, tint: u32, layer: u8) {
        let state = self.state(id);
        let still_name = state.model.strip_prefix(FLUID_PREFIX).unwrap_or_default();
        let lava = still_name.contains("lava");
        let tile = |name: &str| self.atlas.rect(self.atlas.tile(name).unwrap_or(Atlas::MISSING));
        let still = tile(still_name);
        let flow = tile(&still_name.replace("_still", "_flow"));
        let overlay = tile("minecraft:blocks/water_overlay");
        let f = |shift: u32| ((tint >> shift) & 0xFF) as f32 / 255.0;
        let (cr, cg, cb) = (f(16), f(8), f(0));
        let byte = |v: f32| (v * 255.0) as u8;
        let side_rendered = |off: IVec3| {
            let other = self.id_at(section, here + off);
            !self.same_fluid(other, id) && (off == IVec3::Y || other == 0 || !self.state(other).opaque())
        };
        let up = side_rendered(IVec3::Y);
        let down = side_rendered(IVec3::NEG_Y);
        let sides = [IVec3::NEG_Z, IVec3::Z, IVec3::NEG_X, IVec3::X].map(side_rendered);
        let mut h = [
            self.fluid_height(section, here, id),
            self.fluid_height(section, here + IVec3::Z, id),
            self.fluid_height(section, here + IVec3::new(1, 0, 1), id),
            self.fluid_height(section, here + IVec3::X, id),
        ];
        let o = here.as_vec3();
        let mut quad = |p: [Vec3; 4], uv: [[f32; 2]; 4], color: [u8; 3], light: [u8; 2]| {
            let base = if layer == TRANSLUCENT_LAYER { mesh.translucent.len() as u32 } else { mesh.vertices.len() as u32 };
            let verts = (0..4).map(|i| Vertex {
                pos: (o + p[i]).to_array(),
                uv: uv[i],
                color: [color[0], color[1], color[2], layer],
                light: [light[0], light[1], 0, 0],
            });
            if layer == TRANSLUCENT_LAYER {
                mesh.translucent.extend(verts);
            } else {
                mesh.vertices.extend(verts);
                mesh.indices.extend_from_slice(&[base, base + 1, base + 2, base, base + 2, base + 3]);
            }
        };
        let v = Vec3::new;
        if up {
            let angle = self.slope_angle(section, here, id);
            let sprite = if angle > -999.0 { flow } else { still };
            for x in &mut h {
                *x -= 0.001;
            }
            let at = |u: f32, w: f32| sprite.at(u / 16.0, w / 16.0);
            let uv = if angle < -999.0 {
                [at(0.0, 0.0), at(0.0, 16.0), at(16.0, 16.0), at(16.0, 0.0)]
            } else {
                let (s, c) = (crate::sky::mc_sin(angle) * 0.25, crate::sky::mc_cos(angle) * 0.25);
                [
                    at(8.0 + (-c - s) * 16.0, 8.0 + (-c + s) * 16.0),
                    at(8.0 + (-c + s) * 16.0, 8.0 + (c + s) * 16.0),
                    at(8.0 + (c + s) * 16.0, 8.0 + (c - s) * 16.0),
                    at(8.0 + (c - s) * 16.0, 8.0 + (-c - s) * 16.0),
                ]
            };
            let light = self.fluid_light(section, here);
            let color = [byte(cr), byte(cg), byte(cb)];
            let top = [v(0.0, h[0], 0.0), v(0.0, h[1], 1.0), v(1.0, h[2], 1.0), v(1.0, h[3], 0.0)];
            quad(top, uv, color, light);
            if self.renders_sides_above(section, here + IVec3::Y, id) {
                quad([top[0], top[3], top[2], top[1]], [uv[0], uv[3], uv[2], uv[1]], color, light);
            }
        }
        if down {
            let light = self.fluid_light(section, here - IVec3::Y);
            let (u0, u1, v0, v1) = (still.u0, still.u1, still.v0, still.v1);
            let c = byte(0.5);
            quad([v(0.0, 0.0, 1.0), v(0.0, 0.0, 0.0), v(1.0, 0.0, 0.0), v(1.0, 0.0, 1.0)], [[u0, v1], [u0, v0], [u1, v0], [u1, v1]], [c, c, c], light);
        }
        let e = 0.001f32;
        for (i, off) in [IVec3::NEG_Z, IVec3::Z, IVec3::NEG_X, IVec3::X].into_iter().enumerate() {
            if !sides[i] {
                continue;
            }
            let neighbour = self.id_at(section, here + off);
            let use_overlay = !lava && neighbour != 0 && self.state(neighbour).flags & flags::FACE_SOLID != 0;
            let sprite = if use_overlay { overlay } else { flow };
            let (h1, h2, a, b) = match i {
                0 => (h[0], h[3], v(0.0, 0.0, e), v(1.0, 0.0, e)),
                1 => (h[2], h[1], v(1.0, 0.0, 1.0 - e), v(0.0, 0.0, 1.0 - e)),
                2 => (h[1], h[0], v(e, 0.0, 1.0), v(e, 0.0, 0.0)),
                _ => (h[3], h[2], v(1.0 - e, 0.0, 0.0), v(1.0 - e, 0.0, 1.0)),
            };
            let at = |u: f32, w: f32| sprite.at(u / 16.0, w / 16.0);
            let (uv_a_top, uv_b_top) = (at(0.0, (1.0 - h1) * 16.0 * 0.5), at(8.0, (1.0 - h2) * 16.0 * 0.5));
            let (uv_b_bottom, uv_a_bottom) = (at(8.0, 8.0), at(0.0, 8.0));
            let light = self.fluid_light(section, here + off);
            let shade = if i < 2 { 0.8 } else { 0.6 };
            let color = [byte(shade * cr), byte(shade * cg), byte(shade * cb)];
            let pts = [a + v(0.0, h1, 0.0), b + v(0.0, h2, 0.0), b, a];
            let uvs = [uv_a_top, uv_b_top, uv_b_bottom, uv_a_bottom];
            quad(pts, uvs, color, light);
            if !use_overlay {
                quad([pts[3], pts[2], pts[1], pts[0]], [uvs[3], uvs[2], uvs[1], uvs[0]], color, light);
            }
        }
    }

    /// `BlockLiquid.shouldRenderSides`: any of the 3x3 cells at `p`'s level is neither this
    /// fluid nor a full block.
    fn renders_sides_above(&self, section: IVec3, p: IVec3, id: u32) -> bool {
        (-1..=1).any(|x| {
            (-1..=1).any(|z| {
                let other = self.id_at(section, p + IVec3::new(x, 0, z));
                !self.same_fluid(other, id) && (other == 0 || !self.state(other).opaque())
            })
        })
    }
    /// Builds the mesh for one section. Returns an empty mesh for missing/fully hidden sections.
    pub fn mesh(&self, pos: IVec3) -> Mesh {
        let mut mesh = Mesh::default();
        let Some(blocks) = self.sections.get(&pos) else {
            return mesh;
        };
        let palette: &[u32] = match blocks {
            Blocks::Uniform(id) => std::slice::from_ref(id),
            Blocks::Small { palette, .. } | Blocks::Large { palette, .. } => palette,
        };
        if palette.iter().all(|&id| self.render(id).is_none()) {
            return mesh;
        }
        let tints = self.section_tints(pos, palette);
        let custom = self.tints.get(&pos);
        for y in 0..16 {
            for z in 0..16 {
                for x in 0..16 {
                    let id = blocks.get(index(x, y, z));
                    let Some(render) = self.render(id) else {
                        continue;
                    };
                    let here = IVec3::new(x, y, z);
                    let state = self.state(id);
                    let origin = here.as_vec3() + state.offset(pos * 16 + here);
                    let cutout = state.layer_alpha();
                    let emission = ((state.flags >> flags::LIGHT_SHIFT) & 15) as u8;
                    let smooth = render.model.ambient_occlusion && emission == 0;
                    let full = state.flags & flags::FULL_CUBE != 0;
                    let shift = state.offset(pos * 16 + here);
                    let matrix = smooth.then(|| self.light_matrix(pos, here, state));
                    let flat = (!smooth).then(|| self.flat_lights(pos, here, emission));
                    let tint = if state.flags & flags::TINT_CUSTOM != 0 {
                        custom.and_then(|c| c.get(&(index(x, y, z) as u16))).copied()
                    } else {
                        biome_tint(state.flags)
                            .and_then(|kind| tints[kind].as_ref())
                            .and_then(|grid| grid[(z * 16 + x) as usize])
                    }
                    .unwrap_or(render.tint);
                    if state.liquid() && state.model.starts_with(FLUID_PREFIX) {
                        if *NO_WATER.get_or_init(|| std::fs::read_to_string("rustvulkan-debug.txt").is_ok_and(|s| s.contains("nowater"))) {
                            continue;
                        }
                        self.fluid(&mut mesh, pos, here, id, if state.flags & flags::TINT_WATER != 0 { tint } else { WHITE }, cutout);
                        continue;
                    }
                    for quad in &render.model.quads {
                        if let Some(dir) = quad.cull {
                            let n = here + dir.offset();
                            let other = if n.min_element() >= 0 && n.max_element() <= 15 {
                                blocks.get(index(n.x, n.y, n.z))
                            } else {
                                self.id_at(pos, n)
                            };
                            if self.hides(other, id) {
                                continue;
                            }
                        }
                        // Forge light pipeline (ForgeBlockModelRenderer, on by default):
                        // VertexLighterSmoothAo when vanilla would smooth-light, else VertexLighterFlat.
                        let n = quad_normal(&quad.pos);
                        let tint_rgb = quad.tinted.then(|| {
                            let c = |shift: u32| ((tint >> shift) & 0xFF) as f32 / 255.0;
                            [c(16), c(8), c(0)]
                        });
                        let d = if quad.diffuse { diffuse(n) } else { 1.0 };
                        let mut colors = [[0u8; 3]; 4];
                        let mut lights = [[0u8; 2]; 4];
                        for i in 0..4 {
                            let p = quad.pos[i] + shift - Vec3::splat(0.5) + n * 0.5;
                            let (lm, ao) = match (&matrix, &flat) {
                                (Some(m), _) => {
                                    let (bl, sl) = calc_lightmap(m, p.x, p.y, p.z);
                                    ([pack_light(bl), pack_light(sl)], get_ao(m, p.x, p.y, p.z))
                                }
                                (None, Some(f)) => {
                                    let (bl, sl) = f[flat_side(n, p.x, p.y, p.z, full)];
                                    let unit = |l: u8| pack_light(f32::from(l) * 32.0 / 65535.0);
                                    ([unit(bl), unit(sl)], 1.0)
                                }
                                (None, None) => ([0, 0], 1.0),
                            };
                            let base = tint_rgb.unwrap_or([1.0; 3]);
                            colors[i] = base.map(|c| pack_color(c * ao * d));
                            lights[i] = lm;
                        }
                        push_quad(&mut mesh, origin, quad, colors, lights, cutout);
                    }
                }
            }
        }
        mesh
    }
}

fn mark_with_neighbours(pos: IVec3, dirty: &mut HashSet<IVec3>) {
    dirty.insert(pos);
    for dir in Dir::ALL {
        dirty.insert(pos + dir.offset());
    }
}

/// `EnumFacing` order; Forge indexes the flat packed lights by `side.ordinal() + 1`.
const FORGE_SIDES: [Dir; 6] = [Dir::Down, Dir::Up, Dir::North, Dir::South, Dir::West, Dir::East];

/// Forge `BlockInfo`'s per-corner light matrices and AO values for one block.
struct LightMatrix {
    sky: [[[[f32; 2]; 2]; 2]; 3],
    block: [[[[f32; 2]; 2]; 2]; 3],
    ao: [[[f32; 3]; 3]; 3],
}

/// Forge `VertexLighterSmoothAo.calcLightmap`: (block, sky) in Forge's lightmap units.
fn calc_lightmap(m: &LightMatrix, mut x: f32, mut y: f32, mut z: f32) -> (f32, f32) {
    x *= 2.0;
    y *= 2.0;
    z *= 2.0;
    let l2 = x * x + y * y + z * z;
    if l2 > 6.0 - 2e-2 {
        let s = ((6.0 - 2e-2) / l2).sqrt();
        x *= s;
        y *= s;
        z *= s;
    }
    let (ax, ay, az) = (x.abs(), y.abs(), z.abs());
    let e1 = 1.0 + 1e-4;
    let edge = |v: f32| if v < 0.0 { -2.0 + 1e-4 } else { 2.0 - 1e-4 };
    if ax > 2.0 - 1e-4 && ay <= e1 && az <= e1 {
        x = edge(x);
    } else if ay > 2.0 - 1e-4 && az <= e1 && ax <= e1 {
        y = edge(y);
    } else if az > 2.0 - 1e-4 && ax <= e1 && ay <= e1 {
        z = edge(z);
    }
    let (ax, ay, az) = (x.abs(), y.abs(), z.abs());
    if ax <= e1 && ay + az > 3.0 - 1e-4 {
        let s = (3.0 - 1e-4) / (ay + az);
        y *= s;
        z *= s;
    } else if ay <= e1 && az + ax > 3.0 - 1e-4 {
        let s = (3.0 - 1e-4) / (az + ax);
        z *= s;
        x *= s;
    } else if az <= e1 && ax + ay > 3.0 - 1e-4 {
        let s = (3.0 - 1e-4) / (ax + ay);
        x *= s;
        y *= s;
    } else if ax + ay + az > 4.0 - 1e-4 {
        let s = (4.0 - 1e-4) / (ax + ay + az);
        x *= s;
        y *= s;
        z *= s;
    }
    let (mut bl, mut sl, mut s) = (0.0f32, 0.0f32, 0.0f32);
    for ix in 0..2 {
        for iy in 0..2 {
            for iz in 0..2 {
                let sign = |i: usize| if i == 0 { 1.0 } else { -1.0 };
                let vx = x * sign(ix);
                let vy = y * sign(iy);
                let vz = z * sign(iz);
                let s3 = vx + vy + vz + 4.0;
                let sx = vy + vz + 3.0;
                let sy = vz + vx + 3.0;
                let sz = vx + vy + 3.0;
                let bx = (2.0 * vx + vy + vz + 6.0) / (s3 * sy * sz * (vx + 2.0));
                s += bx;
                bl += bx * m.block[0][ix][iy][iz];
                sl += bx * m.sky[0][ix][iy][iz];
                let by = (2.0 * vy + vz + vx + 6.0) / (s3 * sz * sx * (vy + 2.0));
                s += by;
                bl += by * m.block[1][ix][iy][iz];
                sl += by * m.sky[1][ix][iy][iz];
                let bz = (2.0 * vz + vx + vy + 6.0) / (s3 * sx * sy * (vz + 2.0));
                s += bz;
                bl += bz * m.block[2][ix][iy][iz];
                sl += bz * m.sky[2][ix][iy][iz];
            }
        }
    }
    let max = 15.0 * 32.0 / 65535.0;
    ((bl / s).clamp(0.0, max), (sl / s).clamp(0.0, max))
}

/// Forge `VertexLighterSmoothAo.getAo`: trilinear blend of the 3x3x3 AO values.
fn get_ao(m: &LightMatrix, mut x: f32, mut y: f32, mut z: f32) -> f32 {
    let sx = if x < 0.0 { 1 } else { 2 };
    let sy = if y < 0.0 { 1 } else { 2 };
    let sz = if z < 0.0 { 1 } else { 2 };
    if x < 0.0 {
        x += 1.0;
    }
    if y < 0.0 {
        y += 1.0;
    }
    if z < 0.0 {
        z += 1.0;
    }
    let ao = &m.ao;
    let mut a = 0.0;
    a += ao[sx - 1][sy - 1][sz - 1] * (1.0 - x) * (1.0 - y) * (1.0 - z);
    a += ao[sx - 1][sy - 1][sz] * (1.0 - x) * (1.0 - y) * z;
    a += ao[sx - 1][sy][sz - 1] * (1.0 - x) * y * (1.0 - z);
    a += ao[sx - 1][sy][sz] * (1.0 - x) * y * z;
    a += ao[sx][sy - 1][sz - 1] * x * (1.0 - y) * (1.0 - z);
    a += ao[sx][sy - 1][sz] * x * (1.0 - y) * z;
    a += ao[sx][sy][sz - 1] * x * y * (1.0 - z);
    a += ao[sx][sy][sz] * x * y * z;
    a.clamp(0.0, 1.0)
}

/// `LightUtil.diffuseLight`.
fn diffuse(n: Vec3) -> f32 {
    (n.x * n.x * 0.6 + n.y * n.y * ((3.0 + n.y) / 4.0) + n.z * n.z * 0.8).min(1.0)
}

/// The quad normal as Forge stores it (`ForgeHooksClient.fillNormal`: bytes of n * 127).
fn quad_normal(pos: &[Vec3; 4]) -> Vec3 {
    let n = (pos[2] - pos[0]).cross(pos[3] - pos[1]).normalize_or_zero();
    let q = |v: f32| ((v * 127.0) as i32 as i8) as f32 / 127.0;
    Vec3::new(q(n.x), q(n.y), q(n.z))
}

/// Forge `VertexLighterFlat.updateLightmap`'s side choice: which of the 7 flat lights a vertex uses.
fn flat_side(n: Vec3, x: f32, y: f32, z: f32, full: bool) -> usize {
    let (e1, e2) = (1.0 - 1e-2, 0.95);
    let side = if (full || y < -e1) && n.y < -e2 {
        Some(0)
    } else if (full || y > e1) && n.y > e2 {
        Some(1)
    } else if (full || z < -e1) && n.z < -e2 {
        Some(2)
    } else if (full || z > e1) && n.z > e2 {
        Some(3)
    } else if (full || x < -e1) && n.x < -e2 {
        Some(4)
    } else if (full || x > e1) && n.x > e2 {
        Some(5)
    } else {
        None
    };
    side.map_or(0, |s| s + 1)
}

/// `LightUtil.pack`: floats to normalised bytes / shorts with rounding.
fn pack_color(c: f32) -> u8 {
    (c * 255.0).round().clamp(0.0, 255.0) as u8
}

fn pack_light(l: f32) -> u8 {
    (l * 32767.0).round().clamp(0.0, 255.0) as u8
}

/// A/B diagnostic: "nowater" in rustvulkan-debug.txt skips fluids entirely.
static NO_WATER: std::sync::OnceLock<bool> = std::sync::OnceLock::new();

/// The translucent layer's vertex-alpha code.
pub const TRANSLUCENT_LAYER: u8 = 64;

/// Colour alpha carries the layer code (see `StateInfo::layer_alpha`).
fn push_quad(mesh: &mut Mesh, origin: Vec3, quad: &BakedQuad, colors: [[u8; 3]; 4], lights: [[u8; 2]; 4], layer: u8) {
    let vertex = |i: usize| {
        let [r, g, b] = colors[i];
        Vertex {
            pos: (origin + quad.pos[i]).to_array(),
            uv: quad.uv[i],
            color: [r, g, b, layer],
            light: [lights[i][0], lights[i][1], 0, 0],
        }
    };
    if layer == TRANSLUCENT_LAYER {
        mesh.translucent.extend((0..4).map(vertex));
        return;
    }
    let base = mesh.vertices.len() as u32;
    mesh.vertices.extend((0..4).map(vertex));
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
    const GLASS: u32 = 6;
    const LEAVES: u32 = 7;

    fn world() -> World {
        let mut w = World::default();
        let (mut d, mut r) = (HashSet::new(), Vec::new());
        let def = |flags, map_color| StateInfo { flags, map_color, tint: u32::MAX, model: String::new() };
        for (id, info) in [
            (AIR, def(flags::INVISIBLE | flags::LIGHT_PASSES, 0)),
            (STONE, def(flags::OPAQUE | flags::FULL_CUBE | flags::COLLIDES | flags::NORMAL_CUBE, 0x707070)),
            (WATER, def(flags::LIQUID, 0x4040FF)),
            (WATER_LOW, def(flags::LIQUID, 0x4040FF)),
            (GRASS_PLANT, def(0, 0x7FB238)),
            (GLASS, def(flags::FULL_CUBE | flags::COLLIDES | flags::SELF_CULL, 0)),
            (LEAVES, def(flags::FULL_CUBE | flags::COLLIDES | (1 << flags::LAYER_SHIFT), 0x48B518)),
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
    fn glass_hides_glass_but_not_stone_behind_it() {
        let mut w = world();
        put(&mut w, IVec3::ZERO, &[(5, 5, 5, GLASS), (6, 5, 5, GLASS), (7, 5, 5, STONE)]);
        // Glass pair: 12 - 2 shared - 1 against stone; stone keeps its face toward glass.
        assert_eq!(faces(&w, IVec3::ZERO), 9 + 6);
    }

    #[test]
    fn leaves_keep_inner_faces_and_are_alpha_tested() {
        let mut w = world();
        put(&mut w, IVec3::ZERO, &[(5, 5, 5, LEAVES), (6, 5, 5, LEAVES)]);
        let mesh = w.mesh(IVec3::ZERO);
        assert_eq!(mesh.vertices.len() / 4, 12, "fancy leaves draw the faces between them");
        assert!(mesh.vertices.iter().all(|v| v.color[3] == 128), "cutout-mipped layer (leaves)");
        put(&mut w, IVec3::ZERO, &[(5, 5, 5, STONE)]);
        assert!(w.mesh(IVec3::ZERO).vertices.iter().all(|v| v.color[3] == 0), "solid layer");
    }

    #[test]
    fn offsets_match_vanilla() {
        // Vanilla Block.getOffset for (0, y, 0) and (1, y, 2), XZ type.
        let s = StateInfo { flags: flags::OFFSET_XZ, ..StateInfo::default() };
        let check = |x: i32, z: i32| {
            let r = coordinate_random(x, 0, z);
            let expect = |shift: u32| (((r >> shift) & 15) as f32 / 15.0 - 0.5) * 0.5;
            let o = s.offset(IVec3::new(x, 70, z));
            assert_eq!((o.x, o.y, o.z), (expect(16), 0.0, expect(24)));
            assert!(o.x.abs() <= 0.25 && o.z.abs() <= 0.25);
        };
        check(0, 0);
        check(1, 2);
        check(-30_000_000, 29_999_999);
        assert_eq!(coordinate_random(1, 0, 2), {
            let i: i64 = 3_129_871 ^ (2 * 116_129_781);
            i.wrapping_mul(i).wrapping_mul(42_317_861).wrapping_add(i * 11)
        });
        assert_eq!(StateInfo::default().offset(IVec3::ONE), Vec3::ZERO);
    }

    #[test]
    fn biome_tint_blends_3x3_and_falls_back_to_the_default() {
        let mut w = world();
        let (mut d, mut r) = (HashSet::new(), Vec::new());
        const GRASS: u32 = 8;
        let info = StateInfo {
            flags: flags::OPAQUE | flags::FULL_CUBE | flags::COLLIDES | flags::TINT_GRASS,
            map_color: 0x7FB238,
            tint: 0x112233,
            model: String::new(),
        };
        w.apply(Update::StateDef(GRASS, info), &mut d, &mut r);
        put(&mut w, IVec3::ZERO, &[(0, 0, 0, GRASS), (8, 0, 8, GRASS)]);
        // No biome data yet: the default tint isn't used by the flat fallback (map colour is),
        // but biome_color reports nothing.
        assert_eq!(w.biome_color(8, 8, 0), None);
        w.apply(Update::Biome(1, [0x000000, 0, 0], 0), &mut d, &mut r);
        w.apply(Update::Biome(2, [0x909090, 0, 0], 0), &mut d, &mut r);
        let mut ids = Box::new([1u32; 256]);
        ids[0] = 2; // column (0, 0) is the other biome
        w.apply(Update::ChunkBiomes(0, 0, ids), &mut d, &mut r);
        assert!(d.contains(&IVec3::ZERO), "chunk biomes remesh the column");
        assert_eq!(w.biome_color(8, 8, 0), Some(0x000000), "inside one biome");
        // (0, 0): 4 loaded neighbours (the rest are in unloaded chunks), one of them biome 2.
        assert_eq!(w.biome_color(0, 0, 0), Some(0x242424));
    }

    #[test]
    fn custom_tints_use_java_colours_and_reset_on_resend() {
        let mut w = world();
        let (mut d, mut r) = (HashSet::new(), Vec::new());
        const ODD: u32 = 9;
        let info = StateInfo {
            flags: flags::OPAQUE | flags::FULL_CUBE | flags::COLLIDES | flags::TINT_CUSTOM,
            map_color: 0x7FB238,
            tint: 0x112233,
            model: String::new(),
        };
        w.apply(Update::StateDef(ODD, info), &mut d, &mut r);
        put(&mut w, IVec3::ZERO, &[(0, 0, 0, ODD)]);
        w.apply(Update::Tints(IVec3::ZERO, vec![(0, 0xFF0000)]), &mut d, &mut r);
        assert_eq!(w.tints[&IVec3::ZERO][&0], 0xFF0000);
        put(&mut w, IVec3::ZERO, &[(0, 0, 0, ODD)]);
        assert!(!w.tints.contains_key(&IVec3::ZERO), "a full resend drops stale tints");
    }

    #[test]
    fn faces_take_the_light_of_the_cell_they_face() {
        let mut w = world();
        put(&mut w, IVec3::ZERO, &[(5, 5, 5, STONE)]);
        let mut light = Box::new([0u8; 4096]);
        // Sky light 15 above the block (5, 6, 5), everything else dark.
        let above = index(5, 6, 5);
        light[2048 + above / 2] = 15 << ((above & 1) * 4);
        w.apply(Update::Light(IVec3::ZERO, light), &mut HashSet::new(), &mut Vec::new());
        let mesh = w.mesh(IVec3::ZERO);
        let top = mesh.vertices.iter().find(|v| v.pos[1] == 6.0).unwrap();
        let side = mesh.vertices.iter().find(|v| v.pos[0] == 6.0).unwrap();
        // Forge blends each corner with its three dark neighbours: a quarter of level 15.
        assert!((55..=65).contains(&top.light[1]), "top corner sees the lit cell: {}", top.light[1]);
        assert_eq!(side.light[1], 0, "side face is dark");
    }

    #[test]
    fn ambient_occlusion_darkens_corners_next_to_blocks() {
        let mut w = world();
        // A block, and another one up and to the east of it: the top face's east corners are in a crease.
        put(&mut w, IVec3::ZERO, &[(5, 5, 5, STONE), (6, 6, 5, STONE)]);
        let mesh = w.mesh(IVec3::ZERO);
        let top: Vec<&Vertex> = mesh
            .vertices
            .as_chunks::<4>()
            .0
            .iter()
            .find(|q| q.iter().all(|v| v.pos[1] == 6.0 && (5.0..=6.0).contains(&v.pos[0])))
            .unwrap()
            .iter()
            .collect();
        let east = top.iter().filter(|v| v.pos[0] == 6.0).map(|v| v.color[0]).max().unwrap();
        let west = top.iter().filter(|v| v.pos[0] == 5.0).map(|v| v.color[0]).min().unwrap();
        assert!(east < west, "crease corners are darker: east {east}, west {west}");
        // Open corners: shade 255 x tint 0x70 / 255 x AO 1.0, truncated like vanilla.
        assert!(west >= 0x6F, "open corners have no occlusion: {west}");
    }

    #[test]
    fn translucent_layer_quads_go_to_their_own_list() {
        let mut w = world();
        let (mut d, mut r) = (HashSet::new(), Vec::new());
        const STAINED: u32 = 10;
        let info = StateInfo { flags: flags::FULL_CUBE | flags::COLLIDES | flags::SELF_CULL | (3 << flags::LAYER_SHIFT), map_color: 0x9933CC, tint: u32::MAX, model: String::new() };
        w.apply(Update::StateDef(STAINED, info), &mut d, &mut r);
        put(&mut w, IVec3::ZERO, &[(1, 1, 1, STAINED), (5, 5, 5, STONE)]);
        let mesh = w.mesh(IVec3::ZERO);
        assert_eq!((mesh.translucent.len(), mesh.vertices.len()), (24, 24), "one cube each");
        assert!(mesh.translucent.iter().all(|v| v.color[3] == TRANSLUCENT_LAYER));
    }

    #[test]
    fn a_still_water_block_draws_one_upward_surface() {
        let mut w = world();
        let (mut d, mut r) = (HashSet::new(), Vec::new());
        const SOURCE: u32 = 11;
        let info = StateInfo {
            flags: flags::LIQUID | flags::LIGHT_PASSES | (3 << flags::LAYER_SHIFT),
            map_color: 0x4040FF,
            tint: u32::MAX,
            model: "fluid:minecraft:blocks/water_still".into(),
        };
        w.apply(Update::StateDef(SOURCE, info), &mut d, &mut r);
        put(&mut w, IVec3::ZERO, &[(5, 5, 5, SOURCE), (5, 4, 5, STONE)]);
        let mesh = w.mesh(IVec3::ZERO);
        let quads: Vec<&[Vertex; 4]> = mesh.translucent.as_chunks::<4>().0.iter().collect();
        let normal = |q: &[Vertex; 4]| {
            let p = |i: usize| Vec3::from(q[i].pos);
            (p(1) - p(0)).cross(p(2) - p(0)).normalize()
        };
        let up = quads.iter().filter(|q| normal(q).y > 0.9).count();
        let down = quads.iter().filter(|q| normal(q).y < -0.9).count();
        // Top + its reversed copy (shouldRenderSides), 4 sides drawn both ways, no underside on stone.
        assert_eq!((up, down, quads.len()), (1, 1, 10));
        // A lone source block: each corner averages its own column (level 0 weighs 10 + 1 at
        // 1/9) with three air columns (1 each): 1 - (11/9 + 3) / 14, minus the 0.001 inset.
        let top_y = quads.iter().find(|q| normal(q).y > 0.9).unwrap()[0].pos[1];
        let expected = 5.0 + 1.0 - (11.0 / 9.0 + 3.0) / 14.0 - 0.001;
        assert!((top_y - expected).abs() < 1e-4, "{top_y}");
    }

    #[test]
    fn overrides_replace_stored_states() {
        let mut w = world();
        put(&mut w, IVec3::ZERO, &[(0, 0, 0, STONE)]);
        let mut dirty = HashSet::new();
        w.apply(Update::Overrides(IVec3::ZERO, vec![(index(0, 0, 0) as u16, GLASS)]), &mut dirty, &mut Vec::new());
        assert!(dirty.contains(&IVec3::ZERO));
        assert_eq!(faces(&w, IVec3::ZERO), 6);
        assert_eq!(w.id_at(IVec3::ZERO, IVec3::ZERO), GLASS);
    }

    #[test]
    fn plants_without_models_and_air_are_not_drawn() {
        let mut w = world();
        put(&mut w, IVec3::ZERO, &[(1, 1, 1, GRASS_PLANT)]);
        assert_eq!(faces(&w, IVec3::ZERO), 0);
    }

    #[test]
    fn fallback_colours_and_tint() {
        let mut w = world();
        put(&mut w, IVec3::ZERO, &[(0, 0, 0, STONE)]);
        let top = w.mesh(IVec3::ZERO).vertices.iter().find(|v| v.pos[1] == 1.0 && v.color[0] == 0x70).copied();
        assert!(top.is_some(), "top face carries the map colour at full shade");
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
        let expected: HashSet<IVec3> = [IVec3::new(-1, 1, 1), IVec3::new(0, 1, 1), IVec3::new(-1, 1, 2)].into();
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
