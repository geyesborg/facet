//! Wire format of the Java → Rust world feed (v2).
//!
//! Java appends records to one off-heap buffer and hands it over with a single
//! `rv_submit` call per tick; the FFI call only copies the bytes, decoding happens here on
//! the render thread. Everything is little-endian, packed, no alignment. Strings are
//! `u32 length` + UTF-8 bytes.
//!
//! | tag | record | payload |
//! |-----|--------|---------|
//! | 1 | palette section | `i32 cx, cy, cz; u32 bits; u32 n; u32 palette[n]; u32 m; u64 longs[m]` |
//! | 2 | direct section | `i32 cx, cy, cz; u32 ids[4096]` |
//! | 3 | clear section | `i32 cx, cy, cz` |
//! | 4 | unload chunk | `i32 cx, cz` |
//! | 5 | reset world | — |
//! | 6 | uniform section | `i32 cx, cy, cz; u32 id` |
//! | 7 | state definition | `u32 id; u32 flags; u32 map_color; u32 tint; string model` |
//! | 8 | set block | `i32 x, y, z` (block coordinates); `u32 id` |
//! | 9 | asset roots | `u32 n; string path[n]`, highest priority first |
//! | 11 | biome | `u32 id; u32 grass, foliage, water` (`0xRRGGBB`); `u32 flags` (1 = swamp grass noise), defined before first use |
//! | 12 | chunk biomes | `i32 cx, cz; u32 ids[256]` (`z * 16 + x`) |
//! | 10 | overrides | `i32 cx, cy, cz; u32 n; (u32 cell, u32 id)[n]` — cells whose drawn (actual) state differs from the stored one |
//!
//! Block values everywhere are **state ids**: Java numbers block states densely per world
//! (1, 2, 3, ... in order of first use; 0 means nothing) and defines each id with a state
//! definition record before the first record that uses it. A reset forgets all ids.
//!
//! A palette section is the game's own storage, sent as-is: `longs` is the `BitArray`
//! backing array, each entry indexes `palette`. Block order is `(y * 16 + z) * 16 + x`, the
//! same as `BlockStateContainer.getIndex`. Two `BitArray` layouts exist and are told apart
//! by the long count:
//! - vanilla 1.12: entries may straddle two longs (`ceil(4096 * bits / 64)` longs);
//! - 1.16+, and Cleanroom with wide IDs: entries never straddle, `64 / bits` per long
//!   (`ceil(4096 / (64 / bits))` longs).
//!
//! They're identical when `bits` divides 64. Uniform sections are Cleanroom wide IDs'
//! zero-bit containers (one state, no storage).

use glam::IVec3;

use crate::Update;
use crate::world::{Blocks, SECTION_VOLUME, StateInfo};

pub const TAG_PALETTE_SECTION: u32 = 1;
pub const TAG_DIRECT_SECTION: u32 = 2;
pub const TAG_CLEAR_SECTION: u32 = 3;
pub const TAG_UNLOAD_CHUNK: u32 = 4;
pub const TAG_RESET: u32 = 5;
pub const TAG_UNIFORM_SECTION: u32 = 6;
pub const TAG_STATE_DEF: u32 = 7;
pub const TAG_SET_BLOCK: u32 = 8;
pub const TAG_ASSET_ROOTS: u32 = 9;
pub const TAG_OVERRIDES: u32 = 10;
pub const TAG_BIOME: u32 = 11;
pub const TAG_CHUNK_BIOMES: u32 = 12;
/// `i32 cx, cy, cz; u32 n; (u32 cell, u32 rgb)[n]`: real colours for `TINT_CUSTOM` states.
pub const TAG_TINTS: u32 = 13;
/// `i32 cx, cz; u32 n; (u32 column, u32 grass, u32 foliage)[n]`: real colours of position-dependent biomes.
pub const TAG_COLUMN_COLORS: u32 = 14;
/// `i32 cx, cy, cz; u32 has_sky; u8 block[2048]; u8 sky[2048]` (the game's nibble arrays).
pub const TAG_SECTION_LIGHT: u32 = 15;
/// Diagnostic: `i32 x, y, z`; the render thread logs its light matrix for that block.
pub const TAG_PROBE: u32 = 16;
pub const TAG_GL_LIST: u32 = 17;
pub const TAG_FRAME: u32 = 18;
pub const TAG_LIST_CALL: u32 = 19;

