//! Wire format of the Java → Rust world feed.
//!
//! Java appends records to one off-heap buffer and hands it over with a single
//! `rv_submit` call per tick; the FFI call only copies the bytes, decoding happens here on
//! the render thread. Everything is little-endian, packed, no alignment.
//!
//! | tag | record | payload |
//! |-----|--------|---------|
//! | 1 | palette section | `i32 cx, cy, cz; u32 bits; u32 n; u32 palette[n]; u32 m; u64 longs[m]` |
//! | 2 | direct section | `i32 cx, cy, cz; u32 blocks[4096]` |
//! | 3 | clear section | `i32 cx, cy, cz` |
//! | 4 | unload chunk | `i32 cx, cz` |
//! | 5 | reset world | — |
//! | 6 | uniform section | `i32 cx, cy, cz; u32 block` |
//!
//! A palette section is the game's own storage, sent as-is: `longs` is the `BitArray`
//! backing array, each entry indexes `palette`, whose values are packed blocks (see
//! `world.rs`). Block order is `(y * 16 + z) * 16 + x`, the same as
//! `BlockStateContainer.getIndex`. Two `BitArray` layouts exist and are told apart by the
//! long count:
//! - vanilla 1.12: entries may straddle two longs (`ceil(4096 * bits / 64)` longs);
//! - 1.16+, and Cleanroom with wide IDs: entries never straddle, `64 / bits` per long
//!   (`ceil(4096 / (64 / bits))` longs).
//!
//! They're identical when `bits` divides 64. Uniform sections are Cleanroom wide IDs'
//! zero-bit containers (one state, no storage).

use glam::IVec3;

use crate::Update;
use crate::world::SECTION_VOLUME;

pub const TAG_PALETTE_SECTION: u32 = 1;
pub const TAG_DIRECT_SECTION: u32 = 2;
pub const TAG_CLEAR_SECTION: u32 = 3;
pub const TAG_UNLOAD_CHUNK: u32 = 4;
pub const TAG_RESET: u32 = 5;
pub const TAG_UNIFORM_SECTION: u32 = 6;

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

    fn section_pos(&mut self) -> Result<IVec3, String> {
        Ok(IVec3::new(self.i32()?, self.i32()?, self.i32()?))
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
            TAG_PALETTE_SECTION => {
                let pos = r.section_pos()?;
                let bits = r.u32()?;
                if !(1..=32).contains(&bits) {
                    return Err(format!("section {pos}: bad bits per entry {bits}"));
                }
                let palette_len = r.u32()? as usize;
                if palette_len > SECTION_VOLUME {
                    return Err(format!("section {pos}: palette of {palette_len} entries"));
                }
                let palette: Vec<u32> = r.u32s(palette_len)?.collect();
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
                Update::Section(pos, unpack(&longs, bits, &palette, layout))
            }
            TAG_UNIFORM_SECTION => {
                let pos = r.section_pos()?;
                let block = r.u32()?;
                if block == 0 {
                    Update::ClearSection(pos)
                } else {
                    Update::Section(pos, Box::new([block; SECTION_VOLUME]))
                }
            }
            TAG_DIRECT_SECTION => {
                let pos = r.section_pos()?;
                let mut blocks = Box::new([0u32; SECTION_VOLUME]);
                for (dst, src) in blocks.iter_mut().zip(r.u32s(SECTION_VOLUME)?) {
                    *dst = src;
                }
                Update::Section(pos, blocks)
            }
            TAG_CLEAR_SECTION => Update::ClearSection(r.section_pos()?),
            TAG_UNLOAD_CHUNK => Update::UnloadChunk(r.i32()?, r.i32()?),
            TAG_RESET => Update::Reset,
            tag => return Err(format!("unknown record tag {tag} at byte {}", r.at - 4)),
        };
        updates.push(update);
    }
    Ok(updates)
}

