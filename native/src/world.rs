//! World mirror and mesher.
//!
//! Sections hold **state ids** (Java's per-world numbering, see `protocol.rs`), stored
//! palette-compressed: one id for uniform sections, otherwise a palette plus one- or
//! two-byte indices. The state table maps each id to what Java reported about it once.
//!
//! Each state's definition carries the quads Java baked from `IBakedModel.getQuads`
//! with vanilla atlas UVs; the mesher emits them, culled against neighbours, with
//! section-local positions so the renderer can offset them camera-relative without
//! losing float precision.

use rustc_hash::{FxHashMap, FxHashSet, FxHasher};
use std::hash::{Hash, Hasher};
use std::sync::Arc;

use bytemuck::{Pod, Zeroable};
use glam::{DVec3, IVec3, Vec3};

use crate::Update;
use crate::atlas::{Image, Rect, decode_png};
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
    /// `Block.hasTileEntity(state)`: the block draws through its tile-entity
    /// renderer, so the flat-colour fallback cube is suppressed (it would sit
    /// over the TESR draw and hide it).
    pub const TILE_ENTITY: u32 = 1 << 27;
    /// `IBakedModel.isAmbientOcclusion(state)`: the model opts into smooth lighting.
    pub const AMBIENT_OCCLUSION: u32 = 1 << 28;
    /// The block declares unlisted properties (`IExtendedBlockState`): its baked
    /// model's quads vary per position; the real geometry arrives per cell in
    /// `CellQuads` records, like vanilla's `renderBlock` via `getExtendedState`.
    pub const QUADS_CUSTOM: u32 = 1 << 29;
    /// `getPackedLightmapCoords`/`getLightValue(world,pos)` overridden: the cell's
    /// packed light varies per position; real values arrive as `LightOverrides`.
    pub const LIGHT_CUSTOM: u32 = 1 << 30;
}

/// Which biome colour a state's tinted quads use: index into a biome's `[grass, foliage, water]`.
fn biome_tint(flags: u32) -> Option<usize> {
    [flags::TINT_GRASS, flags::TINT_FOLIAGE, flags::TINT_WATER].iter().position(|&f| flags & f != 0)
}

/// `TintProbe` kinds packed 4 bits per tint index in `StateInfo::tint_kinds`.
pub(crate) mod tint_kind {
    pub const NONE: u32 = 0;
    pub const GRASS: u32 = 1;
    pub const FOLIAGE: u32 = 2;
    pub const WATER: u32 = 3;
    pub const CUSTOM: u32 = 4;
}

/// `EnumFacing` order (`DOWN, UP, NORTH, SOUTH, WEST, EAST`); Java sends `ordinal + 1`
/// in quad headers, 0 for none.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Dir {
    Down,
    Up,
    North,
    South,
    West,
    East,
}

impl Dir {
    pub const ALL: [Dir; 6] = [Dir::Down, Dir::Up, Dir::North, Dir::South, Dir::West, Dir::East];

    pub fn offset(self) -> IVec3 {
        match self {
            Dir::Down => IVec3::NEG_Y,
            Dir::Up => IVec3::Y,
            Dir::North => IVec3::NEG_Z,
            Dir::South => IVec3::Z,
            Dir::West => IVec3::NEG_X,
            Dir::East => IVec3::X,
        }
    }
}

/// One baked quad Java decoded out of `IBakedModel.getQuads`, in block space (0..1),
/// counter-clockwise seen from outside. UVs are vanilla blocks-atlas coordinates —
/// they sample the composed-layout texture, not a Rust-packed atlas.
#[derive(Clone, Debug, PartialEq)]
pub struct StateQuad {
    pub pos: [Vec3; 4],
    /// Atlas coordinates.
    pub uv: [[f32; 2]; 4],
    /// The quad's baked vertex colours (ABGR), multiplied into tint/light.
    pub color: [u32; 4],
    /// Skip this quad when the neighbour on this side hides it.
    pub cull: Option<Dir>,
    /// The quad's declared normal face (Forge shading/light table lookup).
    pub face: Option<Dir>,
    /// `shouldApplyDiffuseLighting`: apply the per-face shade.
    pub diffuse: bool,
    /// Every sprite texel the quad covers has alpha 255 (Java scanned frame data).
    pub opaque: bool,
    /// The quad's `tintIndex` is set: multiply by the biome/default tint.
    pub tinted: bool,
    /// The quad's `tintIndex` clamped to 0..15 (selects the slot in `tint_kinds`).
    pub tint_index: u8,
    /// Vertex-alpha layer override from the bake (blocks whose models emit
    /// under several `BlockRenderLayer`s, e.g. BC pipes' cutout frame +
    /// translucent glass). `None` inherits the state's declared layer.
    pub layer: Option<u8>,
}

/// What Java reports once per state (see `STATE_DEF` in `protocol.rs`).
#[derive(Clone, Debug, PartialEq)]
pub struct StateInfo {
    pub flags: u32,
    /// `MapColor.colorValue`, `0xRRGGBB`; 0 for the "air" map colour.
    pub map_color: u32,
    /// Default tint (`BlockColors` with no world), `0xRRGGBB`, or `u32::MAX` for none.
    pub tint: u32,
    /// `TintProbe` classification per used tint index, 4 bits each (index `k`
    /// at bits `k*4`): which biome colour it follows, a fixed colour (folded
    /// into the quads already), or per-cell Java evaluation (`TINT_CUSTOM`).
    /// Zero = only the index-0 kind from the `TINT_*` flags applies.
    pub tint_kinds: u64,
    /// `fluid:<still texture>` for liquids; empty otherwise.
    pub model: String,
    /// `IBakedModel.getQuads` output for every side plus the unculled set: the
    /// block's static geometry exactly as vanilla's `renderBlock` draws it.
    pub quads: Arc<Vec<StateQuad>>,
    /// Fluid sprite rects `[still, flow, overlay]` (atlas-space u0,v0,u1,v1) for
    /// the dynamic liquid path; empty for solid blocks.
    pub sprites: Arc<[[f32; 4]]>,
}

impl Default for StateInfo {
    fn default() -> Self {
        Self {
            flags: flags::INVISIBLE,
            map_color: 0,
            tint: u32::MAX,
            tint_kinds: 0,
            model: String::new(),
            quads: Arc::new(Vec::new()),
            sprites: Arc::from(Vec::new()),
        }
    }
}

/// The `TAG_STATE_FILE` form of a state definition: the blockstate-resolved
/// model parts Rust bakes into `StateInfo.quads` on arrival (see
/// `model_bake::bake_state`). Java resolved `variants`/`multipart` already;
/// anything it could not resolve to files stays on `TAG_STATE_DEF` quads.
#[derive(Clone, Debug, PartialEq)]
pub struct StateFileInfo {
    pub flags: u32,
    pub map_color: u32,
    pub tint: u32,
    pub tint_kinds: u64,
    pub model: String,
    pub parts: Vec<crate::model_bake::StatePart>,
    pub sprites: Vec<[f32; 4]>,
}

/// Colour for see-through blocks whose map colour is "air" (glass, ice...).
const GLASS_COLOR: u32 = 0xC8DCE6;
const WHITE: u32 = 0xFFFFFF;
/// Model location prefix Java uses for fluids: `fluid:<still texture>`.
pub(crate) const FLUID_PREFIX: &str = "fluid:";

impl StateInfo {
    /// The `TintProbe` kind for one tint index. When `tint_kinds` is empty the
    /// `TINT_*` flags stand in for the index-0 slot (test defs, file bakes).
    fn tint_kind(&self, index: u8) -> u32 {
        let kinds = if self.tint_kinds != 0 {
            self.tint_kinds
        } else {
            (if self.flags & flags::TINT_GRASS != 0 {
                tint_kind::GRASS
            } else if self.flags & flags::TINT_FOLIAGE != 0 {
                tint_kind::FOLIAGE
            } else if self.flags & flags::TINT_WATER != 0 {
                tint_kind::WATER
            } else if self.flags & flags::TINT_CUSTOM != 0 {
                tint_kind::CUSTOM
            } else {
                tint_kind::NONE
            }) as u64
        };
        ((kinds >> (u64::from(index.min(15)) * 4)) & 0xF) as u32
    }

    fn opaque(&self) -> bool {
        self.flags & flags::OPAQUE != 0
    }

    fn liquid(&self) -> bool {
        self.flags & flags::LIQUID != 0
    }