/// Upper bound on state ids, so a corrupt record can't make the state table huge.
pub const MAX_STATE_ID: u32 = 1 << 24;
const MAX_STRING: usize = 1 << 16;

#[derive(Clone, Copy, Debug, PartialEq)]
enum Layout {
    /// Vanilla 1.12: entries may straddle two longs.
    Straddling,
    /// 1.16+ / Cleanroom wide IDs: `64 / bits` entries per long, high bits unused.
    Padded,
}

fn straddling_longs(bits: usize) -> usize {
    (SECTION_VOLUME * bits).div_ceil(64)
}

fn padded_longs(bits: usize) -> usize {
    SECTION_VOLUME.div_ceil(64 / bits)
}

struct Reader<'a> {
    bytes: &'a [u8],
    at: usize,
}

impl<'a> Reader<'a> {
    fn take(&mut self, n: usize) -> Result<&'a [u8], String> {
        let end = self.at.checked_add(n).filter(|&end| end <= self.bytes.len());
        let end = end.ok_or_else(|| format!("truncated record at byte {} (need {n} more)", self.at))?;
        let slice = &self.bytes[self.at..end];
        self.at = end;
        Ok(slice)
    }

    fn u32(&mut self) -> Result<u32, String> {
        Ok(u32::from_le_bytes(*self.take(4)?.as_chunks::<4>().0.first().ok_or("short read")?))
    }

    fn i32(&mut self) -> Result<i32, String> {
        Ok(self.u32()? as i32)
    }

    fn pos(&mut self) -> Result<IVec3, String> {
        Ok(IVec3::new(self.i32()?, self.i32()?, self.i32()?))
    }

    fn id(&mut self) -> Result<u32, String> {
        let id = self.u32()?;
        if id >= MAX_STATE_ID {
            return Err(format!("state id {id} out of range"));
        }
        Ok(id)
    }

    fn string(&mut self) -> Result<String, String> {
        let len = self.u32()? as usize;
        if len > MAX_STRING {
            return Err(format!("string of {len} bytes"));
        }
        String::from_utf8(self.take(len)?.to_vec()).map_err(|e| format!("bad UTF-8: {e}"))
    }

    fn u32s(&mut self, n: usize) -> Result<impl Iterator<Item = u32> + 'a, String> {
        let bytes = self.take(n.checked_mul(4).ok_or("length overflow")?)?;
        Ok(bytes.as_chunks::<4>().0.iter().map(|c| u32::from_le_bytes(*c)))
    }

    fn u64s(&mut self, n: usize) -> Result<impl Iterator<Item = u64> + 'a, String> {
        let bytes = self.take(n.checked_mul(8).ok_or("length overflow")?)?;
        Ok(bytes.as_chunks::<8>().0.iter().map(|c| u64::from_le_bytes(*c)))
    }
}