/// Expands a `BitArray` through its palette. Mirrors `BitArray.getAt` for either layout;
/// out-of-range palette indices decode as "nothing".
fn unpack(longs: &[u64], bits: u32, palette: &[u32], layout: Layout) -> Box<[u32; SECTION_VOLUME]> {
    let bits = bits as usize;
    let mask = (1u64 << bits) - 1;
    let per_long = 64 / bits;
    let mut blocks = Box::new([0u32; SECTION_VOLUME]);
    for (i, block) in blocks.iter_mut().enumerate() {
        let raw = match layout {
            Layout::Padded => longs[i / per_long] >> (i % per_long * bits),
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
        *block = palette.get((raw & mask) as usize).copied().unwrap_or(0);
    }
    blocks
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

    fn palette_record(pos: IVec3, bits: u32, palette: &[u32], longs: &[u64]) -> Vec<u8> {
        let mut out = Vec::new();
        for v in [TAG_PALETTE_SECTION, pos.x as u32, pos.y as u32, pos.z as u32, bits, palette.len() as u32] {
            out.extend_from_slice(&v.to_le_bytes());
        }
        palette.iter().for_each(|p| out.extend_from_slice(&p.to_le_bytes()));
        out.extend_from_slice(&(longs.len() as u32).to_le_bytes());
        longs.iter().for_each(|l| out.extend_from_slice(&l.to_le_bytes()));
        out
    }

    fn only_section(updates: Vec<Update>) -> (IVec3, Box<[u32; SECTION_VOLUME]>) {
        match updates.into_iter().next() {
            Some(Update::Section(pos, blocks)) => (pos, blocks),
            _ => panic!("expected one section"),
        }
    }

    #[test]
    fn palette_sections_roundtrip_for_every_bit_width() {
        // 5, 6, 7, 9, 13 bits make entries straddle longs; 4 and 8 don't.
        for bits in [4u32, 5, 6, 7, 8, 9, 13] {
            let palette: Vec<u32> = (0..(1u32 << bits).min(300)).map(|i| 0x0100_0000 | i).collect();
            let indices: Vec<u32> = (0..SECTION_VOLUME as u32).map(|i| (i * 7 + i / 13) % palette.len() as u32).collect();
            let bytes = palette_record(IVec3::new(-3, 4, 1_000_000), bits, &palette, &mc_bit_array(&indices, bits as usize));
            let (pos, blocks) = only_section(decode(&bytes).unwrap());
            assert_eq!(pos, IVec3::new(-3, 4, 1_000_000));
            for (i, &index) in indices.iter().enumerate() {
                assert_eq!(blocks[i], palette[index as usize], "bits {bits}, block {i}");
            }
        }
    }

    #[test]
    fn padded_layout_roundtrips_for_every_bit_width() {
        for bits in [4u32, 5, 6, 7, 8, 9, 13, 21] {
            let palette: Vec<u32> = (0..(1u32 << bits).min(300)).map(|i| 0x0100_0000 | i).collect();
            let indices: Vec<u32> = (0..SECTION_VOLUME as u32).map(|i| (i * 11 + i / 7) % palette.len() as u32).collect();
            let bytes = palette_record(IVec3::new(2, 15, -9), bits, &palette, &padded_bit_array(&indices, bits as usize));
            let (_, blocks) = only_section(decode(&bytes).unwrap());
            for (i, &index) in indices.iter().enumerate() {
                assert_eq!(blocks[i], palette[index as usize], "bits {bits}, block {i}");
            }
        }
    }

    #[test]
    fn layouts_only_share_a_long_count_when_they_are_identical() {
        for bits in 1..=32usize {
            let same_count = straddling_longs(bits) == padded_longs(bits);
            assert_eq!(same_count, 64 % bits == 0, "bits {bits}");
        }
    }

    #[test]
    fn uniform_sections() {
        let mut bytes = Vec::new();
        for v in [TAG_UNIFORM_SECTION, 1, 2, 3, 0x0300_0042, TAG_UNIFORM_SECTION, 4, 5, 6, 0] {
            bytes.extend_from_slice(&v.to_le_bytes());
        }
        let updates = decode(&bytes).unwrap();
        assert!(matches!(&updates[0], Update::Section(p, b) if *p == IVec3::new(1, 2, 3) && b.iter().all(|&v| v == 0x0300_0042)));
        assert!(matches!(updates[1], Update::ClearSection(p) if p == IVec3::new(4, 5, 6)));
    }

    #[test]
    fn indices_past_the_palette_decode_as_nothing() {
        let indices = vec![3u32; SECTION_VOLUME];
        let bytes = palette_record(IVec3::ZERO, 4, &[0x0100_0001, 0x0100_0002], &mc_bit_array(&indices, 4));
        let (_, blocks) = only_section(decode(&bytes).unwrap());
        assert!(blocks.iter().all(|&b| b == 0));
    }

    #[test]
    fn mixed_records_keep_order() {
        let mut bytes = Vec::new();
        for v in [TAG_CLEAR_SECTION, 1, 2, 3, TAG_UNLOAD_CHUNK, (-5i32) as u32, 6, TAG_RESET] {
            bytes.extend_from_slice(&v.to_le_bytes());
        }
        bytes.extend_from_slice(&TAG_DIRECT_SECTION.to_le_bytes());
        for v in [7u32, 0, 8] {
            bytes.extend_from_slice(&v.to_le_bytes());
        }
        for i in 0..SECTION_VOLUME as u32 {
            bytes.extend_from_slice(&i.to_le_bytes());
        }
        let updates = decode(&bytes).unwrap();
        assert!(matches!(updates[0], Update::ClearSection(p) if p == IVec3::new(1, 2, 3)));
        assert!(matches!(updates[1], Update::UnloadChunk(-5, 6)));
        assert!(matches!(updates[2], Update::Reset));
        assert!(matches!(&updates[3], Update::Section(p, b) if *p == IVec3::new(7, 0, 8) && b[4095] == 4095));
    }

    #[test]
    fn malformed_input_is_an_error_not_a_panic() {
        assert!(decode(&[1, 0, 0]).is_err());
        assert!(decode(&99u32.to_le_bytes()).is_err());
        let mut bad_bits = palette_record(IVec3::ZERO, 4, &[1], &[0; 256]);
        bad_bits[16..20].copy_from_slice(&40u32.to_le_bytes());
        assert!(decode(&bad_bits).is_err());
        let short_longs = palette_record(IVec3::ZERO, 4, &[1], &[0; 10]);
        assert!(decode(&short_longs).is_err());
    }
}