    /// Whether the flat-colour fallback should draw this state: full blocks, colliding blocks
    /// and liquids; non-colliding decorations without a model would otherwise become cubes.
    /// Tile-entity states are excluded — their TESR draw supplies the visuals and an
    /// occluding cube would hide it.
    fn fallback_drawn(&self) -> bool {
        self.flags & (flags::INVISIBLE | flags::TILE_ENTITY) == 0
            && self.flags & (flags::LIQUID | flags::FULL_CUBE | flags::COLLIDES) != 0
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

/// How a state is drawn: Java-baked quads and the colour its tinted quads are
/// multiplied by. The fallback cube covers states whose definition arrived
/// without geometry.
#[derive(Clone, Debug)]
pub(crate) struct Render {
    pub(crate) quads: Arc<Vec<StateQuad>>,
    pub(crate) tint: u32,
}

/// Bakes what a state draws (see `World::render_for`): shared with the
/// renderer's damage-overlay mirror, which needs the same quads in threaded
/// mode where the world itself lives on its own thread.
pub(crate) fn render_for(info: &StateInfo) -> Option<Render> {
    if info.flags & flags::INVISIBLE != 0 {
        return None;
    }
    if !info.quads.is_empty() {
        return Some(Render { quads: info.quads.clone(), tint: info.tint_or_white() });
    }
    info.fallback_drawn().then(|| Render { quads: fallback_cube(), tint: info.fallback_color() })
}

/// Block storage of one section.
#[derive(Clone, Debug)]
pub enum Blocks {
    Uniform(u32),
    Small { palette: Vec<u32>, cells: Box<[u8; SECTION_VOLUME]> },
    Large { palette: Vec<u32>, cells: Box<[u16; SECTION_VOLUME]> },
}

impl Blocks {
    /// Out-of-range palette indices share one pushed id-0 slot.
    fn resolve(palette: &mut Vec<u32>, fallback: &mut Option<usize>, p: usize) -> usize {
        if p < palette.len() {
            p
        } else {
            *fallback.get_or_insert_with(|| {
                palette.push(0);
                palette.len() - 1
            })
        }
    }

    /// Builds storage from a palette and each cell's palette index. Indices past the
    /// palette decode as id 0 (nothing); a short iterator leaves palette[0] cells.
    pub fn from_palette(mut palette: Vec<u32>, mut indices: impl Iterator<Item = usize>) -> Self {
        let mut fallback = None;
        if palette.len() <= 255 {
            // Common case: slots fit u8 — decode straight into Small storage,
            // skipping the u16 intermediate and `compact`'s copy pass.
            let mut cells = Box::new([0u8; SECTION_VOLUME]);
            for cell in cells.iter_mut() {
                *cell = Self::resolve(&mut palette, &mut fallback, indices.next().unwrap_or(0)) as u8;
            }
            let first = cells[0];
            if cells.iter().all(|&c| c == first) {
                return Self::Uniform(palette[first as usize]);
            }
            return Self::Small { palette, cells };
        }
        let mut cells = vec![0u16; SECTION_VOLUME];
        for cell in cells.iter_mut() {
            *cell = Self::resolve(&mut palette, &mut fallback, indices.next().unwrap_or(0)) as u16;
        }
        Self::compact(palette, &cells)
    }

    /// Builds storage from one id per cell.
    pub fn from_ids(ids: &[u32]) -> Self {
        let mut palette = Vec::new();
        let mut slot: FxHashMap<u32, u16> = FxHashMap::default();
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

    /// The palette slot at `i` — the mesher resolves slot → (id, state, render)
    /// once per palette entry and then indexes a hot array instead of probing
    /// `states`/`renders` per cell.
    fn slot(&self, i: usize) -> usize {
        match self {
            Self::Uniform(_) => 0,
            Self::Small { cells, .. } => cells[i] as usize,
            Self::Large { cells, .. } => cells[i] as usize,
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

/// The 16-byte GPU form of a terrain [`Vertex`] (28 bytes CPU-side), packed at upload.
/// `pos` xyz: section-local position as `(p + 8) * 2048` — exact for model coordinates
/// in 1/2048 steps, range -8..24 blocks (clamped beyond); w: `block << 8 | sky` light.
/// `uv`: atlas coordinates * 32768, exact for power-of-two atlases up to 32768.
#[repr(C)]
#[derive(Clone, Copy, Debug, PartialEq, Pod, Zeroable)]
pub struct GpuVertex {
    pub pos: [u16; 4],
    pub uv: [u16; 2],
    pub color: [u8; 4],
}

/// Vertex buffer layout of [`GpuVertex`] (shader decodes it in `terrain_vertex`).
pub const GPU_VERTEX_ATTRIBUTES: [wgpu::VertexAttribute; 3] =
    wgpu::vertex_attr_array![0 => Uint16x4, 1 => Uint16x2, 2 => Unorm8x4];

impl Vertex {
    pub fn packed(&self) -> GpuVertex {
        let fixed = |v: f32, scale: f32, bias: f32| ((v + bias) * scale).round().clamp(0.0, 65535.0) as u16;
        GpuVertex {
            pos: [
                fixed(self.pos[0], 2048.0, 8.0), fixed(self.pos[1], 2048.0, 8.0), fixed(self.pos[2], 2048.0, 8.0),
                u16::from(self.light[0]) << 8 | u16::from(self.light[1]),
            ],
            uv: [fixed(self.uv[0], 32768.0, 0.0), fixed(self.uv[1], 32768.0, 0.0)],
            color: self.color,
        }
    }
}

#[cfg(test)]
#[test]
fn packed_vertices_round_trip_model_coordinates_and_light() {
    let v = Vertex { pos: [0.0625, 15.9375, -0.5], uv: [0.1875, 0.75], color: [1, 2, 3, 255], light: [240, 112, 0, 0] };
    let p = v.packed();
    // The shader's decode: pos / 2048 - 8, uv / 32768, light = w >> 8, w & 255.
    let pos = p.pos.map(f32::from);
    assert_eq!([pos[0] / 2048.0 - 8.0, pos[1] / 2048.0 - 8.0, pos[2] / 2048.0 - 8.0], v.pos);
    assert_eq!([f32::from(p.uv[0]) / 32768.0, f32::from(p.uv[1]) / 32768.0], v.uv);
    assert_eq!((p.pos[3] >> 8, p.pos[3] & 255), (240, 112));
    assert_eq!(p.color, v.color);
    assert_eq!(size_of::<GpuVertex>(), 16);
    // Out of range clamps instead of wrapping.
    assert_eq!(Vertex { pos: [-9.0, 30.0, 0.0], ..v }.packed().pos[..2], [0, 65535]);
}

/// Packs mesh quads for upload.
pub fn pack_quads(quads: &[[Vertex; 4]]) -> Vec<[GpuVertex; 4]> {
    quads.iter().map(|quad| quad.map(|v| v.packed())).collect()
}

#[derive(Default)]
pub struct Mesh {
    /// Section occlusion record: stays meaningful even when all geometry was culled.
    pub occlusion: crate::occlusion::Metadata,
    pub opaque: Vec<[Vertex; 4]>,
    /// Translucent-layer quads, four vertices each, in mesh order; the renderer sorts them
    /// back to front for the camera (`BufferBuilder.sortVertexData`).
    pub translucent: Vec<Vertex>,
}

impl Mesh {
    pub fn vertices(&self) -> &[Vertex] {
        self.opaque.as_flattened()
    }

    /// Opaque and translucent vertices together (diagnostics).
    pub fn all_vertices(&self) -> Vec<Vertex> {
        self.vertices().iter().chain(&self.translucent).copied().collect()
    }

    pub fn is_empty(&self) -> bool {
        self.opaque.is_empty() && self.translucent.is_empty()
    }
}

pub fn index(x: i32, y: i32, z: i32) -> usize {
    ((y * 16 + z) * 16 + x) as usize
}

pub struct World {
    sections: FxHashMap<IVec3, Blocks>,
    /// Biome id per column of each chunk, `z * 16 + x`.
    columns: FxHashMap<(i32, i32), Box<[u32; 256]>>,
    /// `[grass, foliage, water]` per biome id, `0xRRGGBB`.
    biomes: FxHashMap<u32, ([u32; 3], u32)>,
    /// Real per-block colours of `TINT_CUSTOM` states, per section and
    /// `cell | tintIndex << 12` key.
    tints: FxHashMap<IVec3, FxHashMap<u16, u32>>,
    /// Real `getPackedLightmapCoords` of `LIGHT_CUSTOM` states, per section and
    /// cell: `[0]` the cell's own position, `[1+s]` the side `FORGE_SIDES[s]`
    /// position (the seven calls Forge's flat lighting makes on the rendered state).
    cell_lights: FxHashMap<IVec3, FxHashMap<u16, [u32; 7]>>,
    /// Real per-block quads of `QUADS_CUSTOM` states, per section and cell.
    cell_quads: FxHashMap<IVec3, FxHashMap<u16, Vec<StateQuad>>>,
    /// Per section: block light nibbles then sky light nibbles, `NibbleArray` layout.
    light: FxHashMap<IVec3, Box<[u8; 4096]>>,
    /// Real `[grass, foliage]` per column for position-dependent biomes.
    column_colors: FxHashMap<(i32, i32), FxHashMap<u8, [u32; 2]>>,
    states: Vec<StateInfo>,
    /// Parallel to `states`: what each state draws, `None` for nothing.
    renders: Vec<Option<Render>>,
    /// Parallel to `states`: certified as a full six-face opaque cube occluder.
    occluders: Vec<bool>,
    /// Section y-values per loaded column — column-scoped dirty queries (biome
    /// updates, chunk unload) index straight to their sections instead of
    /// scanning every key in `sections`.
    column_sections: FxHashMap<(i32, i32), Vec<i32>>,
    /// Asset files Java shipped (`TAG_ASSET_FILE` + data chunks) — resource
    /// manager bytes, assembled here; `asset_bytes` reads this store.
    asset_files: FxHashMap<String, Arc<Vec<u8>>>,
    /// Declared-but-incomplete files: `(buffer, bytes received)`.
    pending_asset_files: FxHashMap<String, (Vec<u8>, u32)>,
    /// `textures/environment/{sun, moon_phases, clouds}.png`, decoded as files land.
    env: [Option<Arc<Image>>; 3],
    /// Bumped whenever the environment textures reload, so the renderer re-uploads them.
    env_version: u64,
    /// Vanilla smooth-lighting setting; preserved across world resets.
    ambient_occlusion: bool,
    /// Whether the dimension has sky light (`TAG_WORLD_FLAGS` bit 0): the
    /// missing-light default is open sky when set, dark when not (nether).
    has_sky: bool,
    /// Actual captured GL sampler state per terrain layer (0..3), cleared on reset.
    terrain_samplers: [Option<crate::terrain_sampling::SamplerState>; 4],
    /// Per-section mesh fingerprints: one hash piece per overlay map `mesh`
    /// reads, refreshed by `apply` wherever section data changes. `mesh_key`
    /// folds them over the 27-section halo a mesh depends on.
    fps: FxHashMap<IVec3, SectionFp>,
    /// Order-independent fold of every other `mesh` input — state defs, biome
    /// defs and the AO/has-sky flags — so an identical resend replays to the
    /// same key. `def_hashes` tracks which def hash was folded in, letting a
    /// changed def XOR its old contribution back out.
    mesh_globals: u64,
    def_hashes: Vec<u64>,
}

impl Default for World {
    fn default() -> Self {
        Self {
            sections: FxHashMap::default(),
            columns: FxHashMap::default(),
            biomes: FxHashMap::default(),
            tints: FxHashMap::default(),
            cell_lights: FxHashMap::default(),
            cell_quads: FxHashMap::default(),
            light: FxHashMap::default(),
            column_colors: FxHashMap::default(),
            states: Vec::new(),
            renders: Vec::new(),
            occluders: Vec::new(),
            column_sections: FxHashMap::default(),
            asset_files: FxHashMap::default(),
            pending_asset_files: FxHashMap::default(),
            env: [None, None, None],
            env_version: 0,
            ambient_occlusion: true,
            has_sky: true,
            terrain_samplers: [None; 4],
            fps: FxHashMap::default(),
            mesh_globals: GLOBALS_BASE | AO_SEED | SKY_SEED,
            def_hashes: Vec::new(),
        }
    }
}

/// Everything `mesh` may read from one section, as five independently refreshed
/// hash pieces. A stored `Uniform(0)` ghost and a missing section fold to the
/// same fingerprint — the mesher treats both as air.
#[derive(Clone, Copy, Default)]
struct SectionFp {
    blocks: u64,
    light: u64,
    tints: u64,
    cell_lights: u64,
    cell_quads: u64,
}

impl SectionFp {
    fn fold(self) -> u64 {
        self.blocks
            ^ self.light.rotate_left(13)
            ^ self.tints.rotate_left(26)
            ^ self.cell_lights.rotate_left(39)
            ^ self.cell_quads.rotate_left(51)
    }
}

/// `mesh_globals` seed plus the bit slots the two bool flags toggle.
const GLOBALS_BASE: u64 = 0x9E37_79B9_7F4A_7C15;
const AO_SEED: u64 = 1 << 60;
const SKY_SEED: u64 = 1 << 61;

fn hash_of<T: Hash + ?Sized>(value: &T) -> u64 {
    let mut h = FxHasher::default();
    value.hash(&mut h);
    h.finish()
}

/// Order-independent fold for hash maps: FxHashMap iteration order isn't
/// stable, so entries XOR together instead of streaming in order.
fn fold_entries<K: Hash, V: Hash>(map: &FxHashMap<K, V>) -> u64 {
    map.iter().fold(0u64, |acc, entry| acc ^ hash_of(&entry))
}

fn hash_quad(h: &mut impl Hasher, q: &StateQuad) {
    for v in &q.pos {
        [v.x.to_bits(), v.y.to_bits(), v.z.to_bits()].hash(h);
    }
    for uv in &q.uv {
        [uv[0].to_bits(), uv[1].to_bits()].hash(h);
    }
    q.color.hash(h);
    q.cull.as_ref().map(std::mem::discriminant).hash(h);
    q.face.as_ref().map(std::mem::discriminant).hash(h);
    q.diffuse.hash(h);
    q.opaque.hash(h);
    q.tinted.hash(h);
    q.tint_index.hash(h);
    q.layer.hash(h);
}

fn hash_quads(quads: &[StateQuad]) -> u64 {
    let mut h = FxHasher::default();
    quads.len().hash(&mut h);
    for q in quads {
        hash_quad(&mut h, q);
    }
    h.finish()
}

fn hash_blocks(blocks: &Blocks) -> u64 {
    let mut h = FxHasher::default();
    match blocks {
        Blocks::Uniform(id) => {
            0u8.hash(&mut h);
            id.hash(&mut h);
        }
        Blocks::Small { palette, cells } => {
            1u8.hash(&mut h);
            palette.hash(&mut h);
            cells.hash(&mut h);
        }
        Blocks::Large { palette, cells } => {
            2u8.hash(&mut h);
            palette.hash(&mut h);
            cells.hash(&mut h);
        }
    }
    h.finish()
}

fn hash_state(id: u32, info: &StateInfo) -> u64 {
    let mut h = FxHasher::default();
    id.hash(&mut h);
    info.flags.hash(&mut h);
    info.map_color.hash(&mut h);
    info.tint.hash(&mut h);
    info.tint_kinds.hash(&mut h);
    info.model.hash(&mut h);
    for q in info.quads.iter() {
        hash_quad(&mut h, q);
    }
    for s in info.sprites.iter() {
        s.map(f32::to_bits).hash(&mut h);
    }
    h.finish()
}

fn hash_biome(id: u32, (colors, flags): ([u32; 3], u32)) -> u64 {
    hash_of(&(id, colors, flags))
}

impl World {
    /// Recomputes one section's mesh fingerprint from the overlay maps `mesh`
    /// reads. Called wherever `apply` mutates section data; fingerprints track
    /// `sections` exactly (a removed section drops its entry).
    fn refresh_fp(&mut self, pos: IVec3) {
        if self.sections.contains_key(&pos) {
            // A Uniform(0) ghost leaves a zero fingerprint so it keys the same
            // as an absent section — both mesh as air.
            let fp = SectionFp {
                blocks: self.sections.get(&pos)
                    .filter(|b| !matches!(b, Blocks::Uniform(0)))
                    .map(hash_blocks).unwrap_or_default(),
                light: self.light.get(&pos).map(|l| hash_of(&l[..])).unwrap_or_default(),
                tints: self.tints.get(&pos).map(fold_entries).unwrap_or_default(),
                cell_lights: self.cell_lights.get(&pos).map(fold_entries).unwrap_or_default(),
                cell_quads: self.cell_quads.get(&pos).map(|m| {
                    m.iter().fold(0u64, |acc, (k, v)| acc ^ hash_of(&(k, hash_quads(v))))
                }).unwrap_or_default(),
            };
            self.fps.insert(pos, fp);
        } else {
            self.fps.remove(&pos);
        }
    }

    /// Content fingerprint of everything `mesh(pos)` reads: this section and its
    /// 26 neighbours (face culling, AO and light all live within ±1), the 3x3
    /// chunk grid biome blending reaches, and the folded state-table/biome/flags
    /// globals. Identical content always produces the same key — the world
    /// thread caches finished meshes against it, so rejoins, reloads and
    /// identical resends replay without re-meshing.
    pub fn mesh_key(&self, pos: IVec3) -> u64 {
        let mut h = FxHasher::default();
        self.mesh_globals.hash(&mut h);
        for dz in -1..=1 {
            for dy in -1..=1 {
                for dx in -1..=1 {
                    self.fps.get(&(pos + IVec3::new(dx, dy, dz)))
                        .copied().unwrap_or_default().fold().hash(&mut h);
                }
            }
        }
        // The biome tint grid blends a 3x3 chunk neighbourhood — its columns
        // and real column colours are positional data, hashed here per key.
        for dz in -1..=1 {
            for dx in -1..=1 {
                let column = (pos.x + dx, pos.z + dz);
                self.columns.get(&column).hash(&mut h);
                match self.column_colors.get(&column) {
                    Some(colors) => fold_entries(colors).hash(&mut h),
                    None => 0u8.hash(&mut h),
                }
            }
        }
        h.finish()
    }

    /// Applies one update and records which sections need a new mesh: the section itself,
    /// and the neighbours whose border faces may have changed.
    pub fn apply(&mut self, update: Update, dirty: &mut FxHashSet<IVec3>, removed: &mut Vec<IVec3>) {
        match update {
            Update::Section(pos, blocks) => {
                // A full resend carries its own tint/light/cell-quad records.
                self.tints.remove(&pos);
                let had_light_overrides = self.cell_lights.remove(&pos).is_some();
                self.cell_quads.remove(&pos);
                if matches!(blocks, Blocks::Uniform(0)) {
                    if self.sections.remove(&pos).is_some() {
                        self.column_remove(pos);
                        mark_with_neighbours(pos, dirty);
                    }
                } else {
                    // Neighbour meshes read only this section's border layer:
                    // changed cells mark just the faces they touch (interior
                    // diffs remesh this section alone). Dropped light overrides
                    // reach every neighbour's light matrix, and a fresh section
                    // exposes all its neighbours' border faces — both keep the
                    // conservative all-faces mark.
                    let mut faces = 0u8;
                    let same = self.sections.get(&pos).is_some_and(|old| {
                        let mut all = true;
                        for i in 0..SECTION_VOLUME {
                            if old.get(i) != blocks.get(i) {
                                all = false;
                                let i = i as i32;
                                faces |= boundary_faces(i % 16, i / 256, (i % 256) / 16);
                            }
                        }
                        all
                    });
                    let fresh = self.sections.insert(pos, blocks).is_none();
                    if fresh {
                        self.column_insert(pos);
                    }
                    if fresh || had_light_overrides {
                        mark_with_neighbours(pos, dirty);
                    } else if same {
                        dirty.insert(pos);
                    } else {
                        mark_neighbour_faces(pos, faces, dirty);
                    }
                }
                self.refresh_fp(pos);
            }
            Update::SetBlock(block, id) => {
                let (pos, local) = (block.div_euclid(IVec3::splat(16)), block.rem_euclid(IVec3::splat(16)));
                let cell = index(local.x, local.y, local.z);
                let mut fresh = false;
                let same;
                {
                    let blocks = self.sections.entry(pos)
                        .or_insert_with(|| { fresh = true; Blocks::Uniform(0) });
                    same = blocks.get(cell) == id;
                    if !same {
                        blocks.set(cell, id);
                    }
                }
                // A vacant entry becomes a Uniform(0) ghost even on the early
                // return — index it either way or UnloadChunk's column sweep
                // would leak it.
                if fresh {
                    self.column_insert(pos);
                }
                if same {
                    // Deferred re-bakes resend settled blocks; an unchanged cell
                    // keeps its mesh, its cell quads and its tint.
                    return;
                }
                mark_neighbour_faces(pos, boundary_faces(local.x, local.y, local.z), dirty);
                self.refresh_fp(pos);
            }
            Update::Overrides(pos, cells) => {
                if let Some(blocks) = self.sections.get_mut(&pos) {
                    // Cells on a section boundary change face culling next door too.
                    let mut faces = 0;
                    for (cell, id) in cells {
                        blocks.set(usize::from(cell), id);
                        let cell = i32::from(cell);
                        faces |= boundary_faces(cell % 16, cell / 256, (cell % 256) / 16);
                    }
                    mark_neighbour_faces(pos, faces, dirty);
                    self.refresh_fp(pos);
                }
            }
            Update::Light(pos, light) => {
                // Vanilla's relight checks notify every write, so the client
                // resends sections whose light ends where it started; seven
                // remeshes each kept a settled Nether re-meshing for seconds.
                // A changed cell reaches a neighbour's mesh only through the
                // boundary layer it borders (light matrices look one cell
                // across): interior relighting remeshes just this section.
                let faces = match self.light.get(&pos) {
                    Some(old) if **old == *light => return,
                    Some(old) => changed_light_faces(old, &light),
                    None => 0b11_1111,
                };
                self.light.insert(pos, light);
                mark_neighbour_faces(pos, faces, dirty);
                self.refresh_fp(pos);
            }
            // Entity capture records are consumed by the renderer, never by the world mirror.
            Update::GlList(..) | Update::GlListReset(..) | Update::FrameBegin(..) | Update::FrameEnd | Update::ListCall(..)
            | Update::EntityTexture(..) | Update::EntityTextureData(..) | Update::EntityTextureDelete(..) | Update::EntityTextureRegion(..)
            | Update::EntityModel(..) | Update::MatrixModelPose(..) | Update::ResourceTexture(..) | Update::AtlasLayout(..) | Update::AtlasSprite(..) | Update::EntityFire(..)
            | Update::GuiDraw(..) | Update::GuiDrawSame(..) | Update::GuiClear(..) | Update::ListCallSame(..) | Update::ListCallModelview(..) | Update::CallOwner(..) | Update::EntityShadow(..) | Update::EntityShadowRepeat(..) | Update::EntityLeash(..) | Update::FirstPerson(..) | Update::MatrixModelPoseSame { .. } | Update::MatrixModelPoseRepeat { .. } | Update::MatrixModelPoseRepeatBatch(..) | Update::MatrixModelPoseSharedMaterial { .. } | Update::MatrixModelPoseSharedParts { .. } | Update::MatrixModelPoseNodeDelta { .. } | Update::MatrixModelPosePlace { .. } | Update::MatrixModelPoseMovedNodeDelta { .. } | Update::GuiSegment { .. } | Update::Nameplate(..)
            | Update::PostEffect(..) | Update::SelectionBox(..) | Update::Weather(..)
            | Update::GuiText(..) | Update::FontMetrics(..) | Update::Particles(..) | Update::GuiPanorama(..) | Update::GuiRects(..)
            | Update::FboTexture { .. } | Update::FboBegin(..) | Update::FboEnd | Update::ModelFile(..) | Update::StateFile(..)
            | Update::BlockDamage(..) => {}
            Update::Probe(block) => {
                let (section, local) = (block.div_euclid(IVec3::splat(16)), block.rem_euclid(IVec3::splat(16)));
                let id = self.id_at(section, local);
                let state = self.state(id).clone();
                let m = self.light_matrix(&mut Neighbourhood::new(self), section, local, &state);
                let fmt = |g: &[[[[f32; 2]; 2]; 2]; 3]| {
                    g.iter().flatten().flatten().flatten().map(|v| format!("{:.2}", v * 65535.0 / 32.0)).collect::<Vec<_>>().join(" ")
                };
                let ao: String = m.ao.iter().flatten().flatten().map(|&a| if a < 0.5 { '#' } else { '.' }).collect();
                log::info!(target: "rustvulkan", "rust probe {block} state {id} '{}' quads {} sky [{}] block [{}] ao {ao}",
                    state.model, state.quads.len(), fmt(&m.sky), fmt(&m.block));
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
                            area.push_str(&if id == 0 { "air".into() } else { format!("s{id}") });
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
                let map = self.tints.entry(pos).or_default();
                let mut changed = false;
                for (cell, rgb) in cells {
                    changed |= map.insert(cell, rgb) != Some(rgb);
                }
                if changed {
                    dirty.insert(pos);
                    self.refresh_fp(pos);
                }
            }
            Update::LightOverrides(pos, cells) => {
                // Overrides fold into the 27-cell AO neighbourhood: border cells
                // change the next section's light matrix too. Identical resends
                // mark nothing.
                let map = self.cell_lights.entry(pos).or_default();
                let mut faces = 0;
                let mut changed = false;
                for (cell, rec) in cells {
                    if map.insert(cell, rec) != Some(rec) {
                        changed = true;
                        let cell = i32::from(cell);
                        faces |= boundary_faces(cell % 16, cell / 256, (cell % 256) / 16);
                    }
                }
                if changed {
                    mark_neighbour_faces(pos, faces, dirty);
                    self.refresh_fp(pos);
                }
            }
            Update::CellQuads(pos, cells) => {
                let map = self.cell_quads.entry(pos).or_default();
                let mut changed = false;
                for (cell, quads) in cells {
                    if map.get(&cell) != Some(&quads) {
                        map.insert(cell, quads);
                        changed = true;
                    }
                }
                if changed {
                    dirty.insert(pos);
                    self.refresh_fp(pos);
                }
            }
            Update::Biome(id, colors, biome_flags) => {
                log::debug!(target: "rustvulkan", "biome {id}: grass {:06X} foliage {:06X} water {:06X} flags {biome_flags}", colors[0], colors[1], colors[2]);
                // XOR-fold: an identical resend removes and restores the same
                // hash, leaving `mesh_globals` unchanged.
                if let Some(&old) = self.biomes.get(&id) {
                    self.mesh_globals ^= hash_biome(id, old);
                }
                self.biomes.insert(id, (colors, biome_flags));
                self.mesh_globals ^= hash_biome(id, (colors, biome_flags));
            }
            Update::ColumnColors(cx, cz, cols) => {
                let cols: FxHashMap<u8, [u32; 2]> = cols.into_iter().collect();
                if self.column_colors.get(&(cx, cz)) != Some(&cols) {
                    self.column_colors.insert((cx, cz), cols);
                    self.dirty_column_neighborhood(cx, cz, dirty);
                }
            }
            Update::ChunkBiomes(cx, cz, ids) => {
                // Blending reaches one block into neighbouring chunks.
                if self.columns.get(&(cx, cz)) != Some(&ids) {
                    self.columns.insert((cx, cz), ids);
                    self.dirty_column_neighborhood(cx, cz, dirty);
                }
            }
            Update::UnloadChunk(cx, cz) => {
                self.columns.remove(&(cx, cz));
                self.tints.retain(|p, _| p.x != cx || p.z != cz);
                self.cell_lights.retain(|p, _| p.x != cx || p.z != cz);
                self.cell_quads.retain(|p, _| p.x != cx || p.z != cz);
                self.light.retain(|p, _| p.x != cx || p.z != cz);
                self.column_colors.remove(&(cx, cz));
                let gone: Vec<IVec3> = self.column_sections.remove(&(cx, cz))
                    .map(|ys| ys.into_iter().map(|y| IVec3::new(cx, y, cz)).collect())
                    .unwrap_or_default();
                for pos in gone {
                    self.sections.remove(&pos);
                    self.fps.remove(&pos);
                    dirty.remove(&pos);
                    removed.push(pos);
                    // Surviving neighbours lost their hidden faces; rebuild
                    // them — edge and corner diagonals included (their vertex
                    // AO/light read one cell into the removed section).
                    for dz in -1..=1 {
                        for dy in -1..=1 {
                            for dx in -1..=1 {
                                let n = pos + IVec3::new(dx, dy, dz);
                                if n != pos && self.sections.contains_key(&n) {
                                    dirty.insert(n);
                                }
                            }
                        }
                    }
                }
            }
            Update::StateDef(id, info) => {
                let tint_bits = info.flags & (flags::TINT_GRASS | flags::TINT_FOLIAGE | flags::TINT_WATER | flags::TINT_CUSTOM);
                if tint_bits != 0 || info.tint != u32::MAX {
                    log::debug!(target: "rustvulkan", "state {id} {}: tint kind {:#x}, default tint {:06X}", info.model, tint_bits >> 10, info.tint);
                }
                let changed = self.states.get(id as usize) != Some(&info);
                let id = id as usize;
                if id >= self.states.len() {
                    self.states.resize(id + 1, StateInfo::default());
                    self.renders.resize(id + 1, None);
                    self.occluders.resize(id + 1, false);
                }
                self.renders[id] = self.render_for(&info);
                self.occluders[id] = occluder(&info, self.renders[id].as_ref());
                // OPAQUE but uncertified switches occlusion off for the whole world.
                static LOGGED: std::sync::atomic::AtomicUsize = std::sync::atomic::AtomicUsize::new(0);
                if info.opaque() && !self.occluders[id]
                    && LOGGED.fetch_add(1, std::sync::atomic::Ordering::Relaxed) < 40
                {
                    log::info!(target: "rustvulkan", "occlusion: uncertified opaque state {id} '{}' (flags {:#x}, quads {:?})",
                        info.model, info.flags, self.renders[id].as_ref().map(|r| r.quads.len()));
                }
                self.states[id] = info;
                if changed {
                    // Fold the def's content into `mesh_globals`: identical
                    // resends leave it unchanged, a changed def swaps its hash.
                    let h = hash_state(id as u32, &self.states[id]);
                    if self.def_hashes.len() <= id {
                        self.def_hashes.resize(id + 1, 0);
                    }
                    self.mesh_globals ^= self.def_hashes[id] ^ h;
                    self.def_hashes[id] = h;
                    // Used states' appearance/certificate changed: remesh sections whose
                    // palette references this id, plus neighbours whose faces may show.
                    let hits: Vec<IVec3> = self.sections.iter().filter(|(_, b)| palette_contains(b, id as u32)).map(|(p, _)| *p).collect();
                    for pos in hits {
                        mark_with_neighbours(pos, dirty);
                    }
                }
            }
            Update::AssetRoots(_) => {
                // A new resource set — Java resends every file right after
                // this record; anything staged before it is stale.
                self.asset_files.clear();
                self.pending_asset_files.clear();
                self.env = [None, None, None];
                self.env_version += 1;
            }
            Update::AssetFile(path, total) => {
                self.asset_files.remove(&path);
                self.pending_asset_files.insert(path, (vec![0; total as usize], 0));
            }
            Update::AssetFileData(path, offset, data) => {
                if let Some((buffer, received)) = self.pending_asset_files.get_mut(&path) {
                    let end = offset as usize + data.len();
                    if end <= buffer.len() {
                        buffer[offset as usize..end].copy_from_slice(&data);
                        *received += data.len() as u32;
                        if *received as usize == buffer.len() {
                            let (buffer, _) = self.pending_asset_files.remove(&path).unwrap();
                            // Environment textures decode on arrival.
                            for (i, name) in ["sun", "moon_phases", "clouds"].iter().enumerate() {
                                if path == format!("assets/minecraft/textures/environment/{name}.png") {
                                    self.env[i] = decode_png(&buffer).ok().map(Arc::new);
                                    self.env_version += 1;
                                }
                            }
                            self.asset_files.insert(path, Arc::new(buffer));
                        }
                    } else {
                        self.pending_asset_files.remove(&path);
                    }
                }
            }
            Update::AmbientOcclusion(on) => {
                if self.ambient_occlusion != on {
                    self.ambient_occlusion = on;
                    self.mesh_globals ^= AO_SEED;
                    dirty.extend(self.sections.keys().copied());
                }
            }
            Update::WorldFlags(f) => {
                let has_sky = f & 1 != 0;
                if self.has_sky != has_sky {
                    self.has_sky = has_sky;
                    self.mesh_globals ^= SKY_SEED;
                    // Sky-light default changed: border faces may relight.
                    dirty.extend(self.sections.keys().copied());
                }
            }
            Update::TerrainSampler(layer, state) => {
                self.terrain_samplers[layer as usize] = Some(state);
            }
            Update::Reset | Update::UnloadWorld => {
                removed.extend(self.sections.keys().copied());
                self.sections.clear();
                self.column_sections.clear();
                self.columns.clear();
                self.biomes.clear();
                self.tints.clear();
                self.cell_lights.clear();
                self.cell_quads.clear();
                self.light.clear();
                self.column_colors.clear();
                self.states.clear();
                self.renders.clear();
                self.occluders.clear();
                self.terrain_samplers = [None; 4];
                self.fps.clear();
                self.def_hashes.clear();
                // AO and has-sky survive resets — reseed from the live flags.
                self.mesh_globals = GLOBALS_BASE
                    | if self.ambient_occlusion { AO_SEED } else { 0 }
                    | if self.has_sky { SKY_SEED } else { 0 };
                dirty.clear();
            }
        }
    }

    /// Captured GL sampler state per terrain layer, `None` until published.
    pub fn terrain_samplers(&self) -> [Option<crate::terrain_sampling::SamplerState>; 4] {
        self.terrain_samplers
    }

    /// Bakes what a state draws: Java's `getQuads` list directly; fluids take the
    /// dynamic liquid path (their quad list is empty, the sprite rects are not).
    /// A state whose record arrived without geometry still gets the flat-colour
    /// fallback cube — broken data draws something rather than holes in the world.
    fn render_for(&self, info: &StateInfo) -> Option<Render> {
        render_for(info)
    }

    pub fn contains(&self, pos: IVec3) -> bool {
        self.sections.contains_key(&pos)
    }

    pub fn state(&self, id: u32) -> &StateInfo {
        static UNKNOWN: std::sync::LazyLock<StateInfo> = std::sync::LazyLock::new(StateInfo::default);
        self.states.get(id as usize).unwrap_or(&UNKNOWN)
    }

    pub(crate) fn render(&self, id: u32) -> Option<&Render> {
        self.renders.get(id as usize).and_then(Option::as_ref)
    }

    pub fn state_count(&self) -> usize {
        self.states.len()
    }

    /// Eligibility for the compute mesher: every resident halo section's
    /// palette fits a slot. Per-cell quad/light/tint overrides ship with the
    /// section extras (`QUADS_CUSTOM`, `LIGHT_CUSTOM`, `TINT_CUSTOM` are all
    /// GPU-path now). Evaluated per mesh attempt — later arrivals re-dirty
    /// and re-classify.
    pub(crate) fn gpu_eligible(&self, pos: IVec3) -> bool {
        for dz in -1..=1i32 {
            for dy in -1..=1i32 {
                for dx in -1..=1i32 {
                    let Some(blocks) = self.sections.get(&(pos + IVec3::new(dx, dy, dz))) else {
                        continue;
                    };
                    let palette: &[u32] = match blocks {
                        Blocks::Uniform(id) => std::slice::from_ref(id),
                        Blocks::Small { palette, .. } | Blocks::Large { palette, .. } => palette,
                    };
                    if palette.len() > crate::gpu_mesh::PALETTE_CAP {
                        return false;
                    }
                }
            }
        }
        true
    }

    /// The section's per-cell overrides for `GpuSection` — `None` when all
    /// three maps are empty (the common case: vanilla terrain never sends one).
    /// Records are sorted for the shader's binary searches.
    pub(crate) fn gpu_extras(&self, pos: IVec3) -> Option<crate::gpu_mesh::GpuSectionExtras> {
        let lights = self.cell_lights.get(&pos);
        let tints = self.tints.get(&pos);
        let quads = self.cell_quads.get(&pos);
        if lights.is_none() && tints.is_none() && quads.is_none() {
            return None;
        }
        let mut ex = crate::gpu_mesh::GpuSectionExtras::default();
        if let Some(m) = lights.filter(|m| !m.is_empty()) {
            // The halo light-matrix lookup needs element [0] packed per cell;
            // flat lighting needs the whole 7-record — both ship.
            ex.light_page = vec![0u16; 4096];
            let mut flat: Vec<(u16, [u8; 7])> = Vec::with_capacity(m.len());
            for (&cell, rec) in m {
                let mut packed = [0u8; 7];
                for (i, &p) in rec.iter().enumerate() {
                    packed[i] = (((p >> 4) & 15) | (((p >> 20) & 15) << 4)) as u8;
                }
                ex.light_page[cell as usize] = u16::from(packed[0]) + 1;
                flat.push((cell, packed));
            }
            flat.sort_unstable_by_key(|e| e.0);
            ex.flat = flat;
        }
        if let Some(m) = tints.filter(|m| !m.is_empty()) {
            let mut v: Vec<(u16, u32)> = m.iter().map(|(&k, &v)| (k, v)).collect();
            v.sort_unstable_by_key(|e| e.0);
            ex.tints = v;
        }
        if let Some(m) = quads.filter(|m| !m.is_empty()) {
            let mut v: Vec<(u16, Vec<crate::gpu_mesh::GpuQuadDef>)> = m
                .iter()
                .map(|(&cell, qs)| (cell, qs.iter().map(crate::gpu_mesh::pack_quad).collect()))
                .collect();
            v.sort_unstable_by_key(|e| e.0);
            ex.cell_quads = v;
        }
        Some(ex)
    }

    /// All resident section positions (test fixture uploads).
    #[cfg(test)]
    pub(crate) fn gpu_sections(&self) -> impl Iterator<Item = IVec3> + '_ {
        self.sections.keys().copied()
    }

    /// The section's slot payload, or `None` when the palette won't fit.
    pub(crate) fn gpu_slot(&self, pos: IVec3) -> Option<Box<crate::gpu_mesh::GpuSlot>> {
        let blocks = self.sections.get(&pos)?;
        crate::gpu_mesh::pack_slot(blocks, self.light.get(&pos).map(|l| &**l))
    }

    /// `mesh()`'s occlusion metadata for a GPU-dispatched section; the shader's
    /// bounded flag is filled in when the result lands.
    pub(crate) fn gpu_occlusion(&self, pos: IVec3) -> crate::occlusion::Metadata {
        let Some(blocks) = self.sections.get(&pos) else {
            return crate::occlusion::Metadata::default();
        };
        let entries = self.mesh_entries(blocks);
        self.occlusion_of(blocks, &entries)
    }

    pub(crate) fn gpu_has_sky(&self) -> bool {
        self.has_sky
    }

    pub(crate) fn gpu_ao(&self) -> bool {
        self.ambient_occlusion
    }

    /// The three biome-tint grids `mesh` resolves against, flattened 3*256 with
    /// `u32::MAX` marking absent cells and grids; `None` when nothing is tinted.
    pub(crate) fn gpu_tints(&self, pos: IVec3) -> Option<Box<[u32; 768]>> {
        let blocks = self.sections.get(&pos)?;
        let palette: &[u32] = match blocks {
            Blocks::Uniform(id) => std::slice::from_ref(id),
            Blocks::Small { palette, .. } | Blocks::Large { palette, .. } => palette,
        };
        let tints = self.section_tints(pos, palette.iter().map(|&id| self.state(id)));
        if tints.iter().all(Option::is_none) {
            return None;
        }
        let mut out = Box::new([u32::MAX; 768]);
        for (k, grid) in tints.iter().enumerate() {
            if let Some(grid) = grid {
                for (i, c) in grid.iter().enumerate() {
                    out[k * 256 + i] = c.unwrap_or(u32::MAX);
                }
            }
        }
        Some(out)
    }

    /// Sun, moon phases and clouds textures, shareable across threads, with the
    /// version that reloads bump.
    pub fn env_snapshot(&self) -> ([Option<Arc<Image>>; 3], u64) {
        (self.env.clone(), self.env_version)
    }

    pub fn asset_bytes(&self, path: &str) -> Option<Vec<u8>> {
        self.asset_files.get(path).map(|bytes| (**bytes).clone())
    }

    /// Whether the path is staged at all — no byte copy, unlike `asset_bytes`.
    pub fn has_asset(&self, path: &str) -> bool {
        self.asset_files.contains_key(path)
    }

    /// Sections, defined states, and bytes of block data, for stats. `stats`
    /// sums per-section heap use — callers that only need the count should use
    /// [`Self::section_count`] instead.
    pub fn stats(&self) -> (usize, usize, usize) {
        (self.sections.len(), self.states.len(), self.sections.values().map(Blocks::heap_bytes).sum())
    }

    /// Loaded section count — O(1), unlike `stats()`'s heap-byte sum.
    pub fn section_count(&self) -> usize {
        self.sections.len()
    }

    /// `column_sections` bookkeeping: kept in sync with `sections` at every
    /// insert/remove site so column queries never scan the map.
    fn column_insert(&mut self, pos: IVec3) {
        self.column_sections.entry((pos.x, pos.z)).or_default().push(pos.y);
    }

    fn column_remove(&mut self, pos: IVec3) {
        if let std::collections::hash_map::Entry::Occupied(mut e) = self.column_sections.entry((pos.x, pos.z)) {
            let ys = e.get_mut();
            if let Some(i) = ys.iter().position(|&y| y == pos.y) {
                ys.swap_remove(i);
            }
            if ys.is_empty() {
                e.remove();
            }
        }
    }

    /// Marks every loaded section in the 3×3 columns around `(cx, cz)` dirty.
    fn dirty_column_neighborhood(&mut self, cx: i32, cz: i32, dirty: &mut FxHashSet<IVec3>) {
        for dx in -1..=1 {
            for dz in -1..=1 {
                if let Some(ys) = self.column_sections.get(&(cx + dx, cz + dz)) {
                    dirty.extend(ys.iter().map(|&y| IVec3::new(cx + dx, y, cz + dz)));
                }
            }
        }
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
    /// kind hide each other whatever their level. `state` is the caller's already-fetched
    /// `id` info — the culled path would otherwise re-hash it once per hidden face.
    fn hides(&self, other: u32, id: u32, state: &StateInfo) -> bool {
        if other == 0 {
            return false;
        }
        let n = self.state(other);
        if n.opaque() || (other == id && state.flags & flags::SELF_CULL != 0) {
            return true;
        }
        n.liquid() && state.liquid() && n.model == state.model
    }

    /// Biome colour `kind` (0 grass, 1 foliage, 2 water) at a block column, averaged over the
    /// 3x3 columns around it like `BiomeColorHelper`; `None` where no biome data is loaded.
    /// Kept for tests — `tint_grid` computes the same blend with prefetched chunks.
    #[cfg(test)]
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
    fn section_tints<'a>(&'a self, pos: IVec3, states: impl Iterator<Item = &'a StateInfo>) -> [Option<Box<[Option<u32>; 256]>>; 3] {
        let mut out: [Option<Box<[Option<u32>; 256]>>; 3] = [None, None, None];
        for info in states {
            // Index 0's kind rides the TINT_* flags; other indexes only exist in
            // `tint_kinds` — a biome colour at index 3 still needs its grid.
            let mut needed = biome_tint(info.flags).map(|k| 1u8 << k).unwrap_or(0);
            if info.tint_kinds != 0 {
                for k in 0..16 {
                    let kind = (info.tint_kinds >> (k * 4)) & 0xF;
                    if (1..=3).contains(&kind) {
                        needed |= 1 << (kind - 1);
                    }
                }
            }
            for (slot, grid) in out.iter_mut().enumerate() {
                if needed >> slot & 1 != 0 && grid.is_none() {
                    *grid = Some(self.tint_grid(pos, slot));
                }
            }
            if out.iter().all(Option::is_some) {
                break;
            }
        }
        out
    }

    /// One per-column biome-colour grid for a section. The 3x3 column blend spans
    /// exactly nine chunks and a handful of biome defs — fetched once per grid
    /// instead of re-hashed 9x per column (2300 lookups -> ~10).
    fn tint_grid(&self, pos: IVec3, kind: usize) -> Box<[Option<u32>; 256]> {
        let mut chunks = [(None, None); 9];
        for dz in 0..3usize {
            for dx in 0..3usize {
                let cc = (pos.x - 1 + dx as i32, pos.z - 1 + dz as i32);
                chunks[dz * 3 + dx] = (self.columns.get(&cc), self.column_colors.get(&cc));
            }
        }
        let mut biome_memo: Vec<(u32, &([u32; 3], u32))> = Vec::new();
        let mut grid = Box::new([None; 256]);
        for (i, cell) in grid.iter_mut().enumerate() {
            let (bx, bz) = (pos.x * 16 + (i % 16) as i32, pos.z * 16 + (i / 16) as i32);
            let (mut sum, mut n) = ([0u32; 3], 0u32);
            for dz in -1..=1i32 {
                for dx in -1..=1i32 {
                    let (colx, colz) = (bx + dx, bz + dz);
                    let (cx, cz) = (colx.div_euclid(16), colz.div_euclid(16));
                    let slot = ((cz - pos.z + 1) * 3 + (cx - pos.x + 1)) as usize;
                    let Some(&(Some(ids), colors)) = chunks.get(slot) else {
                        continue;
                    };
                    let local = colz.rem_euclid(16) * 16 + colx.rem_euclid(16);
                    let id = ids[local as usize];
                    let entry = match biome_memo.iter().find(|(b, _)| *b == id) {
                        Some(&(_, v)) => Some(v),
                        None => match self.biomes.get(&id) {
                            Some(v) => {
                                biome_memo.push((id, v));
                                Some(v)
                            }
                            None => None,
                        },
                    };
                    let Some(&(cols, biome_flags)) = entry else {
                        continue;
                    };
                    let real = (kind < 2 && biome_flags & BIOME_DYNAMIC != 0)
                        .then(|| colors.and_then(|c| c.get(&(local as u8))).map(|c| c[kind]))
                        .flatten();
                    let c = match real {
                        Some(c) => c,
                        None if kind == 0 && biome_flags & BIOME_SWAMP_NOISE != 0 => noise::swamp_grass(colx, colz),
                        None => cols[kind],
                    };
                    sum = [sum[0] + (c >> 16 & 0xFF), sum[1] + (c >> 8 & 0xFF), sum[2] + (c & 0xFF)];
                    n += 1;
                }
            }
            *cell = (n > 0).then(|| ((sum[0] / n) << 16) | ((sum[1] / n) << 8) | (sum[2] / n));
        }
        grid
    }

    /// The cell's real `getPackedLightmapCoords` at its own position when a
    /// `LIGHT_CUSTOM` state sent one: `sky << 20 | block << 4` nibbles, extracted
    /// the way Forge's `BlockInfo` does. Test-visible view of the cell record;
    /// the hot path reads the same data through `Neighbourhood::light_override`.
    #[cfg(test)]
    fn light_override(&self, section: IVec3, p: IVec3) -> Option<(u8, u8)> {
        let local = p.rem_euclid(IVec3::splat(16));
        let packed = self
            .cell_lights
            .get(&(section + p.div_euclid(IVec3::splat(16))))?
            .get(&(index(local.x, local.y, local.z) as u16))?[0];
        Some((((packed >> 4) & 0xF) as u8, ((packed >> 20) & 0xF) as u8))
    }

    /// The rendered state's `getPackedLightmapCoords` at centre and the six side
    /// positions — what Forge's `updateFlatLighting` asks — when `here` carries a
    /// `LIGHT_CUSTOM` record.
    fn flat_override(&self, section: IVec3, here: IVec3) -> Option<[(u8, u8); 7]> {
        let nib = |packed: u32| (((packed >> 4) & 0xF) as u8, ((packed >> 20) & 0xF) as u8);
        Some(self.cell_lights.get(&section)?.get(&(index(here.x, here.y, here.z) as u16))?.map(nib))
    }
}

/// The ≤8 sections a 3x3x3 or 1+6 lighting neighbourhood touches, each map key
/// hashed once: blocks, light nibbles and custom-light records come back as
/// direct array indexes for every cell after the first.
type Neighbour<'w> = (Option<&'w Blocks>, Option<&'w [u8; 4096]>, Option<&'w FxHashMap<u16, [u32; 7]>>);

struct Neighbourhood<'w> {
    world: &'w World,
    secs: [IVec3; 27],
    blocks: [Option<&'w Blocks>; 27],
    lights: [Option<&'w [u8; 4096]>; 27],
    customs: [Option<&'w FxHashMap<u16, [u32; 7]>>; 27],
    n: usize,
}

impl<'w> Neighbourhood<'w> {
    fn new(world: &'w World) -> Self {
        Self { world, secs: [IVec3::ZERO; 27], blocks: [None; 27], lights: [None; 27], customs: [None; 27], n: 0 }
    }

    fn at(&mut self, sec: IVec3) -> Neighbour<'w> {
        if let Some(i) = self.secs[..self.n].iter().position(|&s| s == sec) {
            return (self.blocks[i], self.lights[i], self.customs[i]);
        }
        let r: Neighbour<'w> = (
            self.world.sections.get(&sec),
            self.world.light.get(&sec).map(|l| &**l),
            self.world.cell_lights.get(&sec),
        );
        // The whole ±1 cube fits: corner cells' AO/light samples touch all 26
        // neighbours, so a smaller cache re-queried the maps on every call.
        if self.n < 27 {
            self.secs[self.n] = sec;
            (self.blocks[self.n], self.lights[self.n], self.customs[self.n]) = r;
            self.n += 1;
        }
        r
    }

    fn id_at(&mut self, section: IVec3, p: IVec3) -> u32 {
        let local = p.rem_euclid(IVec3::splat(16));
        self.at(section + p.div_euclid(IVec3::splat(16))).0
            .map_or(0, |b| b.get(index(local.x, local.y, local.z)))
    }

    fn light_pair(&mut self, section: IVec3, p: IVec3) -> (u8, u8) {
        let local = p.rem_euclid(IVec3::splat(16));
        let sec = section + p.div_euclid(IVec3::splat(16));
        match self.at(sec).1 {
            Some(light) => {
                let i = index(local.x, local.y, local.z);
                let nibble = |base: usize| (light[base + i / 2] >> ((i & 1) * 4)) & 15;
                (nibble(0), nibble(2048))
            }
            None => (0, if self.world.has_sky { 15 } else { 0 }),
        }
    }

    fn light_override(&mut self, section: IVec3, p: IVec3) -> Option<(u8, u8)> {
        let local = p.rem_euclid(IVec3::splat(16));
        let packed = self.at(section + p.div_euclid(IVec3::splat(16))).2?
            .get(&(index(local.x, local.y, local.z) as u16))?[0];
        Some((((packed >> 4) & 0xF) as u8, ((packed >> 20) & 0xF) as u8))
    }
}

impl World {
    /// Forge `BlockInfo.updateLightMatrix` for the block at `here` (section-relative): the 3x3x3
    /// neighbourhood's light-passes flags, packed light (each cell's own emission) and AO
    /// values, folded into per-corner sky and block light matrices. `nbh` is the mesh-wide
    /// section cache — border lookups are shared across every cell and quad.
    fn light_matrix(&self, nbh: &mut Neighbourhood, section: IVec3, here: IVec3, state: &StateInfo) -> LightMatrix {
        let mut t = [[[false; 3]; 3]; 3];
        let mut s = [[[0i32; 3]; 3]; 3];
        let mut b = [[[0i32; 3]; 3]; 3];
        let mut ao = [[[1.0f32; 3]; 3]; 3];
        for x in 0..3 {
            for y in 0..3 {
                for z in 0..3 {
                    let p = here + IVec3::new(x as i32 - 1, y as i32 - 1, z as i32 - 1);
                    let id = nbh.id_at(section, p);
                    let cell = self.state(id);
                    // getLightOpacity < 15 (air passes light).
                    t[x][y][z] = id == 0 || cell.flags & flags::LIGHT_PASSES != 0;
                    // Each cell's own getPackedLightmapCoords: a custom override is the
                    // final answer (emission is already inside it); otherwise liquids
                    // take the brighter of themselves and the cell above (BlockLiquid),
                    // others their stored light max the state's emission.
                    let (mut bl, mut sl) = nbh.light_pair(section, p);
                    let mut overridden = false;
                    if cell.flags & flags::LIGHT_CUSTOM != 0
                        && let Some((ob, os)) = nbh.light_override(section, p)
                    {
                        (bl, sl) = (ob, os);
                        overridden = true;
                    }
                    if cell.liquid() && !overridden {
                        let (ab, asl) = nbh.light_pair(section, p + IVec3::Y);
                        bl = bl.max(ab);
                        sl = sl.max(asl);
                    }
                    s[x][y][z] = i32::from(sl);
                    b[x][y][z] = i32::from(if overridden {
                        bl
                    } else {
                        bl.max(((cell.flags >> flags::LIGHT_SHIFT) & 15) as u8)
                    });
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

    /// Forge `BlockInfo.updateFlatLighting`: the *rendered* state's
    /// `getPackedLightmapCoords` at its own position and the six side positions.
    /// A `LIGHT_CUSTOM` state's record holds all seven real answers; anything else
    /// is the default impl's `combinedLight(p).max(emission)` — neighbour methods
    /// are never called for flat lighting.
    fn flat_lights(&self, nbh: &mut Neighbourhood, section: IVec3, here: IVec3, rendered: &StateInfo, emission: u8) -> [(u8, u8); 7] {
        if rendered.flags & flags::LIGHT_CUSTOM != 0
            && let Some(rec) = self.flat_override(section, here)
        {
            return rec;
        }
        let at = |nbh: &mut Neighbourhood, p: IVec3| {
            let (b, s) = nbh.light_pair(section, p);
            (b.max(emission), s)
        };
        let mut out = [at(nbh, here); 7];
        for (i, dir) in FORGE_SIDES.iter().enumerate() {
            out[i + 1] = at(nbh, here + dir.offset());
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
    fn fluid_height(&self, nbh: &mut Neighbourhood, section: IVec3, p: IVec3, id: u32) -> f32 {
        let (mut count, mut sum) = (0i32, 0.0f32);
        for j in 0..4 {
            let q = p + IVec3::new(-(j & 1), 0, -((j >> 1) & 1));
            if self.same_fluid(nbh.id_at(section, q + IVec3::Y), id) {
                return 1.0;
            }
            let other = nbh.id_at(section, q);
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
    fn slope_angle(&self, nbh: &mut Neighbourhood, section: IVec3, p: IVec3, id: u32) -> f32 {
        let depth = self.rendered_depth(id, id);
        let (mut dx, mut dz) = (0.0f64, 0.0f64);
        // EnumFacing.Plane.HORIZONTAL order: north, east, south, west.
        for off in [IVec3::NEG_Z, IVec3::X, IVec3::Z, IVec3::NEG_X] {
            let n = p + off;
            let other = nbh.id_at(section, n);
            let mut j = self.rendered_depth(other, id);
            if j < 0 {
                let blocks = other != 0 && self.state(other).flags & flags::BLOCKS_MOVEMENT != 0;
                if !blocks {
                    j = self.rendered_depth(nbh.id_at(section, n - IVec3::Y), id);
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
    fn fluid_light(&self, nbh: &mut Neighbourhood, section: IVec3, p: IVec3) -> [u8; 2] {
        let (b0, s0) = nbh.light_pair(section, p);
        let (b1, s1) = nbh.light_pair(section, p + IVec3::Y);
        [b0.max(b1) * 16, s0.max(s1) * 16]
    }

    /// Port of `BlockFluidRenderer.renderFluid` (vanilla liquids). Sprite rects
    /// arrive with the state definition, measured on the vanilla atlas.
    fn fluid(&self, nbh: &mut Neighbourhood, mesh: &mut Mesh, section: IVec3, here: IVec3, id: u32, tint: u32, layer: u8) {
        let state = self.state(id);
        let still_name = state.model.strip_prefix(FLUID_PREFIX).unwrap_or_default();
        let lava = still_name.contains("lava");
        let rect = |i: usize| {
            let [u0, v0, u1, v1] = state.sprites.get(i).copied().unwrap_or_default();
            Rect { u0, v0, u1, v1 }
        };
        let (still, flow, overlay) = (rect(0), rect(1), rect(2));
        let f = |shift: u32| ((tint >> shift) & 0xFF) as f32 / 255.0;
        let (cr, cg, cb) = (f(16), f(8), f(0));
        let byte = |v: f32| (v * 255.0) as u8;
        let side_rendered = |nbh: &mut Neighbourhood, off: IVec3| {
            let other = nbh.id_at(section, here + off);
            !self.same_fluid(other, id) && (off == IVec3::Y || other == 0 || !self.state(other).opaque())
        };
        let up = side_rendered(nbh, IVec3::Y);
        let down = side_rendered(nbh, IVec3::NEG_Y);
        let sides = [IVec3::NEG_Z, IVec3::Z, IVec3::NEG_X, IVec3::X].map(|off| side_rendered(nbh, off));
        let mut h = [
            self.fluid_height(nbh, section, here, id),
            self.fluid_height(nbh, section, here + IVec3::Z, id),
            self.fluid_height(nbh, section, here + IVec3::new(1, 0, 1), id),
            self.fluid_height(nbh, section, here + IVec3::X, id),
        ];
        let o = here.as_vec3();
        let mut quad = |p: [Vec3; 4], uv: [[f32; 2]; 4], color: [u8; 3], light: [u8; 2]| {
            let verts = std::array::from_fn(|i| Vertex {
                pos: (o + p[i]).to_array(),
                uv: uv[i],
                color: [color[0], color[1], color[2], layer],
                light: [light[0], light[1], 0, 0],
            });
            if layer == TRANSLUCENT_LAYER {
                mesh.translucent.extend(verts);
            } else {
                mesh.opaque.push(verts);
            }
        };
        let v = Vec3::new;
        if up {
            let angle = self.slope_angle(nbh, section, here, id);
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
            let light = self.fluid_light(nbh, section, here);
            let color = [byte(cr), byte(cg), byte(cb)];
            let top = [v(0.0, h[0], 0.0), v(0.0, h[1], 1.0), v(1.0, h[2], 1.0), v(1.0, h[3], 0.0)];
            quad(top, uv, color, light);
            if self.renders_sides_above(nbh, section, here + IVec3::Y, id) {
                quad([top[0], top[3], top[2], top[1]], [uv[0], uv[3], uv[2], uv[1]], color, light);
            }
        }
        if down {
            let light = self.fluid_light(nbh, section, here - IVec3::Y);
            let (u0, u1, v0, v1) = (still.u0, still.u1, still.v0, still.v1);
            let c = byte(0.5);
            quad([v(0.0, 0.0, 1.0), v(0.0, 0.0, 0.0), v(1.0, 0.0, 0.0), v(1.0, 0.0, 1.0)], [[u0, v1], [u0, v0], [u1, v0], [u1, v1]], [c, c, c], light);
        }
        let e = 0.001f32;
        for (i, off) in [IVec3::NEG_Z, IVec3::Z, IVec3::NEG_X, IVec3::X].into_iter().enumerate() {
            if !sides[i] {
                continue;
            }
            let neighbour = nbh.id_at(section, here + off);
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
            let light = self.fluid_light(nbh, section, here + off);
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
    fn renders_sides_above(&self, nbh: &mut Neighbourhood, section: IVec3, p: IVec3, id: u32) -> bool {
        (-1..=1).any(|x| {
            (-1..=1).any(|z| {
                let other = nbh.id_at(section, p + IVec3::new(x, 0, z));
                !self.same_fluid(other, id) && (other == 0 || !self.state(other).opaque())
            })
        })
    }
    /// Per-palette-entry (id, state, render, certified) for a section — the
    /// mesher's hot lookup table, shared with the GPU-eligibility checks.
    fn mesh_entries<'a>(&'a self, blocks: &'a Blocks) -> Vec<(u32, &'a StateInfo, Option<&'a Render>, bool)> {
        let palette: &[u32] = match blocks {
            Blocks::Uniform(id) => std::slice::from_ref(id),
            Blocks::Small { palette, .. } | Blocks::Large { palette, .. } => palette,
        };
        palette.iter()
            .map(|&id| (id, self.state(id), self.render(id), self.occluders.get(id as usize).copied().unwrap_or(false)))
            .collect()
    }

    /// Occupancy/certificate metadata before any geometry work: a fully hidden
    /// solid section emits no vertices but still occludes. `bounded` stays at
    /// its `Metadata::default` value — only vertex generation can unset it.
    fn occlusion_of(&self, blocks: &Blocks, entries: &[(u32, &StateInfo, Option<&Render>, bool)]) -> crate::occlusion::Metadata {
        let mut o = crate::occlusion::Metadata::default();
        if let Blocks::Uniform(_) = blocks {
            // Uniform storage skips the 4096-cell scan — one id decides all metadata.
            let certified = entries[0].3;
            o.trusted = certified || !entries[0].1.opaque();
            o.connectivity = if certified {
                crate::occlusion::Connectivity::CLOSED
            } else {
                crate::occlusion::Connectivity::OPEN
            };
        } else {
            // Mixed storage stays actual-cell based: an unused opaque palette id
            // can't make a section untrusted. The first non-opaque ends the scan —
            // `solid` only feeds the connectivity certificate when trusted stays true.
            let mut solid = [false; SECTION_VOLUME];
            for (i, cell) in solid.iter_mut().enumerate() {
                let (_, state, _, certified) = entries[blocks.slot(i)];
                if certified {
                    *cell = true;
                } else if state.opaque() {
                    o.trusted = false;
                    break;
                }
            }
            if o.trusted {
                o.connectivity = crate::occlusion::Connectivity::from_solid(&solid);
            }
        }
        o
    }

    /// Builds the mesh for one section. Returns an empty mesh for missing/fully hidden sections.
    pub fn mesh(&self, pos: IVec3) -> Mesh {
        let mut mesh = Mesh::default();
        let Some(blocks) = self.sections.get(&pos) else {
            return mesh;
        };
        // Per-palette-entry (id, state, render, certified): the 4096-cell scan and
        // every quad cull/light lookup index this hot array instead of probing
        // `states`, `renders` and `occluders` per cell.
        let entries = self.mesh_entries(blocks);
        mesh.occlusion = self.occlusion_of(blocks, &entries);
        if entries.iter().all(|e| e.2.is_none()) {
            return mesh;
        }
        // Vertex counts vary wildly by section; a modest reserve skips the early
        // doubling steps for typical sections (the Vec is transient — consumed by
        // the GPU upload).
        mesh.opaque.reserve(512);
        mesh.translucent.reserve(256);
        let tints = self.section_tints(pos, entries.iter().map(|e| e.1));
        let custom = self.tints.get(&pos);
        let cell_quads = self.cell_quads.get(&pos);
        // One shared section cache for the whole remesh: cull checks and every
        // block's 27-cell light neighbourhood resolve each border section once.
        let mut nbh = Neighbourhood::new(self);
        for y in 0..16 {
            for z in 0..16 {
                for x in 0..16 {
                    let (id, state, render, _) = entries[blocks.slot(index(x, y, z))];
                    let Some(render) = render else {
                        continue;
                    };
                    let here = IVec3::new(x, y, z);
                    let shift = state.offset(pos * 16 + here);
                    let origin = here.as_vec3() + shift;
                    let cutout = state.layer_alpha();
                    let emission = ((state.flags >> flags::LIGHT_SHIFT) & 15) as u8;
                    let smooth = self.ambient_occlusion && state.flags & flags::AMBIENT_OCCLUSION != 0 && emission == 0;
                    let full = state.flags & flags::FULL_CUBE != 0;
                    // Lighting data is only computed if a quad actually survives
                    // face culling — hidden blocks and the dedicated fluid path
                    // don't prepare unused 27-neighbour matrices.
                    let mut matrix = None;
                    let mut flat = None;
                    let cell = index(x, y, z) as u16;
                    let per_index = |k: u8| match state.tint_kind(k) {
                        kind @ (tint_kind::GRASS..=tint_kind::WATER) => tints[(kind - 1) as usize]
                            .as_ref()
                            .and_then(|grid| grid[(z * 16 + x) as usize]),
                        tint_kind::CUSTOM => custom.and_then(|c| c.get(&(cell | (u16::from(k) << 12)))).copied(),
                        _ => None,
                    }
                    .unwrap_or(render.tint);
                    let tint = per_index(0);
                    if state.liquid() && state.model.starts_with(FLUID_PREFIX) {
                        self.fluid(&mut nbh, &mut mesh, pos, here, id, if state.flags & flags::TINT_WATER != 0 { tint } else { WHITE }, cutout);
                        continue;
                    }
                    // Extended-state models (e.g. BC pipes): the per-cell bake Java
                    // sent for this block wins over the shared def's quads.
                    let quads: &[StateQuad] = if state.flags & flags::QUADS_CUSTOM != 0 {
                        cell_quads
                            .and_then(|m| m.get(&(index(x, y, z) as u16)))
                            .map(Vec::as_slice)
                            .unwrap_or(&render.quads)
                    } else {
                        &render.quads
                    };
                    for quad in quads {
                        if let Some(dir) = quad.cull {
                            let n = here + dir.offset();
                            let other = if n.min_element() >= 0 && n.max_element() <= 15 {
                                entries[blocks.slot(index(n.x, n.y, n.z))].0
                            } else {
                                nbh.id_at(pos, n)
                            };
                            if self.hides(other, id, state) {
                                continue;
                            }
                        }
                        // Forge light pipeline (ForgeBlockModelRenderer, on by default):
                        // VertexLighterSmoothAo when vanilla would smooth-light, else VertexLighterFlat.
                        if smooth {
                            if matrix.is_none() {
                                matrix = Some(self.light_matrix(&mut nbh, pos, here, state));
                            }
                        } else if flat.is_none() {
                            flat = Some(self.flat_lights(&mut nbh, pos, here, state, emission));
                        }
                        let n = quad_normal(&quad.pos);
                        let tint_rgb = quad.tinted.then(|| {
                            // Per-quad tintIndex: index 0 takes the cell tint already
                            // resolved; other indexes resolve their own kind — the same
                            // biome blend, or Java's per-(cell, index) colour.
                            let rgb = if quad.tint_index == 0 { tint } else { per_index(quad.tint_index) };
                            let c = |shift: u32| ((rgb >> shift) & 0xFF) as f32 / 255.0;
                            [c(16), c(8), c(0)]
                        });
                        // Forge `LightUtil.diffuseLight` shades by the quad's
                        // declared face, not the geometric normal.
                        let d = if quad.diffuse {
                            quad.face.map(diffuse_light).unwrap_or_else(|| diffuse(n))
                        } else {
                            1.0
                        };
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
                            // The quad's baked vertex colour (ABGR bytes) multiplies
                            // tint and light — usually white, custom IBakedModels can tint.
                            let [r, g, b, _] = quad.color[i].to_le_bytes();
                            let vcol = [r as f32 / 255.0, g as f32 / 255.0, b as f32 / 255.0];
                            colors[i] = std::array::from_fn(|k| pack_color(base[k] * vcol[k] * ao * d));
                            lights[i] = lm;
                        }
                        // Multi-layer models (e.g. pipe frames in cutout with a
                        // translucent glass centre) tag their quads per layer.
                        push_quad(&mut mesh, origin, quad, colors, lights, quad.layer.unwrap_or(cutout));
                    }
                }
            }
        }
        mesh.occlusion.bounded = mesh.vertices().iter().chain(mesh.translucent.iter())
            .all(|v| v.pos.iter().all(|c| c.is_finite() && (0.0..=16.0).contains(c)));
        mesh
    }

    /// Whether the small world-space AABB (camera eye + near plane) contains any
    /// OPAQUE voxel — inside-solid/noclip and near-clipped walls make volume
    /// occlusion incorrect. Bounded to 4096 voxels; any failure fails OPEN
    /// (occlusion off), never closed.
    pub fn occlusion_camera_safe(&self, min: DVec3, max: DVec3) -> bool {
        if !min.is_finite() || !max.is_finite() || min.x > max.x || min.y > max.y || min.z > max.z {
            return false;
        }
        // Both bounds floor: an AABB [15.9, 16.1] still touches block 16; the
        // previous floor/ceil version inspected an extra block either side.
        let lo = min.floor();
        let hi = max.floor();
        let (ilo, ihi) = (f64::from(i32::MIN), f64::from(i32::MAX));
        if lo.x < ilo || hi.x > ihi || lo.y < ilo || hi.y > ihi || lo.z < ilo || hi.z > ihi {
            return false;
        }
        let (lo, hi) = (lo.as_ivec3(), hi.as_ivec3());
        let volume = (0..3).try_fold(1i64, |acc, axis| {
            acc.checked_mul(i64::from(hi[axis]) - i64::from(lo[axis]) + 1)
        });
        if volume.is_none_or(|v| v <= 0 || v > 4096) {
            return false;
        }
        for y in lo.y..=hi.y {
            for z in lo.z..=hi.z {
                for x in lo.x..=hi.x {
                    let p = IVec3::new(x, y, z);
                    if self.state(self.id_at(IVec3::ZERO, p)).opaque() {
                        return false;
                    }
                }
            }
        }
        true
    }
}

/// The six outward faces of the block at `[f, t]` in `corners(dir, f, t)` order
/// (counter-clockwise seen from outside) — matches `models::cube`'s old layout.
fn corners(dir: Dir, f: Vec3, t: Vec3) -> [Vec3; 4] {
    let v = Vec3::new;
    match dir {
        Dir::Down => [v(f.x, f.y, t.z), v(f.x, f.y, f.z), v(t.x, f.y, f.z), v(t.x, f.y, t.z)],
        Dir::Up => [v(f.x, t.y, f.z), v(f.x, t.y, t.z), v(t.x, t.y, t.z), v(t.x, t.y, f.z)],
        Dir::North => [v(t.x, t.y, f.z), v(t.x, f.y, f.z), v(f.x, f.y, f.z), v(f.x, t.y, f.z)],
        Dir::South => [v(f.x, t.y, t.z), v(f.x, f.y, t.z), v(t.x, f.y, t.z), v(t.x, t.y, t.z)],
        Dir::West => [v(f.x, t.y, f.z), v(f.x, f.y, f.z), v(f.x, f.y, t.z), v(f.x, t.y, t.z)],
        Dir::East => [v(t.x, t.y, t.z), v(t.x, f.y, t.z), v(t.x, f.y, f.z), v(t.x, t.y, f.z)],
    }
}

/// The flat-colour cube drawn for states whose definition has no geometry yet.
/// UVs sit at atlas texel (0,0): a deliberately wrong texture for a state that
/// should never reach this path once every definition carries Java quads.
fn fallback_cube() -> Arc<Vec<StateQuad>> {
    static CUBE: std::sync::LazyLock<Arc<Vec<StateQuad>>> = std::sync::LazyLock::new(|| {
        Arc::new(
            Dir::ALL
                .iter()
                .map(|&dir| StateQuad {
                    pos: corners(dir, Vec3::ZERO, Vec3::ONE),
                    uv: [[0.0; 2]; 4],
                    color: [u32::MAX; 4],
                    cull: Some(dir),
                    face: Some(dir),
                    diffuse: true,
                    opaque: true,
                    tinted: true,
                    tint_index: 0,
                    layer: None,
                })
                .collect(),
        )
    });
    CUBE.clone()
}

/// Whether `quads` provably draws a complete opaque unit cube: every face has some
/// quad covering the face's four outward corners (any winding — Java's baked order
/// differs from the synthetic cube's, and coverage is what occludes) whose cull is
/// `None` or that same face. Extra quads are fine — they cannot remove a cube face;
/// a floating-rotated cube correctly fails.
fn closes_unit_cube(quads: &[StateQuad]) -> bool {
    closes_unit_cube_where(quads, |_| true)
}

/// [`closes_unit_cube`] where each face's matching quad must also pass `accept`
/// (Java's `opaque` scan of the sprite texels, for cutout-layer cubes).
fn closes_unit_cube_where(quads: &[StateQuad], accept: impl Fn(&StateQuad) -> bool) -> bool {
    Dir::ALL.into_iter().all(|dir| {
        let expected = corners(dir, Vec3::ZERO, Vec3::ONE);
        quads.iter().any(|q| (q.cull.is_none() || q.cull == Some(dir))
            && expected.iter().all(|e| q.pos.iter().any(|p| p.distance(*e) < 1e-3))
            && accept(q))
    })
}

/// Certified occluder: opaque full cube, no offsets, and the Java-baked quads
/// contain all six outward unit-cube faces. Cutout-layer cubes (leaves in fast
/// graphics) also certify when every one of those faces' sprite texels scanned
/// opaque on the Java side — alpha testing can then discard nothing. The
/// translucent layer never certifies.
fn occluder(info: &StateInfo, render: Option<&Render>) -> bool {
    let required = flags::OPAQUE | flags::FULL_CUBE;
    let rejected = flags::INVISIBLE | flags::LIQUID | flags::OFFSET_XZ | flags::OFFSET_XYZ;
    if info.flags & required != required || info.flags & rejected != 0 {
        return false;
    }
    let Some(render) = render else {
        return false;
    };
    match (info.flags & flags::LAYER_MASK) >> flags::LAYER_SHIFT {
        0 => closes_unit_cube(&render.quads),
        1 | 2 => closes_unit_cube_where(&render.quads, |quad| quad.opaque),
        _ => false,
    }
}

fn palette_contains(blocks: &Blocks, id: u32) -> bool {
    match blocks {
        Blocks::Uniform(u) => *u == id,
        Blocks::Small { palette, .. } | Blocks::Large { palette, .. } => palette.contains(&id),
    }
}

fn mark_with_neighbours(pos: IVec3, dirty: &mut FxHashSet<IVec3>) {
    // Every boundary face changes: the whole ±1 cube (vertex AO/light read
    // one cell into edge and corner diagonals).
    mark_neighbour_faces(pos, 0b11_1111, dirty);
}

/// Faces a cell touches: bits 0-5 = -X,+X,-Y,+Y,-Z,+Z. Only the neighbour across
/// a touched face needs a remesh — not all six.
fn boundary_faces(x: i32, y: i32, z: i32) -> u8 {
    u8::from(x == 0) | u8::from(x == 15) << 1 | u8::from(y == 0) << 2 | u8::from(y == 15) << 3 | u8::from(z == 0) << 4 | u8::from(z == 15) << 5
}

/// Faces touched by cells whose block or sky nibble differs (byte `i` of each
/// 2048-byte half holds cells `2i` and `2i + 1`).
fn changed_light_faces(old: &[u8; 4096], new: &[u8; 4096]) -> u8 {
    let mut faces = 0;
    for (i, (a, b)) in old.iter().zip(new.iter()).enumerate() {
        let diff = a ^ b;
        if diff == 0 {
            continue;
        }
        let first = (i % 2048) * 2;
        for (cell, nibble) in [(first, diff & 0xF), (first + 1, diff >> 4)] {
            if nibble != 0 {
                let cell = cell as i32;
                faces |= boundary_faces(cell % 16, cell / 256, (cell % 256) / 16);
                if faces == 0b11_1111 {
                    return faces;
                }
            }
        }
    }
    faces
}

fn mark_neighbour_faces(pos: IVec3, faces: u8, dirty: &mut FxHashSet<IVec3>) {
    dirty.insert(pos);
    // Vertex AO and light read one cell into edge/corner-diagonal sections:
    // expand each touched axis into its ±1 offsets and mark every non-empty
    // product, so an edge cell marks 3 neighbours and a corner cell all 7 —
    // matching the 26-section neighbourhood `mesh_key` keys on.
    for dx in axis_offs(faces & 0b11).iter().copied() {
        for dy in axis_offs(faces >> 2 & 0b11).iter().copied() {
            for dz in axis_offs(faces >> 4 & 0b11).iter().copied() {
                let d = IVec3::new(dx, dy, dz);
                if d != IVec3::ZERO {
                    dirty.insert(pos + d);
                }
            }
        }
    }
}

/// Boundary-face bits of one axis (bit0 = low face, bit1 = high face) to the
/// neighbour offsets it reaches on that axis.
fn axis_offs(bits: u8) -> &'static [i32] {
    match bits {
        0b01 => &[-1, 0],
        0b10 => &[0, 1],
        0b11 => &[-1, 0, 1],
        _ => &[0],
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

/// `LightUtil.diffuseLight(EnumFacing)`: Forge's per-face shading table.
fn diffuse_light(dir: Dir) -> f32 {
    match dir {
        Dir::Down => 0.5,
        Dir::Up => 1.0,
        Dir::North | Dir::South => 0.8,
        Dir::West | Dir::East => 0.6,
    }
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

/// The translucent layer's vertex-alpha code.
pub const TRANSLUCENT_LAYER: u8 = 64;

/// Colour alpha carries the layer code (see `StateInfo::layer_alpha`).
fn push_quad(mesh: &mut Mesh, origin: Vec3, quad: &StateQuad, colors: [[u8; 3]; 4], lights: [[u8; 2]; 4], layer: u8) {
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
    mesh.opaque.push(std::array::from_fn(vertex));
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
        let (mut d, mut r) = (FxHashSet::default(), Vec::new());
        let def = |flags, map_color| StateInfo { flags, map_color, tint: u32::MAX, ..Default::default() };
        for (id, info) in [
            (AIR, def(flags::INVISIBLE | flags::LIGHT_PASSES, 0)),
            (STONE, def(flags::OPAQUE | flags::FULL_CUBE | flags::COLLIDES | flags::NORMAL_CUBE | flags::AMBIENT_OCCLUSION, 0x707070)),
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
        w.apply(Update::Section(pos, Blocks::from_ids(&ids)), &mut FxHashSet::default(), &mut Vec::new());
    }

    fn faces(w: &World, pos: IVec3) -> usize {
        w.mesh(pos).opaque.len()
    }

    #[test]
    fn single_block_has_six_faces() {
        let mut w = world();
        put(&mut w, IVec3::ZERO, &[(5, 5, 5, STONE)]);
        assert_eq!(faces(&w, IVec3::ZERO), 6);
        assert_eq!(w.mesh(IVec3::ZERO).opaque.len(), 6);
    }

    #[test]
    fn mesh_key_replays_identically_and_tracks_every_input() {
        // The join stream, as a closure so reset+replay can rerun it.
        let build = || {
            let mut w = world();
            put(&mut w, IVec3::ZERO, &[(5, 5, 5, STONE)]);
            put(&mut w, IVec3::X, &[(0, 0, 0, STONE)]);
            let (mut d, mut r) = (FxHashSet::default(), Vec::new());
            w.apply(Update::Light(IVec3::ZERO, Box::new([7u8; 4096])), &mut d, &mut r);
            w.apply(Update::Tints(IVec3::ZERO, vec![(3, 0xFF00FF)]), &mut d, &mut r);
            w.apply(Update::ChunkBiomes(0, 0, Box::new([9u32; 256])), &mut d, &mut r);
            w
        };
        // Identical streams fingerprint identically — the rejoin cache hit.
        let key = build().mesh_key(IVec3::ZERO);
        assert_eq!(key, build().mesh_key(IVec3::ZERO));

        // A neighbour one section out is inside the 27-halo.
        let mut w = build();
        put(&mut w, IVec3::X, &[(0, 0, 0, GLASS)]);
        assert_ne!(key, w.mesh_key(IVec3::ZERO));
        // Two chunks out is not.
        let mut w = build();
        put(&mut w, IVec3::new(2, 0, 0), &[(0, 0, 0, GLASS)]);
        assert_eq!(key, w.mesh_key(IVec3::ZERO));
        // Light overlays count on the section itself and on neighbours.
        let mut w = build();
        w.apply(Update::Light(IVec3::ZERO, Box::new([9u8; 4096])), &mut FxHashSet::default(), &mut Vec::new());
        assert_ne!(key, w.mesh_key(IVec3::ZERO));
        let mut w = build();
        w.apply(Update::Light(IVec3::X, Box::new([9u8; 4096])), &mut FxHashSet::default(), &mut Vec::new());
        assert_ne!(key, w.mesh_key(IVec3::ZERO));
        // A single changed cell counts.
        let mut w = build();
        w.apply(Update::SetBlock(IVec3::new(5, 5, 5), GLASS), &mut FxHashSet::default(), &mut Vec::new());
        assert_ne!(key, w.mesh_key(IVec3::ZERO));
        // Biome data feeding the 3x3 tint blend counts.
        let mut w = build();
        w.apply(Update::ChunkBiomes(0, 0, Box::new([8u32; 256])), &mut FxHashSet::default(), &mut Vec::new());
        assert_ne!(key, w.mesh_key(IVec3::ZERO));

        // Reset + identical replay reproduces the key — the actual rejoin path.
        let mut w = build();
        w.apply(Update::Reset, &mut FxHashSet::default(), &mut Vec::new());
        assert_eq!(key, build().mesh_key(IVec3::ZERO));
        let _ = w;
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

    const FAKE_SOLID: u32 = 8;

    #[test]
    fn mesh_keeps_occlusion_metadata_for_hidden_geometry() {
        use crate::occlusion::Connectivity;
        let mut w = world();
        w.apply(Update::StateDef(FAKE_SOLID, StateInfo { flags: flags::OPAQUE, ..Default::default() }), &mut FxHashSet::default(), &mut Vec::new());
        // Uniform solid stone boxed in by solid neighbours: no geometry, still a wall.
        w.apply(Update::Section(IVec3::ZERO, Blocks::Uniform(STONE)), &mut FxHashSet::default(), &mut Vec::new());
        for dir in Dir::ALL {
            w.apply(Update::Section(IVec3::ZERO + dir.offset(), Blocks::Uniform(STONE)), &mut FxHashSet::default(), &mut Vec::new());
        }
        let mesh = w.mesh(IVec3::ZERO);
        assert!(mesh.is_empty(), "fully hidden section emits no geometry");
        assert_eq!(mesh.occlusion.connectivity, Connectivity::CLOSED);
        assert!(mesh.occlusion.trusted && mesh.occlusion.bounded);
        // A 1x1 tunnel through the middle reconnects -X/+X only.
        let mut ids = vec![STONE; SECTION_VOLUME];
        for x in 0..16 {
            ids[index(x, 8, 8)] = AIR;
        }
        w.apply(Update::Section(IVec3::Y, Blocks::from_ids(&ids)), &mut FxHashSet::default(), &mut Vec::new());
        let mesh = w.mesh(IVec3::Y);
        assert_eq!(mesh.occlusion.connectivity.exits(1), 0b11);
        assert_eq!(mesh.occlusion.connectivity.exits(4), 0, "no -Z entry path");
        // An OPAQUE state whose model isn't a certified cube makes the section untrusted.
        let mut ids = vec![AIR; SECTION_VOLUME];
        ids[index(4, 4, 4)] = FAKE_SOLID;
        w.apply(Update::Section(IVec3::new(0, 2, 0), Blocks::from_ids(&ids)), &mut FxHashSet::default(), &mut Vec::new());
        let mesh = w.mesh(IVec3::new(0, 2, 0));
        assert!(!mesh.occlusion.trusted, "OPAQUE-but-uncertified states are unsafe");
        assert_eq!(mesh.occlusion.connectivity, Connectivity::OPEN);
    }

    #[test]
    fn updates_keep_occlusion_coherent() {
        let mut w = world();
        let (mut dirty, mut removed) = (FxHashSet::default(), Vec::new());
        w.apply(Update::Section(IVec3::ZERO, Blocks::Uniform(STONE)), &mut dirty, &mut removed);
        w.apply(Update::Section(IVec3::X, Blocks::Uniform(STONE)), &mut dirty, &mut removed);
        dirty.clear();
        // Boundary overrides dirty neighbours; interior-only overrides don't.
        w.apply(Update::Overrides(IVec3::ZERO, vec![(index(15, 8, 8) as u16, AIR)]), &mut dirty, &mut removed);
        assert!(dirty.contains(&IVec3::X), "boundary override must rebuild the neighbour");
        dirty.clear();
        w.apply(Update::Overrides(IVec3::ZERO, vec![(index(8, 8, 8) as u16, AIR)]), &mut dirty, &mut removed);
        assert_eq!(dirty.len(), 1, "interior override affects only its own section");
        dirty.clear();
        // Unloading a chunk dirties surviving neighbours (newly exposed faces).
        dirty.clear();
        w.apply(Update::UnloadChunk(0, 0), &mut dirty, &mut removed);
        assert!(dirty.contains(&IVec3::X), "unloaded chunk exposes neighbour faces");
        // Redefining a used state remeshes every section referencing it.
        dirty.clear();
        w.apply(Update::Section(IVec3::ZERO, Blocks::Uniform(STONE)), &mut FxHashSet::default(), &mut Vec::new());
        dirty.clear();
        w.apply(Update::StateDef(STONE, StateInfo { flags: flags::OPAQUE | flags::FULL_CUBE | flags::COLLIDES, map_color: 0xFF0000, tint: u32::MAX, ..Default::default() }), &mut dirty, &mut removed);
        assert!(dirty.contains(&IVec3::ZERO), "changed state definition remeshes users");
        // Reset clears occlusion metadata for sections dropped before it arrived.
        w.apply(Update::Section(IVec3::ZERO, Blocks::Uniform(0)), &mut dirty, &mut removed);
        removed.clear();
        w.apply(Update::Reset, &mut dirty, &mut removed);
        assert!(!w.contains(IVec3::ZERO) && w.occluders.is_empty());
    }

    #[test]
    fn open_states_stay_open_and_trusted() {
        use crate::occlusion::Connectivity;
        let mut w = world();
        for (i, id) in [GLASS, LEAVES, WATER, GRASS_PLANT].into_iter().enumerate() {
            let pos = IVec3::new(i as i32, 0, 0);
            w.apply(Update::Section(pos, Blocks::Uniform(id)), &mut FxHashSet::default(), &mut Vec::new());
            let m = w.mesh(pos).occlusion;
            assert_eq!(m.connectivity, Connectivity::OPEN, "state {id} never occludes");
            assert!(m.trusted && m.bounded, "state {id} is safe and bounded");
        }
        // The OPAQUE flag alone is misleading without a certified model: untrusted.
        w.apply(Update::StateDef(FAKE_SOLID, StateInfo { flags: flags::OPAQUE, ..Default::default() }), &mut FxHashSet::default(), &mut Vec::new());
        let pos = IVec3::new(0, 5, 0);
        w.apply(Update::Section(pos, Blocks::Uniform(FAKE_SOLID)), &mut FxHashSet::default(), &mut Vec::new());
        assert!(!w.mesh(pos).occlusion.trusted);
        // Redefining it into a proper solid cube restores trust.
        w.apply(Update::StateDef(FAKE_SOLID, StateInfo { flags: flags::OPAQUE | flags::FULL_CUBE | flags::COLLIDES, ..Default::default() }), &mut FxHashSet::default(), &mut Vec::new());
        w.apply(Update::Section(pos, Blocks::Uniform(FAKE_SOLID)), &mut FxHashSet::default(), &mut Vec::new());
        assert!(w.mesh(pos).occlusion.trusted, "re-certified model restores trust");
    }

    #[test]
    fn uniform_occlusion_matches_explicit_cells() {
        use crate::occlusion::Connectivity;
        let mut w = world();
        w.apply(Update::StateDef(FAKE_SOLID, StateInfo { flags: flags::OPAQUE, ..Default::default() }), &mut FxHashSet::default(), &mut Vec::new());
        for (i, (id, connectivity, trusted)) in [
            (STONE, Connectivity::CLOSED, true),
            (GLASS, Connectivity::OPEN, true),
            (GRASS_PLANT, Connectivity::OPEN, true),
            (FAKE_SOLID, Connectivity::OPEN, false),
        ].into_iter().enumerate() {
            let uniform_pos = IVec3::new(i as i32 * 2, 4, 0);
            let small_pos = uniform_pos + IVec3::X;
            w.apply(Update::Section(uniform_pos, Blocks::Uniform(id)), &mut FxHashSet::default(), &mut Vec::new());
            // Same cells through palette storage, plus an unused untrusted palette
            // id that must NOT poison the section (cells decide, not the palette).
            w.apply(Update::Section(small_pos, Blocks::Small { palette: vec![id, FAKE_SOLID], cells: Box::new([0; SECTION_VOLUME]) }), &mut FxHashSet::default(), &mut Vec::new());
            for pos in [uniform_pos, small_pos] {
                let m = w.mesh(pos).occlusion;
                assert_eq!((m.connectivity, m.trusted, m.bounded), (connectivity, trusted, true), "pos {pos} id {id}");
            }
        }
    }

    #[test]
    fn camera_region_rejects_opaque_voxels() {
        let mut w = world();
        w.apply(Update::Section(IVec3::ZERO, Blocks::Uniform(STONE)), &mut FxHashSet::default(), &mut Vec::new());
        assert!(!w.occlusion_camera_safe(DVec3::new(1.0, 1.0, 1.0), DVec3::new(1.2, 1.2, 1.2)), "inside solid");
        assert!(w.occlusion_camera_safe(DVec3::new(40.0, 40.0, 40.0), DVec3::new(40.2, 40.2, 40.2)), "far air");
        assert!(w.occlusion_camera_safe(DVec3::new(-40.0, -40.0, -40.0), DVec3::new(-39.8, -39.8, -39.8)), "missing sections are open");
        assert!(!w.occlusion_camera_safe(DVec3::new(-500.0, -500.0, -500.0), DVec3::new(500.0, 500.0, 500.0)), "oversized region disables occlusion");
        assert!(w.occlusion_camera_safe(DVec3::new(1.1, 1.1, -0.9), DVec3::new(1.2, 1.2, -0.1)),
            "adjacent air must not include the next voxel through ceiling rounding");
        for (min, max) in [
            (DVec3::NAN, DVec3::ONE),
            (DVec3::ZERO, DVec3::splat(f64::INFINITY)),
            (DVec3::splat(-1e30), DVec3::splat(1e30)),
            (DVec3::splat(1e30), DVec3::splat(1e30)),
            (DVec3::new(2.0, 1.0, 1.0), DVec3::new(1.0, 2.0, 2.0)),
            (DVec3::splat(f64::from(i32::MIN)), DVec3::splat(f64::from(i32::MAX))),
        ] {
            assert!(!w.occlusion_camera_safe(min, max));
        }
    }

    #[test]
    fn actual_model_shape_controls_occlusion_trust_and_bounds() {
        let mut w = world();
        let id = FAKE_SOLID;
        let flags = flags::OPAQUE | flags::FULL_CUBE | flags::COLLIDES;
        w.apply(Update::StateDef(id, StateInfo { flags, ..Default::default() }),
            &mut FxHashSet::default(), &mut Vec::new());
        assert!(w.occluders[id as usize], "the normal full-cube fallback certifies");

        // Supply quads directly at this unit-test seam: no state-def record is
        // needed to test the same certificate the StateDef arm computes.
        let install = |w: &mut World, quads: Vec<StateQuad>| {
            w.renders[id as usize] = Some(Render { quads: Arc::new(quads), tint: WHITE });
            let certified = occluder(w.state(id), w.render(id));
            w.occluders[id as usize] = certified;
        };
        let mut partial = fallback_cube().as_ref().clone();
        partial.pop();
        install(&mut w, partial);
        put(&mut w, IVec3::ZERO, &[(8, 8, 8, id)]);
        let mesh = w.mesh(IVec3::ZERO);
        assert!(!mesh.occlusion.trusted, "full/opaque flags cannot certify a missing model face");
        assert_eq!(mesh.occlusion.connectivity, crate::occlusion::Connectivity::OPEN);

        // Java's baked winding can differ from the synthetic cube's, and matrix
        // transforms leave float epsilon: certification is face coverage.
        let mut reversed = fallback_cube().as_ref().clone();
        for q in &mut reversed {
            q.pos.reverse();
            q.pos[0].x += 1e-4;
        }
        install(&mut w, reversed);
        assert!(w.occluders[id as usize], "reversed winding and float noise still certify");

        w.apply(Update::StateDef(id, StateInfo { flags: flags::FULL_CUBE | flags::COLLIDES, ..Default::default() }),
            &mut FxHashSet::default(), &mut Vec::new());
        let mut extended = fallback_cube().as_ref().clone();
        for q in &mut extended {
            for p in &mut q.pos { p.x *= 2.0; }
        }
        install(&mut w, extended);
        put(&mut w, IVec3::ZERO, &[(15, 8, 8, id)]);
        let mesh = w.mesh(IVec3::ZERO);
        assert!(mesh.vertices().iter().any(|v| v.pos[0] > 16.0));
        assert!(mesh.occlusion.trusted);
        assert!(!mesh.occlusion.bounded, "actual emitted geometry beyond the section must bypass culling");
    }

    #[test]
    fn leaves_keep_inner_faces_and_are_alpha_tested() {
        let mut w = world();
        put(&mut w, IVec3::ZERO, &[(5, 5, 5, LEAVES), (6, 5, 5, LEAVES)]);
        let mesh = w.mesh(IVec3::ZERO);
        assert_eq!(mesh.opaque.len(), 12, "fancy leaves draw the faces between them");
        assert!(mesh.vertices().iter().all(|v| v.color[3] == 128), "cutout-mipped layer (leaves)");
        put(&mut w, IVec3::ZERO, &[(5, 5, 5, STONE)]);
        assert!(w.mesh(IVec3::ZERO).vertices().iter().all(|v| v.color[3] == 0), "solid layer");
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
        let (mut d, mut r) = (FxHashSet::default(), Vec::new());
        const GRASS: u32 = 8;
        let info = StateInfo {
            flags: flags::OPAQUE | flags::FULL_CUBE | flags::COLLIDES | flags::TINT_GRASS,
            map_color: 0x7FB238,
            tint: 0x112233,
            model: String::new(),
            ..Default::default()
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
        let (mut d, mut r) = (FxHashSet::default(), Vec::new());
        const ODD: u32 = 9;
        let info = StateInfo {
            flags: flags::OPAQUE | flags::FULL_CUBE | flags::COLLIDES | flags::TINT_CUSTOM,
            map_color: 0x7FB238,
            tint: 0x112233,
            model: String::new(),
            ..Default::default()
        };
        w.apply(Update::StateDef(ODD, info), &mut d, &mut r);
        put(&mut w, IVec3::ZERO, &[(0, 0, 0, ODD)]);
        w.apply(Update::Tints(IVec3::ZERO, vec![(0, 0xFF0000)]), &mut d, &mut r);
        assert_eq!(w.tints[&IVec3::ZERO][&0], 0xFF0000);
        put(&mut w, IVec3::ZERO, &[(0, 0, 0, ODD)]);
        assert!(!w.tints.contains_key(&IVec3::ZERO), "a full resend drops stale tints");
    }

    #[test]
    fn per_index_tints_reach_the_right_quads() {
        let mut w = world();
        let (mut d, mut r) = (FxHashSet::default(), Vec::new());
        const MIXED: u32 = 9;
        let quad = |y: f32, k: u8| StateQuad {
            pos: [Vec3::new(0.0, y, 0.0), Vec3::new(1.0, y, 0.0), Vec3::new(1.0, y, 1.0), Vec3::new(0.0, y, 1.0)],
            uv: [[0.0; 2]; 4],
            color: [u32::MAX; 4],
            cull: None,
            face: Some(if y > 0.5 { Dir::Up } else { Dir::Down }),
            diffuse: false,
            opaque: true,
            tinted: true,
            tint_index: k,
            layer: None,
        };
        // Index 0 follows grass biomes, index 1 is Java-evaluated per cell — the
        // TINT_CUSTOM flag on index 0's slot must not swallow the grass grid.
        w.apply(Update::StateDef(MIXED, StateInfo {
            flags: flags::OPAQUE | flags::FULL_CUBE | flags::COLLIDES | flags::NORMAL_CUBE
                | flags::AMBIENT_OCCLUSION | flags::TINT_GRASS | flags::TINT_CUSTOM,
            tint_kinds: tint_kind::GRASS as u64 | (tint_kind::CUSTOM as u64) << 4,
            tint: 0x112233,
            quads: Arc::new(vec![quad(1.0, 0), quad(0.0, 1)]),
            ..Default::default()
        }), &mut d, &mut r);
        w.apply(Update::Biome(1, [0x00FF00, 0, 0], 0), &mut d, &mut r);
        w.apply(Update::ChunkBiomes(0, 0, Box::new([1u32; 256])), &mut d, &mut r);
        put(&mut w, IVec3::ZERO, &[(8, 8, 8, MIXED)]);
        let cell = index(8, 8, 8) as u16;
        w.apply(Update::Tints(IVec3::ZERO, vec![(cell | 1 << 12, 0x0000FF)]), &mut d, &mut r);
        let mesh = w.mesh(IVec3::ZERO);
        let top = mesh.all_vertices().into_iter().find(|v| v.pos[1] > 8.5).expect("index-0 quad");
        let bottom = mesh.all_vertices().into_iter().find(|v| v.pos[1] < 8.5).expect("index-1 quad");
        assert!(top.color[1] > 200 && top.color[0] < 40, "index 0 takes the biome grass grid");
        assert!(bottom.color[2] > 100 && bottom.color[1] < 40, "index 1 takes the Java record");
    }

    #[test]
    fn identical_light_and_block_resends_skip_neighbour_remeshes() {
        let mut w = World::default();
        let (mut dirty, mut removed) = (FxHashSet::default(), Vec::new());
        let pos = IVec3::new(3, 4, 5);
        w.apply(Update::Section(pos, Blocks::Uniform(1)), &mut dirty, &mut removed);
        w.apply(Update::Light(pos, Box::new([0x5A; 4096])), &mut dirty, &mut removed);
        assert_eq!(dirty.len(), 27);
        dirty.clear();
        w.apply(Update::Light(pos, Box::new([0x5A; 4096])), &mut dirty, &mut removed);
        assert!(dirty.is_empty(), "unchanged light marks nothing");
        w.apply(Update::Section(pos, Blocks::Uniform(1)), &mut dirty, &mut removed);
        assert_eq!(dirty.len(), 1, "unchanged blocks remesh only the section itself");
        dirty.clear();
        w.apply(Update::Light(pos, Box::new([0x00; 4096])), &mut dirty, &mut removed);
        w.apply(Update::Section(pos, Blocks::Uniform(2)), &mut dirty, &mut removed);
        assert_eq!(dirty.len(), 27, "real changes still reach the whole ±1 cube");
        // Interior relight: only the section itself.
        dirty.clear();
        let mut light = Box::new([0u8; 4096]);
        light[index(5, 5, 5) / 2] = 0x0F;
        w.apply(Update::Light(pos, light.clone()), &mut dirty, &mut removed);
        assert_eq!(dirty.iter().copied().collect::<Vec<_>>(), vec![pos]);
        // A sky nibble on the +X boundary layer also reaches the +X neighbour.
        dirty.clear();
        let cell = index(15, 5, 5);
        light[2048 + cell / 2] = if cell.is_multiple_of(2) { 0x0A } else { 0xA0 };
        w.apply(Update::Light(pos, light), &mut dirty, &mut removed);
        assert_eq!(dirty.len(), 2);
        assert!(dirty.contains(&pos) && dirty.contains(&(pos + IVec3::X)));
    }

    #[test]
    fn light_overrides_feed_flat_and_smooth_and_clear_on_resend() {
        let mut w = world();
        let (mut d, mut r) = (FxHashSet::default(), Vec::new());
        const LAMP: u32 = 9;
        w.apply(Update::StateDef(LAMP, StateInfo {
            flags: flags::OPAQUE | flags::FULL_CUBE | flags::COLLIDES | flags::LIGHT_CUSTOM,
            map_color: 0x707070,
            tint: u32::MAX,
            model: String::new(),
            ..Default::default()
        }), &mut d, &mut r);
        put(&mut w, IVec3::ZERO, &[(5, 5, 5, LAMP)]);
        let packed = |b: u32, s: u32| s << 20 | b << 4;
        let rec = [packed(15, 15), packed(1, 0), packed(2, 0), packed(3, 0), packed(4, 0), packed(5, 0), packed(6, 0)];
        w.apply(Update::LightOverrides(IVec3::ZERO, vec![(index(5, 5, 5) as u16, rec)]), &mut d, &mut r);
        // Forge flat lighting asks the rendered state's method at all seven positions.
        let lamp = w.state(LAMP).clone();
        let flat = w.flat_lights(&mut Neighbourhood::new(&w), IVec3::ZERO, IVec3::new(5, 5, 5), &lamp, 0);
        assert_eq!(flat[0], (15, 15));
        assert_eq!(flat[1], (1, 0));
        assert_eq!(flat[6], (6, 0));
        // The own answer feeds the 27-cell AO neighbourhood...
        assert_eq!(w.light_override(IVec3::ZERO, IVec3::new(5, 5, 5)), Some((15, 15)));
        // ...but a normal block's flat lighting ignores a custom neighbour's override.
        let stone = w.state(STONE).clone();
        let flat_stone = w.flat_lights(&mut Neighbourhood::new(&w), IVec3::ZERO, IVec3::new(5, 6, 5), &stone, 0);
        assert_eq!(flat_stone[1], (0, 15), "stored sky light, not the lamp's side record");
        // A full resend drops the records with the rest of the section state.
        put(&mut w, IVec3::ZERO, &[(5, 5, 5, LAMP)]);
        assert!(w.cell_lights.is_empty(), "a full resend drops stale light overrides");
    }

    #[test]
    fn cell_quads_replace_shared_def_geometry() {
        let mut w = world();
        let (mut d, mut r) = (FxHashSet::default(), Vec::new());
        const PIPE: u32 = 10;
        // The shared def carries the unlisted-property-free bake (what a pipe's
        // model produces without PROP_TILE); QUADS_CUSTOM marks the state's
        // geometry as position-dependent.
        w.apply(Update::StateDef(PIPE, StateInfo {
            flags: flags::COLLIDES | flags::QUADS_CUSTOM,
            tint: u32::MAX,
            quads: Arc::new(vec![StateQuad {
                pos: [Vec3::new(0.25, 0.375, 0.25), Vec3::new(0.75, 0.375, 0.25), Vec3::new(0.75, 0.375, 0.75), Vec3::new(0.25, 0.375, 0.75)],
                uv: [[0.0; 2]; 4],
                color: [u32::MAX; 4],
                cull: None,
                face: Some(Dir::Up),
                diffuse: true,
                opaque: true,
                tinted: false,
                tint_index: 0,
                layer: None,
            }]),
            ..Default::default()
        }), &mut d, &mut r);
        put(&mut w, IVec3::ZERO, &[(2, 2, 2, PIPE)]);
        assert!(w.mesh(IVec3::ZERO).vertices().iter().any(|v| v.pos[1] == 2.375), "def quads draw first");
        w.apply(Update::CellQuads(IVec3::ZERO, vec![(index(2, 2, 2) as u16, vec![StateQuad {
            pos: [Vec3::new(0.0, 0.875, 0.0), Vec3::new(1.0, 0.875, 0.0), Vec3::new(1.0, 0.875, 1.0), Vec3::new(0.0, 0.875, 1.0)],
            uv: [[0.0; 2]; 4],
            color: [u32::MAX; 4],
            cull: None,
            face: Some(Dir::Up),
            diffuse: true,
            opaque: true,
            tinted: false,
            tint_index: 0,
            layer: None,
        }])]), &mut d, &mut r);
        assert!(d.contains(&IVec3::ZERO), "cell quads remesh the section");
        let mesh = w.mesh(IVec3::ZERO);
        assert!(mesh.vertices().iter().any(|v| v.pos[1] == 2.875), "cell quads draw");
        assert!(!mesh.vertices().iter().any(|v| v.pos[1] == 2.375), "def quads are replaced, not added");
        // A full resend carries its own records — stale cell data is dropped.
        put(&mut w, IVec3::ZERO, &[(2, 2, 2, PIPE)]);
        assert!(!w.cell_quads.contains_key(&IVec3::ZERO));
        assert!(w.mesh(IVec3::ZERO).vertices().iter().any(|v| v.pos[1] == 2.375), "resend falls back to the def");
    }

    #[test]
    fn faces_take_the_light_of_the_cell_they_face() {
        let mut w = world();
        put(&mut w, IVec3::ZERO, &[(5, 5, 5, STONE)]);
        let mut light = Box::new([0u8; 4096]);
        // Sky light 15 above the block (5, 6, 5), everything else dark.
        let above = index(5, 6, 5);
        light[2048 + above / 2] = 15 << ((above & 1) * 4);
        w.apply(Update::Light(IVec3::ZERO, light), &mut FxHashSet::default(), &mut Vec::new());
        let mesh = w.mesh(IVec3::ZERO);
        let top = mesh.vertices().iter().find(|v| v.pos[1] == 6.0).unwrap();
        let side = mesh.vertices().iter().find(|v| v.pos[0] == 6.0).unwrap();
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
            .vertices()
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
    fn ambient_occlusion_toggle_remeshes_sections() {
        let mut w = world();
        let (mut d, mut r) = (FxHashSet::default(), Vec::new());
        put(&mut w, IVec3::ZERO, &[(5, 5, 5, STONE), (6, 6, 5, STONE)]);
        let crease = |w: &mut World| {
            let mesh = w.mesh(IVec3::ZERO);
            let top: Vec<&Vertex> = mesh
                .vertices()
                .as_chunks::<4>()
                .0
                .iter()
                .find(|q| q.iter().all(|v| v.pos[1] == 6.0 && (5.0..=6.0).contains(&v.pos[0])))
                .unwrap()
                .iter()
                .collect();
            let east = top.iter().filter(|v| v.pos[0] == 6.0).map(|v| v.color[0]).max().unwrap();
            let west = top.iter().filter(|v| v.pos[0] == 5.0).map(|v| v.color[0]).min().unwrap();
            (east, west)
        };
        let (east, west) = crease(&mut w);
        assert!(east < west, "AO on: crease corners darker {east} < {west}");

        // Off dirties everything; same geometry, now flat-lit corners agree.
        d.clear();
        w.apply(Update::AmbientOcclusion(false), &mut d, &mut r);
        assert!(d.contains(&IVec3::ZERO), "AO off must dirty the loaded section");
        let (east, west) = crease(&mut w);
        assert_eq!(east, west, "AO off: identical corners {east} == {west}");

        d.clear();
        w.apply(Update::AmbientOcclusion(false), &mut d, &mut r);
        assert!(d.is_empty(), "repeating the same setting must not dirty anything");

        w.apply(Update::AmbientOcclusion(true), &mut d, &mut r);
        assert!(d.contains(&IVec3::ZERO), "AO back on dirties again");
        let (east, west) = crease(&mut w);
        assert!(east < west, "AO restored: crease returns");
    }

    #[test]
    fn terrain_sampler_updates_do_not_dirty_or_survive_reset() {
        let mut w = world();
        let (mut d, mut r) = (FxHashSet::default(), Vec::new());
        put(&mut w, IVec3::ZERO, &[(0, 0, 0, STONE)]);
        let state = crate::terrain_sampling::SamplerState { min_filter: 9986, ..crate::terrain_sampling::SamplerState::BASE };
        d.clear();
        w.apply(Update::TerrainSampler(1, state), &mut d, &mut r);
        assert!(d.is_empty(), "sampler state never remeshes");
        assert_eq!(w.terrain_samplers()[1], Some(state));
        w.apply(Update::Reset, &mut d, &mut r);
        assert_eq!(w.terrain_samplers(), [None; 4], "reset clears captures back to defaults");
    }

    #[test]
    fn translucent_layer_quads_go_to_their_own_list() {
        let mut w = world();
        let (mut d, mut r) = (FxHashSet::default(), Vec::new());
        const STAINED: u32 = 10;
        let info = StateInfo { flags: flags::FULL_CUBE | flags::COLLIDES | flags::SELF_CULL | (3 << flags::LAYER_SHIFT), map_color: 0x9933CC, tint: u32::MAX, model: String::new(), ..Default::default() };
        w.apply(Update::StateDef(STAINED, info), &mut d, &mut r);
        put(&mut w, IVec3::ZERO, &[(1, 1, 1, STAINED), (5, 5, 5, STONE)]);
        let mesh = w.mesh(IVec3::ZERO);
        assert_eq!((mesh.translucent.len(), mesh.vertices().len()), (24, 24), "one cube each");
        assert!(mesh.translucent.iter().all(|v| v.color[3] == TRANSLUCENT_LAYER));
    }

    #[test]
    fn a_still_water_block_draws_one_upward_surface() {
        let mut w = world();
        let (mut d, mut r) = (FxHashSet::default(), Vec::new());
        const SOURCE: u32 = 11;
        let info = StateInfo {
            flags: flags::LIQUID | flags::LIGHT_PASSES | (3 << flags::LAYER_SHIFT),
            map_color: 0x4040FF,
            tint: u32::MAX,
            model: "fluid:minecraft:blocks/water_still".into(),
            ..Default::default()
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
        let mut dirty = FxHashSet::default();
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
        let top = w.mesh(IVec3::ZERO).vertices().iter().find(|v| v.pos[1] == 1.0 && v.color[0] == 0x70).copied();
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
        let mut dirty = FxHashSet::default();
        w.apply(Update::SetBlock(IVec3::new(-1, 20, 31), STONE), &mut dirty, &mut Vec::new());
        // Block (-1, 20, 31) is in section (-1, 1, 1) at local (15, 4, 15) —
        // an edge cell: it also reaches the (+X,+Z) diagonal whose vertex AO
        // reads one cell in.
        let expected: FxHashSet<IVec3> = FxHashSet::from_iter([
            IVec3::new(-1, 1, 1), IVec3::new(0, 1, 1), IVec3::new(-1, 1, 2), IVec3::new(0, 1, 2),
        ]);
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
        w.apply(Update::UnloadChunk(2, 3), &mut FxHashSet::default(), &mut removed);
        assert_eq!(removed.len(), 2);
        assert!(w.contains(IVec3::new(9, 0, 9)));
        w.apply(Update::Reset, &mut FxHashSet::default(), &mut removed);
        assert_eq!(w.stats().1, 0);
        assert_eq!(*w.state(STONE), StateInfo::default());
    }
}