/// Decodes one submitted batch into ordered updates.
pub fn decode(bytes: &[u8]) -> Result<Vec<Update>, String> {
    let mut r = Reader { bytes, at: 0 };
    let mut updates = Vec::new();
    while r.at < bytes.len() {
        let update = match r.u32()? {
            TAG_PALETTE_SECTION => palette_section(&mut r)?,
            TAG_UNIFORM_SECTION => Update::Section(r.pos()?, Blocks::Uniform(r.id()?)),
            TAG_DIRECT_SECTION => {
                let pos = r.pos()?;
                let ids: Vec<u32> = r.u32s(SECTION_VOLUME)?.collect();
                if ids.iter().any(|&id| id >= MAX_STATE_ID) {
                    return Err(format!("section {pos}: state id out of range"));
                }
                Update::Section(pos, Blocks::from_ids(&ids))
            }
            TAG_CLEAR_SECTION => Update::Section(r.pos()?, Blocks::Uniform(0)),
            TAG_UNLOAD_CHUNK => Update::UnloadChunk(r.i32()?, r.i32()?),
            TAG_RESET => Update::Reset,
            TAG_STATE_DEF => {
                let id = r.id()?;
                let info = StateInfo {
                    flags: r.u32()?,
                    map_color: r.u32()?,
                    tint: r.u32()?,
                    model: r.string()?,
                };
                Update::StateDef(id, info)
            }
            TAG_SET_BLOCK => Update::SetBlock(r.pos()?, r.id()?),
            TAG_ASSET_ROOTS => {
                let n = r.u32()? as usize;
                if n > 4096 {
                    return Err(format!("{n} asset roots"));
                }
                Update::AssetRoots((0..n).map(|_| r.string()).collect::<Result<_, _>>()?)
            }
            TAG_PROBE => Update::Probe(r.pos()?),
            TAG_FRAME => Update::FrameBegin(r.u32()?),
            TAG_GL_LIST => {
                let (id, mode, vertices, stride, n) = (r.u32()?, r.u32()?, r.u32()?, r.u32()?, r.u32()? as usize);
                let mut elements = Vec::with_capacity(n);
                for _ in 0..n {
                    elements.push(crate::GlElement { usage: r.u32()?, ty: r.u32()?, count: r.u32()?, offset: r.u32()? });
                }
                let len = r.u32()? as usize;
                let bytes = r.take(len)?.to_vec();
                Update::GlList(crate::GlList { id, mode, vertices, stride, elements, bytes })
            }
            TAG_LIST_CALL => {
                let (list, texture) = (r.u32()?, r.u32()?);
                let mut f = r.u32s(22)?.map(f32::from_bits);
                let modelview: [f32; 16] = std::array::from_fn(|_| f.next().unwrap_or(0.0));
                let color: [f32; 4] = std::array::from_fn(|_| f.next().unwrap_or(1.0));
                let lightmap: [f32; 2] = std::array::from_fn(|_| f.next().unwrap_or(0.0));
                Update::ListCall(crate::ListCall { list, texture, modelview, color, lightmap })
            }
            TAG_SECTION_LIGHT => {
                let pos = r.pos()?;
                let _has_sky = r.u32()?;
                let mut light = Box::new([0u8; 4096]);
                light.copy_from_slice(r.take(4096)?);
                Update::Light(pos, light)
            }
            TAG_COLUMN_COLORS => {
                let (cx, cz) = (r.i32()?, r.i32()?);
                let n = r.u32()? as usize;
                if n > 256 {
                    return Err(format!("chunk {cx},{cz}: {n} column colours"));
                }
                let raw: Vec<u32> = r.u32s(n * 3)?.collect();
                let mut cols = Vec::with_capacity(n);
                for &[col, grass, foliage] in raw.as_chunks::<3>().0 {
                    if col >= 256 {
                        return Err(format!("chunk {cx},{cz}: bad column {col}"));
                    }
                    cols.push((col as u8, [grass & 0xFF_FFFF, foliage & 0xFF_FFFF]));
                }
                Update::ColumnColors(cx, cz, cols)
            }
            TAG_TINTS => {
                let pos = r.pos()?;
                let n = r.u32()? as usize;
                if n > SECTION_VOLUME {
                    return Err(format!("section {pos}: {n} tints"));
                }
                let raw: Vec<u32> = r.u32s(n * 2)?.collect();
                let mut cells = Vec::with_capacity(n);
                for &[cell, rgb] in raw.as_chunks::<2>().0 {
                    if cell as usize >= SECTION_VOLUME {
                        return Err(format!("section {pos}: bad tint cell {cell}"));
                    }
                    cells.push((cell as u16, rgb & 0xFF_FFFF));
                }
                Update::Tints(pos, cells)
            }
            TAG_OVERRIDES => {
                let pos = r.pos()?;
                let n = r.u32()? as usize;
                if n > SECTION_VOLUME {
                    return Err(format!("section {pos}: {n} overrides"));
                }
                let raw: Vec<u32> = r.u32s(n * 2)?.collect();
                let mut cells = Vec::with_capacity(n);
                for &[cell, id] in raw.as_chunks::<2>().0 {
                    let cell = cell as usize;
                    if cell >= SECTION_VOLUME || id >= MAX_STATE_ID {
                        return Err(format!("section {pos}: bad override {cell} -> {id}"));
                    }
                    cells.push((cell as u16, id));
                }
                Update::Overrides(pos, cells)
            }
            TAG_BIOME => {
                let id = r.u32()?;
                let colors = [r.u32()? & 0xFF_FFFF, r.u32()? & 0xFF_FFFF, r.u32()? & 0xFF_FFFF];
                Update::Biome(id, colors, r.u32()?)
            }
            TAG_CHUNK_BIOMES => {
                let (cx, cz) = (r.i32()?, r.i32()?);
                let mut ids = Box::new([0u32; 256]);
                for (dst, src) in ids.iter_mut().zip(r.u32s(256)?) {
                    *dst = src;
                }
                Update::ChunkBiomes(cx, cz, ids)
            }
            tag => return Err(format!("unknown record tag {tag} at byte {}", r.at - 4)),
        };
        updates.push(update);
    }
    Ok(updates)
}

fn palette_section(r: &mut Reader) -> Result<Update, String> {
    let pos = r.pos()?;
    let bits = r.u32()?;
    if !(1..=32).contains(&bits) {
        return Err(format!("section {pos}: bad bits per entry {bits}"));
    }
    let palette_len = r.u32()? as usize;
    if palette_len > SECTION_VOLUME {
        return Err(format!("section {pos}: palette of {palette_len} entries"));
    }
    let palette: Vec<u32> = r.u32s(palette_len)?.collect();
    if palette.iter().any(|&id| id >= MAX_STATE_ID) {
        return Err(format!("section {pos}: state id out of range"));
    }
    let long_count = r.u32()? as usize;
    let width = bits as usize;
    let layout = if long_count == padded_longs(width) {
        Layout::Padded
    } else if long_count == straddling_longs(width) {
        Layout::Straddling
    } else {
        return Err(format!(
            "section {pos}: {long_count} longs fit neither layout for {bits} bits ({} or {})",
            straddling_longs(width),
            padded_longs(width)
        ));
    };
    let longs: Vec<u64> = r.u64s(long_count)?.collect();
    Ok(Update::Section(pos, Blocks::from_palette(palette, |i| bit_array_get(&longs, width, layout, i))))
}

/// `BitArray.getAt` for either layout.
fn bit_array_get(longs: &[u64], bits: usize, layout: Layout, i: usize) -> usize {
    let mask = (1u64 << bits) - 1;
    let raw = match layout {
        Layout::Padded => {
            let per_long = 64 / bits;
            longs[i / per_long] >> (i % per_long * bits)
        }
        Layout::Straddling => {
            let bit = i * bits;
            let (start, end, offset) = (bit / 64, ((i + 1) * bits - 1) / 64, bit % 64);
            if start == end {
                longs[start] >> offset
            } else {
                longs[start] >> offset | longs[end] << (64 - offset)
            }
        }
    };
    (raw & mask) as usize
}

#[cfg(test)]
mod tests {
    use super::*;

    /// Port of Minecraft 1.12 `BitArray.setAt`, to produce real-world encodings.
    fn mc_bit_array(values: &[u32], bits: usize) -> Vec<u64> {
        let mut longs = vec![0u64; (values.len() * bits).div_ceil(64)];
        let mask = (1u64 << bits) - 1;
        for (index, &value) in values.iter().enumerate() {
            let i = index * bits;
            let (j, k, l) = (i / 64, ((index + 1) * bits - 1) / 64, i % 64);
            let value = u64::from(value) & mask;
            longs[j] = longs[j] & !(mask << l) | value << l;
            if j != k {
                let i1 = 64 - l;
                let j1 = bits - i1;
                longs[k] = longs[k] >> j1 << j1 | value >> i1;
            }
        }
        longs
    }

    /// Port of the Cleanroom wide-IDs / 1.16+ `BitArray.setAt` (no straddling).
    fn padded_bit_array(values: &[u32], bits: usize) -> Vec<u64> {
        let per_long = 64 / bits;
        let mut longs = vec![0u64; values.len().div_ceil(per_long)];
        let mask = (1u64 << bits) - 1;
        for (index, &value) in values.iter().enumerate() {
            let (cell, shift) = (index / per_long, index % per_long * bits);
            longs[cell] = longs[cell] & !(mask << shift) | (u64::from(value) & mask) << shift;
        }
        longs
    }

    #[derive(Default)]
    struct Out(Vec<u8>);

    impl Out {
        fn u32s(mut self, values: &[u32]) -> Self {
            values.iter().for_each(|v| self.0.extend_from_slice(&v.to_le_bytes()));
            self
        }

        fn string(mut self, s: &str) -> Self {
            self = self.u32s(&[s.len() as u32]);
            self.0.extend_from_slice(s.as_bytes());
            self
        }
    }

    fn palette_record(pos: IVec3, bits: u32, palette: &[u32], longs: &[u64]) -> Vec<u8> {
        let mut out = Out::default()
            .u32s(&[TAG_PALETTE_SECTION, pos.x as u32, pos.y as u32, pos.z as u32, bits, palette.len() as u32])
            .u32s(palette)
            .u32s(&[longs.len() as u32])
            .0;
        longs.iter().for_each(|l| out.extend_from_slice(&l.to_le_bytes()));
        out
    }

    fn only_section(updates: Vec<Update>) -> (IVec3, Blocks) {
        match updates.into_iter().next() {
            Some(Update::Section(pos, blocks)) => (pos, blocks),
            _ => panic!("expected one section"),
        }
    }

    fn check_roundtrip(encode: fn(&[u32], usize) -> Vec<u64>, widths: &[u32]) {
        for &bits in widths {
            let palette: Vec<u32> = (0..(1u32 << bits).min(300)).map(|i| 100 + i).collect();
            let indices: Vec<u32> = (0..SECTION_VOLUME as u32).map(|i| (i * 7 + i / 13) % palette.len() as u32).collect();
            let bytes = palette_record(IVec3::new(-3, 4, 1_000_000), bits, &palette, &encode(&indices, bits as usize));
            let (pos, blocks) = only_section(decode(&bytes).unwrap());
            assert_eq!(pos, IVec3::new(-3, 4, 1_000_000));
            for (i, &index) in indices.iter().enumerate() {
                assert_eq!(blocks.get(i), palette[index as usize], "bits {bits}, block {i}");
            }
        }
    }

    #[test]
    fn straddling_layout_roundtrips_for_every_bit_width() {
        // 5, 6, 7, 9, 13 bits make entries straddle longs; 4 and 8 don't.
        check_roundtrip(mc_bit_array, &[4, 5, 6, 7, 8, 9, 13]);
    }

    #[test]
    fn padded_layout_roundtrips_for_every_bit_width() {
        check_roundtrip(padded_bit_array, &[4, 5, 6, 7, 8, 9, 13, 21]);
    }

    #[test]
    fn layouts_only_share_a_long_count_when_they_are_identical() {
        for bits in 1..=32usize {
            let same_count = straddling_longs(bits) == padded_longs(bits);
            assert_eq!(same_count, 64 % bits == 0, "bits {bits}");
        }
    }

    #[test]
    fn indices_past_the_palette_decode_as_nothing() {
        let mut indices = vec![3u32; SECTION_VOLUME];
        indices[0] = 1;
        let bytes = palette_record(IVec3::ZERO, 4, &[11, 12], &mc_bit_array(&indices, 4));
        let (_, blocks) = only_section(decode(&bytes).unwrap());
        assert_eq!(blocks.get(0), 12);
        assert!((1..SECTION_VOLUME).all(|i| blocks.get(i) == 0));
    }

    #[test]
    fn records_decode_in_order() {
        let bytes = Out::default()
            .u32s(&[TAG_STATE_DEF, 7, 0b1100, 0x707070, u32::MAX])
            .string("minecraft:stone#normal")
            .u32s(&[TAG_ASSET_ROOTS, 2])
            .string("C:/packs/faithful.zip")
            .string("C:/libraries/minecraft-1.12.2-client.jar")
            .u32s(&[TAG_UNIFORM_SECTION, 1, 2, 3, 7, TAG_CLEAR_SECTION, 4, 5, 6])
            .u32s(&[TAG_SET_BLOCK, (-17i32) as u32, 64, 3, 7, TAG_UNLOAD_CHUNK, (-5i32) as u32, 6, TAG_RESET])
            .u32s(&[TAG_OVERRIDES, 1, 2, 3, 2, 10, 7, 4095, 8])
            .0;
        let updates = decode(&bytes).unwrap();
        assert!(matches!(&updates[0], Update::StateDef(7, info)
            if info.flags == 0b1100 && info.map_color == 0x707070 && info.model == "minecraft:stone#normal"));
        assert!(matches!(&updates[1], Update::AssetRoots(r) if r.len() == 2 && r[0].ends_with("faithful.zip")));
        assert!(matches!(updates[2], Update::Section(p, Blocks::Uniform(7)) if p == IVec3::new(1, 2, 3)));
        assert!(matches!(updates[3], Update::Section(p, Blocks::Uniform(0)) if p == IVec3::new(4, 5, 6)));
        assert!(matches!(updates[4], Update::SetBlock(p, 7) if p == IVec3::new(-17, 64, 3)));
        assert!(matches!(updates[5], Update::UnloadChunk(-5, 6)));
        assert!(matches!(updates[6], Update::Reset));
        assert!(matches!(&updates[7], Update::Overrides(p, c) if *p == IVec3::new(1, 2, 3) && c == &[(10, 7), (4095, 8)]));
        assert!(decode(&Out::default().u32s(&[TAG_OVERRIDES, 0, 0, 0, 1, 4096, 7]).0).is_err());
        let mut biomes = Out::default().u32s(&[TAG_BIOME, 4, 0xFF7FB238, 0x48B518, 0x3F76E4, 1, TAG_CHUNK_BIOMES, 1, (-2i32) as u32]);
        biomes = biomes.u32s(&[4; 256]);
        let updates = decode(&biomes.0).unwrap();
        assert!(matches!(updates[0], Update::Biome(4, [0x7FB238, 0x48B518, 0x3F76E4], 1)));
        assert!(matches!(&updates[1], Update::ChunkBiomes(1, -2, ids) if ids[255] == 4));
    }

    #[test]
    fn direct_sections_are_compressed() {
        let ids: Vec<u32> = (0..SECTION_VOLUME as u32).map(|i| 1 + i % 3).collect();
        let bytes = Out::default().u32s(&[TAG_DIRECT_SECTION, 7, 0, 8]).u32s(&ids).0;
        let (pos, blocks) = only_section(decode(&bytes).unwrap());
        assert_eq!(pos, IVec3::new(7, 0, 8));
        assert!(matches!(&blocks, Blocks::Small { palette, .. } if palette.len() == 3));
        assert_eq!((blocks.get(0), blocks.get(4095)), (1, ids[4095]));
    }

    #[test]
    fn malformed_input_is_an_error_not_a_panic() {
        assert!(decode(&[1, 0, 0]).is_err());
        assert!(decode(&99u32.to_le_bytes()).is_err());
        let mut bad_bits = palette_record(IVec3::ZERO, 4, &[1], &[0; 256]);
        bad_bits[16..20].copy_from_slice(&40u32.to_le_bytes());
        assert!(decode(&bad_bits).is_err());
        assert!(decode(&palette_record(IVec3::ZERO, 4, &[1], &[0; 10])).is_err());
        assert!(decode(&Out::default().u32s(&[TAG_UNIFORM_SECTION, 0, 0, 0, MAX_STATE_ID]).0).is_err());
        assert!(decode(&Out::default().u32s(&[TAG_STATE_DEF, 1, 0, 0, 0, 999_999]).0).is_err());
        assert!(decode(&Out::default().u32s(&[TAG_STATE_DEF, 1, 0, 0, 0, 2, 0xFFFF_FFFF]).0).is_err());
    }
}
