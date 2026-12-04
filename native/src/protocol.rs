//! Wire format of the Java → Rust world feed (v2).
//!
//! Java writes length-framed records into the shared ring in `feed.rs` and publishes
//! a release write cursor; the render thread drains and decodes them here. Every
//! record is `u32 tag, u32 len, u8 payload[len]` — everything little-endian, packed,
//! no alignment. Strings inside payloads are `u32 length` + UTF-8 bytes. Tag 0 is
//! `feed::TAG_PAD` (ring wrap padding), never a real record.
//!
//! | tag | record | payload |
//! |-----|--------|---------|
//! | 1 | palette section | `i32 cx, cy, cz; u32 bits; u32 n; u32 palette[n]; u32 m; u64 longs[m]` |
//! | 2 | direct section | `i32 cx, cy, cz; u32 ids[4096]` |
//! | 3 | clear section | `i32 cx, cy, cz` |
//! | 4 | unload chunk | `i32 cx, cz` |
//! | 5 | reset world | — |
//! | 6 | uniform section | `i32 cx, cy, cz; u32 id` |
//! | 7 | state definition | `u32 id; u32 flags; u32 map_color; u32 tint; string model; u32 n; quads[n]; u32 m; f32 sprites[m][4]` |
//! | 8 | set block | `i32 x, y, z` (block coordinates); `u32 id` |
//! | 9 | asset roots | `u32 n; string path[n]`, highest priority first |
//! | 11 | biome | `u32 id; u32 grass, foliage, water` (`0xRRGGBB`); `u32 flags` (1 = swamp grass noise), defined before first use |
//! | 12 | chunk biomes | `i32 cx, cz; u32 ids[256]` (`z * 16 + x`) |
//! | 43 | selection box | `f64 min[3], max[3]` — crosshair block's `getSelectedBoundingBox().grow(0.002)` |
//! | 44 | weather | `f32 strength, partial; i32 ticks, radius, camX, camY, camZ; f64 entityX, entityZ; i32 n; u32 columns[n]` — `class | topY<<2 | sky<<12 | block<<20` per column |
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

use rustc_hash::FxHashMap;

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
pub const TAG_GL_LIST_RESET: u32 = 20;
pub const TAG_FRAME_END: u32 = 21;
pub const TAG_ENTITY_TEXTURE: u32 = 22;
pub const TAG_ENTITY_TEXTURE_DATA: u32 = 23;
pub const TAG_ENTITY_TEXTURE_DELETE: u32 = 24;
pub const TAG_ENTITY_MODEL: u32 = 26;
pub const TAG_RESOURCE_TEXTURE: u32 = 28;
/// Java-shipped asset file (tag 30): `u32 path_len, u8 path[], u32 total` —
/// declares a resource the game resolved; `TAG_ASSET_FILE_DATA` fills it.
pub const TAG_ASSET_FILE: u32 = 30;
/// Bytes for a declared `TAG_ASSET_FILE` (tag 31):
/// `u32 path_len, u8 path[], u32 offset, u8 data[]`.
pub const TAG_ASSET_FILE_DATA: u32 = 31;
pub const TAG_ENTITY_FIRE: u32 = 29;
pub const TAG_MATRIX_MODEL_POSE: u32 = 32;
pub const TAG_UNLOAD_WORLD: u32 = 33;
/// `u32 0/1`: vanilla ambient-occlusion (smooth lighting) setting.
pub const TAG_AMBIENT_OCCLUSION: u32 = 34;
/// `u32 layer (0..3), u32 minFilter, u32 magFilter, f32 minLOD, f32 maxLOD,
/// f32 lodBias, u32 maxLevel`: the actual GL sampler state of a terrain layer.
pub const TAG_TERRAIN_SAMPLER: u32 = 35;
pub const TAG_ENTITY_TEXTURE_REGION: u32 = 36;
pub const TAG_GUI_DRAW: u32 = 37;
pub const TAG_GUI_CLEAR: u32 = 38;
/// `u32 mesh`: repeat the last full GUI draw that referenced this mesh handle.
pub const TAG_GUI_DRAW_SAME: u32 = 39;
pub const TAG_LIST_CALL_SAME: u32 = 40;
pub const TAG_LIST_CALL_TEX: u32 = 41;
pub const TAG_POST_EFFECT: u32 = 42;
/// `f64 min[3], max[3]`: crosshair block selection box, world-space `grow(0.002)` AABB.
pub const TAG_SELECTION_BOX: u32 = 43;
/// `f32 rainStrength, f32 partialTicks, i32 updateCount, i32 radius, i32 camX, camY, camZ,
/// f64 entityX, entityZ, i32 n, u32 columns[n]` — vanilla `renderRainSnow` inputs plus the
/// per-column `(class | topY<<2 | sky<<12 | block<<20)` grid Java resolves from the world.
pub const TAG_WEATHER: u32 = 44;
/// The `TAG_GUI_DRAW` state block with mesh 0, then `u32 n, n x [f32 x, f32 y,
/// u32 char|flags]`: one semantic font run. Rust regenerates the glyph quads.
pub const TAG_GUI_TEXT: u32 = 46;
/// `i32 charWidth[256], u8 glyphWidth[65536]`: FontRenderer metrics for `gui_text`.
pub const TAG_FONT_METRICS: u32 = 47;
/// The `TAG_GUI_DRAW` state block with mesh 0, then the billboard basis
/// `f32[9]` (the five `renderParticles` rotation args, `cameraViewDir` xyz,
/// partialTicks), `u32 n`, then `n x` particles: `f32 pos[3], f32 scale,
/// f32 angle, f32 prevAngle, f32 uv[4], f32 rgba[4], u32 lightmap`.
/// Rust regenerates the quads — see `gui_particles`.
pub const TAG_PARTICLES: u32 = 48;
/// The `TAG_GUI_DRAW` state block with mesh 0, then `f32 panoramaTimer,
/// f32 guiWidth, f32 guiHeight, u32 6`, then the six face resource locations
/// (`u32 len, utf8`): vanilla `GuiMainMenu.renderSkybox`, drawn natively — see
/// `panorama`.
pub const TAG_GUI_PANORAMA: u32 = 49;
/// The `TAG_GUI_DRAW` state block with mesh 0, then `u32 kind, u32 n`, then
/// `n x [f32 x0, y0, x1, y1, z, u0, v0, u1, v1, u32 color0, color1]`: a run of
/// vanilla `Gui` helper rectangles — see `gui_rects`.
pub const TAG_GUI_RECTS: u32 = 50;
/// `u32 id, u8 state[len - 4]`: defines (or redefines) a GUI draw state — the
/// draw body after its `mesh` word — for later [`TAG_GUI_REF`] records.
pub const TAG_GUI_STATE_DEF: u32 = 51;
/// `u32 tag, u32 state, u32 mesh, f32 modelview[16], f32 color[4]`, then the rest
/// of `tag`'s payload after its draw body: one GUI draw-family record
/// (37/46/48/49/50) whose state block was sent once by [`TAG_GUI_STATE_DEF`]
/// instead of repeating its ~900 bytes. The modelview and colour are per draw
/// (`GUI_REF_PER_DRAW`) and replace that range of the stored state.
pub const TAG_GUI_REF: u32 = 52;
/// `u32 list, f32 modelview[16]`: the last full list call for `list` again, with
/// only its modelview changed (animated/moving entity parts), 72 bytes instead of 168.
pub const TAG_LIST_CALL_MV: u32 = 53;
/// `u32 owner`: the entity the following list calls belong to (0 = none), so
/// SAME/MV replays key on `(owner, list)` — a model part's list is shared by
/// every entity of its type. Resets to 0 at each frame begin.
pub const TAG_CALL_OWNER: u32 = 54;
/// `u32 entity, f64 origin[3], f32 size, u32 texture, f32 lightmap[2], u32 flags,
/// u32 count, f32 quads[count][6]` (x1, x2, y, z1, z2, alpha relative to origin):
/// a native entity shadow (`entity_shadow.rs`).
pub const TAG_ENTITY_SHADOW: u32 = 55;
/// `u32 flags`: per-dimension world flags — bit 0 = has sky light.
pub const TAG_WORLD_FLAGS: u32 = 56;
/// `u32 handle, u32 width, u32 height, u32 flags, u32 n`, then `n` sprites
/// `[u32 len, utf8 name, u32 x, y, w, h, u32 rotated]`: the blocks-atlas
/// layout — Rust stitches the identical atlas from assets (no readback).
pub const TAG_ATLAS_LAYOUT: u32 = 57;

/// `u32 handle, u32 width, u32 height`: the texture handle names a Rust render
/// target — the FBO's draws replay on the GPU, not a pixel readback.
pub const TAG_FBO_TEXTURE: u32 = 58;
/// `u32 handle`: opens an FBO lane — subsequent draw/clear records target that
/// render target until `TAG_FBO_END`.
pub const TAG_FBO_BEGIN: u32 = 59;
/// Closes the current FBO lane.
pub const TAG_FBO_END: u32 = 60;

/// `u32 entity, f64 origin[3], f32 root[16], u32 texture, u32 sampler,
/// f32 lightmap[2], draw_state[64], f32 bgHalfWidth, u32 n`,
/// then `n` glyphs `[f32 x, f32 y, u32 packed, u32 rgba]` — one same-material
/// run of a world-space nameplate (`entity_text.rs`); the label's §-segments,
/// unicode pages and see-through pass arrive as their own records.
pub const TAG_NAMEPLATE: u32 = 61;
/// `u32 entity, f64 holder[3], f64 neck[3], f32 lightmap[2], u32 flags`:
/// a native leash (`entity_leash.rs`) — `renderLeash`'s resolved attach
/// points; Rust tessellates both catenary ribbons.
pub const TAG_LEASH: u32 = 62;
pub const TAG_FIRST_PERSON: u32 = 63;
/// Legacy full placement record: `u32 body, f64 position[3], f32 root[16]`
/// for an unchanged pose body. New streams use the smaller sparse tag 76.
pub const TAG_MATRIX_MODEL_POSE_SAME: u32 = 64;
/// u32 op, u32 id: op 0 opens a retained GUI segment, 1 closes it (the GUI
/// commands between are kept), 2 replays the kept commands in stream order.
pub const TAG_GUI_SEGMENT: u32 = 65;
/// Pixels of an atlas sprite with no loadable PNG: string name, u32 width,
/// height, frames, frame time, interpolate, entry count, (u32 index, u32
/// ticks) per entry, then width*height*frames*4 RGBA bytes (frames stacked).
pub const TAG_ATLAS_SPRITE: u32 = 66;
/// Item model file for Rust to bake: u32 count, (i32 tint, u32 mesh) pairs,
/// then the `assets/…/models/item/….json` path string. Arrives just before
/// the flat `TAG_ENTITY_MODEL` definition it feeds.
pub const TAG_MODEL_FILE: u32 = 67;
/// `u32 id, u32 flags, u32 mapColor, u32 tint, string model, u32 n,
/// n x {u32 x, u32 y, u32 uvlock, string modelPath}, u32 sprites, f32[4][]` —
/// a state defined by blockstate-resolved model files instead of baked quads.
pub const TAG_STATE_FILE: u32 = 68;
/// Native dig-crack overlay: `u32 n, n x [i32 x,y,z, u32 stage, u32 stateId,
/// u32 packedLight, u32 sides]`. `sides` is `shouldSideBeRendered` per
/// EnumFacing index — Java owns the world queries, Rust regenerates the
/// retextured damage quads — no GL bytes cross.
pub const TAG_BLOCK_DAMAGE: u32 = 69;
/// Per-cell quads of `QUADS_CUSTOM` states: `i32 cx,cy,cz, u32 n, n x
/// [u32 cell, u32 quadCount, quadCount x quad record]` — Forge models that
/// resolve `getQuads` through `IExtendedBlockState` (tile in unlisted
/// properties) get their real geometry per block, as `renderBlock` does.
/// Same quad record layout as `TAG_STATE_DEF`.
pub const TAG_CELL_QUADS: u32 = 70;
/// Per-cell packed light of `LIGHT_CUSTOM` states: `i32 cx,cy,cz, u32 n,
/// n x [u32 cell, u32 packed[7]]` — centre plus six side answers of the real
/// `getPackedLightmapCoords` (`sky << 20 | block << 4` nibbles) for blocks
/// whose override or position-aware `getLightValue` varies per position.
pub const TAG_LIGHT_OVERRIDES: u32 = 71;
/// `u32 body`: the pose this key last sent is unchanged in body, position
/// and root — redraw the cached pose exactly where it was.
pub const TAG_MATRIX_MODEL_POSE_REPEAT: u32 = 72;
pub const TAG_MATRIX_MODEL_POSE_SHARED_MATERIAL: u32 = 73;
/// `u32 baseBody, u32 body, u32 model, u32 entity; f64 position[3]; f32 root[16]; material`:
/// replacement material whose node transforms are reused verbatim from `baseBody`.
pub const TAG_MATRIX_MODEL_POSE_SHARED_PARTS: u32 = 74;
/// `u32 baseBody, u32 body, u32 model, u32 entity, u32 n; n x [u32 node<<16|fieldMask, changed words...]`:
/// sparse node-transform edits; material, position and root are reused verbatim from `baseBody`.
pub const TAG_MATRIX_MODEL_POSE_NODE_DELTA: u32 = 75;
/// `u32 body, u32 mask, changed root f32 bits, then changed position f64 bits`:
/// sparse placement edit for an unchanged pose body. Mask bits 0..11 select the
/// twelve writable affine root fields in column-major order (skipping the fixed
/// projective row); bits 12..14 select position x/y/z.
pub const TAG_MATRIX_MODEL_POSE_PLACE: u32 = 76;
/// `u32 n, n x u32 body`: a consecutive run of unchanged cached poses,
/// redrawn in the same order as individual pose repeats.
pub const TAG_MATRIX_MODEL_POSE_REPEAT_BATCH: u32 = 77;
/// `u32 baseBody,u32 body,u32 model,u32 entity,u32 placementMask,
/// changed placement words,u32 n,n x [u32 node<<16|fieldMask,changed words...]`:
/// sparse node edits plus sparse placement; only material is reused from baseBody.
pub const TAG_MATRIX_MODEL_POSE_MOVED_NODE_DELTA: u32 = 78;
/// `u32 entity`: redraw the latest complete shadow for this entity unchanged.
/// A full tag-55 record defines the retained referent; resets drop it.
pub const TAG_ENTITY_SHADOW_REPEAT: u32 = 79;

/// State ids Java may use, and the largest state block accepted.
const MAX_GUI_STATES: u32 = 4096;
const MAX_GUI_STATE_BYTES: usize = 4096;
/// Per-draw fields a reference carries itself, as a range of the state block:
/// modelview (116..180), current colour (180..196), normal (196..212) and the two
/// light positions (212..244, eye space: they move with the camera). Keyed into
/// the state, every icon position and camera move minted a state of its own,
/// which filled the 4096-id table.
const GUI_REF_PER_DRAW: std::ops::Range<usize> = 116..244;

/// Tags a superseded frame may drop without losing state: pure per-frame lane
/// pushes (draws, replays, generated meshes) that the next `TAG_FRAME` clears
/// anyway. NOT here: baseline carriers (full `LIST_CALL`/`GUI_DRAW`/poses — SAME
/// records resolve against them across frames), retained defs, `GUI_SEGMENT`
/// (kept commands), `GUI_CLEAR` (writes the retained FBO lane), `FBO_*`/
/// `CALL_OWNER`/`GL_STATE` gate state, and every world record. Pose SAME is a
/// baseline carrier too: a later POSE_REPEAT reuses the position/root it stored.
/// A full entity shadow is also retained: a later SHADOW_REPEAT may resolve
/// against it even when the frame that carried it never presents.
pub fn coalesce_droppable(tag: u32) -> bool {
    matches!(tag,
        TAG_ENTITY_FIRE | TAG_GUI_DRAW_SAME | TAG_LIST_CALL_SAME | TAG_POST_EFFECT
        | TAG_SELECTION_BOX | TAG_WEATHER | TAG_GUI_TEXT | TAG_PARTICLES
        | TAG_GUI_PANORAMA | TAG_GUI_RECTS | TAG_NAMEPLATE
        | TAG_LEASH | TAG_FIRST_PERSON | TAG_MATRIX_MODEL_POSE_REPEAT
        | TAG_MATRIX_MODEL_POSE_REPEAT_BATCH | TAG_BLOCK_DAMAGE | TAG_ENTITY_SHADOW_REPEAT)
}

/// Receiver side of the GUI state dedup: defined state blocks by id.
#[derive(Default)]
pub struct GuiStates {
    states: FxHashMap<u32, Box<[u8]>>,
    /// Since the last report: references expanded, states defined, bytes not sent.
    refs: u64,
    defs: u64,
    saved: u64,
    reported: Option<std::time::Instant>,
}

impl GuiStates {
    /// Handles the two dedup records: a definition is stored (`Ok(None)`), a
    /// reference expands to the original record (`Ok(Some((tag, payload)))`).
    /// Any other tag passes through untouched.
    pub fn expand(&mut self, tag: u32, payload: &[u8]) -> Result<Option<(u32, Vec<u8>)>, String> {
        let mut r = Reader { bytes: payload, at: 0 };
        match tag {
            TAG_GUI_STATE_DEF => {
                let id = r.u32()?;
                let state = &payload[4..];
                if id >= MAX_GUI_STATES || state.len() > MAX_GUI_STATE_BYTES {
                    return Err(format!("gui state {id}: {} bytes", state.len()));
                }
                self.states.insert(id, state.into());
                self.defs += 1;
                Ok(None)
            }
            TAG_GUI_REF => {
                let (inner, id, mesh) = (r.u32()?, r.u32()?, r.u32()?);
                if !matches!(inner, TAG_GUI_DRAW | TAG_GUI_TEXT | TAG_PARTICLES | TAG_GUI_PANORAMA | TAG_GUI_RECTS) {
                    return Err(format!("gui ref to tag {inner}"));
                }
                let state = self.states.get(&id).ok_or_else(|| format!("gui ref to undefined state {id}"))?;
                let per_end = 12 + GUI_REF_PER_DRAW.len();
                if payload.len() < per_end || state.len() < GUI_REF_PER_DRAW.end {
                    return Err(format!("gui ref to state {id}: short record"));
                }
                let rest = &payload[per_end..];
                let mut expanded = Vec::with_capacity(4 + state.len() + rest.len());
                expanded.extend_from_slice(&mesh.to_le_bytes());
                expanded.extend_from_slice(&state[..GUI_REF_PER_DRAW.start]);
                expanded.extend_from_slice(&payload[12..per_end]);
                expanded.extend_from_slice(&state[GUI_REF_PER_DRAW.end..]);
                expanded.extend_from_slice(rest);
                self.refs += 1;
                // A full record carries mesh + state; the reference adds tag + id + per-draw fields.
                self.saved += state.len().saturating_sub(8 + GUI_REF_PER_DRAW.len()) as u64;
                Ok(Some((inner, expanded)))
            }
            _ => Err(format!("tag {tag} is not a gui state record")),
        }
    }

    pub fn handles(tag: u32) -> bool {
        tag == TAG_GUI_STATE_DEF || tag == TAG_GUI_REF
    }

    /// Logs the dedup's effect every 10 s while GUI records flow.
    pub fn report(&mut self, now: std::time::Instant) {
        let started = *self.reported.get_or_insert(now);
        let elapsed = now.saturating_duration_since(started).as_secs_f64();
        if elapsed < 10.0 {
            return;
        }
        if self.refs > 0 && crate::renderer::debug_enabled("stats") {
            log::info!(target: "rustvulkan",
                "gui state dedup: {:.0} refs/s, {:.1} new states/s, {} held, {:.2} MiB/s not sent",
                self.refs as f64 / elapsed, self.defs as f64 / elapsed, self.states.len(),
                self.saved as f64 / elapsed / (1024.0 * 1024.0));
        }
        (self.refs, self.defs, self.saved) = (0, 0, 0);
        self.reported = Some(now);
    }
}

/// Upper bound on state ids, so a corrupt record can't make the state table huge.
pub const MAX_STATE_ID: u32 = 1 << 24;
const MAX_STRING: usize = 1 << 16;
/// Largest single file Java may ship through `TAG_ASSET_FILE` — generous head
/// for high-resolution resource-pack textures, small enough to cap allocation.
const MAX_ASSET_FILE: u32 = 32 << 20;

/// Every tag this decoder understands. Older renderers skip anything else via
/// its declared length — a newer writer's records must never count as corrupt.
/// Keep this bound at the highest tag the crate decodes: tags above it are
/// silently skipped as "newer writer" records even when an arm exists.
pub fn known_tag(tag: u32) -> bool {
    (1..=TAG_ENTITY_SHADOW_REPEAT).contains(&tag)
}

/// One text record's glyph cap: Java flushes runs at 512 glyphs.
const MAX_GLYPHS: usize = 4096;
/// One particle batch's cap: vanilla's particle cap is 16k; a corrupt count
/// can't grow the allocation past a Tessellator-sized batch.
const MAX_PARTICLES: usize = 1 << 16;
/// One rect run's cap: Java flushes runs at 256 rects.
const MAX_RECTS: usize = 4096;
/// One pose-repeat batch's cap: Java flushes at 512 ids; keep decoder headroom
/// without letting a corrupt count dominate allocation.
const MAX_POSE_REPEAT_BATCH: usize = 4096;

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

    fn rest(&mut self) -> Result<&'a [u8], String> {
        self.take(self.bytes.len() - self.at)
    }

    fn u32(&mut self) -> Result<u32, String> {
        Ok(u32::from_le_bytes(*self.take(4)?.as_chunks::<4>().0.first().ok_or("short read")?))
    }

    fn u64(&mut self) -> Result<u64, String> {
        Ok(u64::from_le_bytes(*self.take(8)?.as_chunks::<8>().0.first().ok_or("short read")?))
    }

    fn i32(&mut self) -> Result<i32, String> {
        Ok(self.u32()? as i32)
    }

    fn floats<const N: usize>(&mut self) -> Result<[f32; N], String> {
        let mut values = [0.0; N];
        for value in &mut values {
            *value = f32::from_bits(self.u32()?);
        }
        Ok(values)
    }

    fn transform(&mut self) -> Result<crate::entity_models::Transform, String> {
        let translation = glam::Vec3::from_array(self.floats()?);
        let rotation = glam::Vec3::from_array(self.floats()?);
        let scale = glam::Vec3::from_array(self.floats()?);
        let visible = self.u32()?;
        let transform = crate::entity_models::Transform { translation, rotation, scale, visible: visible != 0 };
        if visible > 1 || !transform.valid() {
            return Err("invalid model transform".into());
        }
        Ok(transform)
    }

    fn draw_state(&mut self) -> Result<crate::entity_state::DrawState, String> {
        let (flags, depth) = (self.u32()?, self.u32()?);
        let mut blend = [0; 6];
        for value in &mut blend {
            *value = self.u32()?;
        }
        let alpha_func = self.u32()?;
        let alpha_ref = f32::from_bits(self.u32()?);
        let blend_color = self.floats()?;
        let polygon_offset = [f32::from_bits(self.u32()?), f32::from_bits(self.u32()?)];
        let state = crate::entity_state::DrawState { flags, depth, blend, alpha_func, alpha_ref, blend_color, polygon_offset };
        if !state.valid() {
            return Err("invalid entity draw state".into());
        }
        Ok(state)
    }

    fn part_count(&mut self) -> Result<usize, String> {
        let count = self.u32()? as usize;
        if count == 0 || count > crate::entity_models::MAX_PARTS {
            return Err(format!("invalid model part count {count}"));
        }
        Ok(count)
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

/// Decodes one record payload into an update. `payload` is exactly the record's
/// `len` field. The jar and dll ship together, so trailing bytes mean the two
/// sides disagree about the wire format (or a decoder under-read); reject the
/// record instead of silently losing those bytes. Forward compatibility belongs
/// to new tag numbers, which the caller skips before decoding.
pub fn decode_record(tag: u32, payload: &[u8]) -> Result<Update, String> {
    let mut r = Reader { bytes: payload, at: 0 };
    let update = decode_from(tag, &mut r)?;
    if r.at != payload.len() {
        return Err(format!("tag {tag}: {} trailing payload bytes", payload.len() - r.at));
    }
    Ok(update)
}

/// Strictly decodes a v2 stream (`u32 tag, u32 len, u8 payload[len]` x N): framing
/// errors, decode rejects, and declared lengths that leave trailing payload all
/// fail the whole call. Tests and bridge fixtures only — the live ring path drains
/// records individually through [`decode_record`].
#[cfg(test)]
pub fn decode(bytes: &[u8]) -> Result<Vec<Update>, String> {
    let mut r = Reader { bytes, at: 0 };
    let mut updates = Vec::new();
    while r.at < bytes.len() {
        let tag = r.u32()?;
        let len = r.u32()? as usize;
        let mut rec = Reader { bytes: r.take(len)?, at: 0 };
        if tag == crate::feed::TAG_PAD {
            continue;
        }
        updates.push(decode_from(tag, &mut rec)?);
        if rec.at != rec.bytes.len() {
            return Err(format!("tag {tag}: {} trailing payload bytes", rec.bytes.len() - rec.at));
        }
    }
    Ok(updates)
}

fn decode_from(tag: u32, r: &mut Reader) -> Result<Update, String> {
    let update = match tag {
            TAG_PALETTE_SECTION => palette_section(&mut *r)?,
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
            TAG_UNLOAD_WORLD => Update::UnloadWorld,
            TAG_WORLD_FLAGS => Update::WorldFlags(r.u32()?),
            TAG_STATE_DEF => {
                let id = r.id()?;
                let (flags, map_color, tint) = (r.u32()?, r.u32()?, r.u32()?);
                let tint_kinds = r.u64()?;
                let model = r.string()?;
                let n = r.u32()? as usize;
                if n > 1024 {
                    return Err(format!("{n} state quads"));
                }
                let quads = state_quads(r, n)?;
                let sprites = r.u32()? as usize;
                if sprites > 16 {
                    return Err(format!("{sprites} state sprites"));
                }
                let mut fluid_sprites = Vec::with_capacity(sprites);
                for _ in 0..sprites {
                    fluid_sprites.push([
                        f32::from_bits(r.u32()?), f32::from_bits(r.u32()?),
                        f32::from_bits(r.u32()?), f32::from_bits(r.u32()?),
                    ]);
                }
                Update::StateDef(id, StateInfo {
                    flags, map_color, tint, tint_kinds, model,
                    quads: std::sync::Arc::new(quads),
                    sprites: fluid_sprites.into(),
                })
            }
            TAG_SET_BLOCK => Update::SetBlock(r.pos()?, r.id()?),
            TAG_ASSET_ROOTS => {
                let n = r.u32()? as usize;
                if n > 4096 {
                    return Err(format!("{n} asset roots"));
                }
                Update::AssetRoots((0..n).map(|_| r.string()).collect::<Result<_, _>>()?)
            }
            TAG_AMBIENT_OCCLUSION => {
                let on = r.u32()?;
                if on > 1 {
                    return Err(format!("ambient occlusion flag {on}"));
                }
                Update::AmbientOcclusion(on == 1)
            }
            TAG_TERRAIN_SAMPLER => {
                let layer = r.u32()?;
                let state = crate::terrain_sampling::SamplerState {
                    min_filter: r.u32()?,
                    mag_filter: r.u32()?,
                    min_lod: f32::from_bits(r.u32()?),
                    max_lod: f32::from_bits(r.u32()?),
                    lod_bias: f32::from_bits(r.u32()?),
                    max_level: r.u32()?,
                    aniso: f32::from_bits(r.u32()?),
                };
                if layer > 3 {
                    return Err(format!("terrain sampler layer {layer}"));
                }
                if !state.valid() {
                    return Err(format!("invalid terrain sampler state for layer {layer}"));
                }
                Update::TerrainSampler(layer, state)
            }
            TAG_PROBE => Update::Probe(r.pos()?),
            TAG_FRAME => {
                let _frame = r.u32()?;
                let (yaw, pitch) = (f32::from_bits(r.u32()?), f32::from_bits(r.u32()?));
                let mut e = r.u64s(3)?.map(f64::from_bits);
                let eye = glam::DVec3::new(e.next().unwrap_or(0.0), e.next().unwrap_or(0.0), e.next().unwrap_or(0.0));
                let values = r.u32s(16)?.map(f32::from_bits).collect::<Vec<_>>();
                let view = glam::Mat4::from_cols_array(values.as_slice().try_into().unwrap());
                if !eye.is_finite() || !yaw.is_finite() || !pitch.is_finite() || !view.is_finite()
                    || view.x_axis.w != 0.0 || view.y_axis.w != 0.0 || view.z_axis.w != 0.0
                    || view.w_axis != glam::Vec4::W || view.determinant().abs() < 1e-12 || !view.inverse().is_finite() {
                    return Err("invalid frame camera".into());
                }
                Update::FrameBegin(crate::FrameCamera { yaw, pitch, eye, view })
            }
            TAG_GL_LIST => {
                let (id, mode, vertices, stride, n) = (r.u32()?, r.u32()?, r.u32()?, r.u32()?, r.u32()? as usize);
                if n > 32 {
                    return Err(format!("entity list {id}: {n} vertex elements"));
                }
                let mut elements = Vec::with_capacity(n);
                for _ in 0..n {
                    elements.push(crate::GlElement { usage: r.u32()?, ty: r.u32()?, count: r.u32()?, offset: r.u32()? });
                }
                let len = r.u32()? as usize;
                let bytes = r.take(len)?.to_vec();
                Update::GlList(crate::GlList { id, mode, vertices, stride, elements, bytes })
            }
            TAG_GL_LIST_RESET => Update::GlListReset(r.u32()?),
            TAG_POST_EFFECT => Update::PostEffect(r.u32()?),
            TAG_FRAME_END => Update::FrameEnd,
            TAG_ENTITY_MODEL => {
                let id = r.u32()?;
                let count = r.part_count()?;
                let mut parts = Vec::with_capacity(count);
                for _ in 0..count {
                    parts.push(crate::entity_models::Part { mesh: r.u32()?, parent: r.u32()?, bind: r.transform()? });
                }
                Update::EntityModel(crate::entity_models::Model::new(id, parts)?)
            }
            TAG_MATRIX_MODEL_POSE => {
                let (model, entity, body) = (r.u32()?, r.u32()?, r.u32()?);
                let mut p = r.u64s(3)?.map(f64::from_bits);
                let position = glam::DVec3::new(p.next().unwrap_or(0.0), p.next().unwrap_or(0.0), p.next().unwrap_or(0.0));
                let matrix = glam::Mat4::from_cols_array(&r.floats()?);
                if !crate::entity_models::valid_root_matrix(matrix) {
                    return Err("invalid model root matrix".into());
                }
                let material = crate::entity_models::Material {
                    texture: r.u32()?, sampler: r.u32()?, color: r.floats()?, lightmap: r.floats()?, state: r.draw_state()?,
                    overlay: r.floats()?, tex_matrix: glam::Mat4::from_cols_array(&r.floats()?),
                };
                let count = r.part_count()?;
                let mut parts = Vec::with_capacity(count);
                for _ in 0..count {
                    parts.push(r.transform()?);
                }
                let instance = crate::entity_models::Instance { model, entity, position, material, parts: std::sync::Arc::new(parts) };
                if !instance.valid() {
                    return Err("invalid model pose".into());
                }
                Update::MatrixModelPose(body, instance, matrix)
            }
            TAG_MATRIX_MODEL_POSE_SHARED_MATERIAL => {
                let (base_body, body, model, entity) = (r.u32()?, r.u32()?, r.u32()?, r.u32()?);
                let mut p = r.u64s(3)?.map(f64::from_bits);
                let position = glam::DVec3::new(p.next().unwrap_or(0.0), p.next().unwrap_or(0.0), p.next().unwrap_or(0.0));
                let root = glam::Mat4::from_cols_array(&r.floats()?);
                let count = r.part_count()?;
                let mut parts = Vec::with_capacity(count);
                for _ in 0..count {
                    parts.push(r.transform()?);
                }
                if base_body == 0 || body == 0 || model == 0 || !position.is_finite()
                    || !crate::entity_models::valid_root_matrix(root)
                {
                    return Err("invalid shared-material model pose".into());
                }
                Update::MatrixModelPoseSharedMaterial {
                    base_body, body, model, entity, position, root, parts: std::sync::Arc::new(parts),
                }
            }
            TAG_MATRIX_MODEL_POSE_SHARED_PARTS => {
                let (base_body, body, model, entity) = (r.u32()?, r.u32()?, r.u32()?, r.u32()?);
                let mut p = r.u64s(3)?.map(f64::from_bits);
                let position = glam::DVec3::new(p.next().unwrap_or(0.0), p.next().unwrap_or(0.0), p.next().unwrap_or(0.0));
                let root = glam::Mat4::from_cols_array(&r.floats()?);
                let material = crate::entity_models::Material {
                    texture: r.u32()?, sampler: r.u32()?, color: r.floats()?, lightmap: r.floats()?, state: r.draw_state()?,
                    overlay: r.floats()?, tex_matrix: glam::Mat4::from_cols_array(&r.floats()?),
                };
                if base_body == 0 || body == 0 || model == 0 || !position.is_finite()
                    || !crate::entity_models::valid_root_matrix(root) || !material.valid()
                {
                    return Err("invalid shared-parts model pose".into());
                }
                Update::MatrixModelPoseSharedParts { base_body, body, model, entity, position, root, material }
            }
            TAG_MATRIX_MODEL_POSE_NODE_DELTA => {
                let (base_body, body, model, entity) = (r.u32()?, r.u32()?, r.u32()?, r.u32()?);
                let count = r.part_count()?;
                let mut edits = Vec::with_capacity(count);
                for _ in 0..count {
                    let packed = r.u32()?;
                    let mut edit = crate::entity_models::NodeEdit {
                        node: packed >> 16, mask: packed & 0xffff, words: [0; 10],
                    };
                    for field in 0..10 {
                        if edit.mask & (1 << field) != 0 {
                            edit.words[field] = r.u32()?;
                        }
                    }
                    if !edit.valid() {
                        return Err("invalid node-delta model pose edit".into());
                    }
                    edits.push(edit);
                }
                if base_body == 0 || body == 0 || model == 0 {
                    return Err("invalid node-delta model pose".into());
                }
                Update::MatrixModelPoseNodeDelta { base_body, body, model, entity, edits }
            }
            TAG_MATRIX_MODEL_POSE_MOVED_NODE_DELTA => {
                let (base_body, body, model, entity) = (r.u32()?, r.u32()?, r.u32()?, r.u32()?);
                let mask = r.u32()?;
                let mut placement = crate::entity_models::PlacementEdit { mask, ..Default::default() };
                for (field, word) in placement.root_words.iter_mut().enumerate() {
                    if mask & (1 << field) != 0 {
                        *word = r.u32()?;
                    }
                }
                for (field, word) in placement.position_words.iter_mut().enumerate() {
                    if mask & (1 << (12 + field)) != 0 {
                        *word = r.u64()?;
                    }
                }
                let count = r.part_count()?;
                let mut edits = Vec::with_capacity(count);
                for _ in 0..count {
                    let packed = r.u32()?;
                    let mut edit = crate::entity_models::NodeEdit {
                        node: packed >> 16, mask: packed & 0xffff, words: [0; 10],
                    };
                    for field in 0..10 {
                        if edit.mask & (1 << field) != 0 {
                            edit.words[field] = r.u32()?;
                        }
                    }
                    if !edit.valid() {
                        return Err("invalid moved node-delta model pose edit".into());
                    }
                    edits.push(edit);
                }
                if base_body == 0 || body == 0 || model == 0 || !placement.valid() {
                    return Err("invalid moved node-delta model pose".into());
                }
                Update::MatrixModelPoseMovedNodeDelta { base_body, body, model, entity, placement, edits }
            }
            TAG_RESOURCE_TEXTURE => {
                let id = r.u32()?;
                let path = r.string()?;
                if id == 0 || !crate::entity_models::valid_asset_path(&path) {
                    return Err("invalid resource texture".into());
                }
                Update::ResourceTexture(id, path)
            }
            TAG_ASSET_FILE => {
                let path = r.string()?;
                let total = r.u32()?;
                if !crate::entity_models::valid_asset_path(&path) || total == 0 || total > MAX_ASSET_FILE {
                    return Err(format!("invalid asset file {path}"));
                }
                Update::AssetFile(path, total)
            }
            TAG_ASSET_FILE_DATA => {
                let path = r.string()?;
                let offset = r.u32()?;
                if !crate::entity_models::valid_asset_path(&path) {
                    return Err("invalid asset file data path".into());
                }
                Update::AssetFileData(path, offset, r.rest()?.to_vec())
            }
            TAG_ENTITY_FIRE => {
                let entity = r.u32()?;
                let mut p = r.u64s(3)?.map(f64::from_bits);
                let position = glam::DVec3::new(p.next().unwrap_or(0.0), p.next().unwrap_or(0.0), p.next().unwrap_or(0.0));
                let f: [f32; 6] = r.floats()?;
                let fire = crate::entity_fire::Fire {
                    entity, position, width: f[0], height: f[1], bottom_offset: f[2], view_yaw: f[3], lightmap: [f[4], f[5]],
                };
                if fire.layers().is_none() {
                    return Err("invalid entity fire state".into());
                }
                Update::EntityFire(fire)
            }
            TAG_LEASH => {
                let entity = r.u32()?;
                let mut v = r.u64s(6)?.map(f64::from_bits);
                let leash = crate::entity_leash::Leash {
                    entity,
                    holder: glam::DVec3::new(v.next().unwrap_or(0.0), v.next().unwrap_or(0.0), v.next().unwrap_or(0.0)),
                    neck: glam::DVec3::new(v.next().unwrap_or(0.0), v.next().unwrap_or(0.0), v.next().unwrap_or(0.0)),
                    lightmap: r.floats()?,
                    flags: r.u32()?,
                };
                if !leash.valid() {
                    return Err("invalid entity leash".into());
                }
                Update::EntityLeash(leash)
            }
            TAG_ATLAS_SPRITE => {
                let n = r.u32()? as usize;
                if n == 0 || n > 512 {
                    return Err(format!("atlas sprite: bad name len {n}"));
                }
                let name = String::from_utf8(r.take(n)?.to_vec()).map_err(|_| "atlas sprite: bad name".to_string())?;
                let (width, height, frames, frame_time) = (r.u32()?, r.u32()?, r.u32()?, r.u32()?);
                let interpolate = r.u32()? != 0;
                let count = r.u32()?;
                if count > 4096 {
                    return Err(format!("atlas sprite {name}: too many entries {count}"));
                }
                let mut entries = Vec::with_capacity(count as usize);
                for _ in 0..count {
                    entries.push((r.u32()?, r.u32()?));
                }
                let bytes = width as u64 * height as u64 * frames as u64 * 4;
                if bytes > 1 << 21 {
                    return Err(format!("atlas sprite {name}: too large"));
                }
                let sprite = crate::atlas::SpriteOverride {
                    width, height, frames, frame_time, interpolate, entries,
                    rgba: r.take(bytes as usize)?.to_vec(),
                };
                if !sprite.valid() {
                    return Err(format!("atlas sprite {name}: invalid shape"));
                }
                Update::AtlasSprite(name, sprite)
            }
            TAG_GUI_SEGMENT => {
                let (op, id) = (r.u32()?, r.u32()?);
                if op > 2 {
                    return Err("invalid GUI segment op".into());
                }
                Update::GuiSegment { op, id }
            }
            TAG_MATRIX_MODEL_POSE_SAME => {
                let body = r.u32()?;
                let mut p = r.u64s(3)?.map(f64::from_bits);
                let position = glam::DVec3::new(p.next().unwrap_or(0.0), p.next().unwrap_or(0.0), p.next().unwrap_or(0.0));
                let root = glam::Mat4::from_cols_array(&r.floats()?);
                if !position.is_finite() || !crate::entity_models::valid_root_matrix(root) {
                    return Err("invalid model pose repeat".into());
                }
                Update::MatrixModelPoseSame { body, position, root }
            }
            TAG_MATRIX_MODEL_POSE_REPEAT => {
                let body = r.u32()?;
                if body == 0 {
                    return Err("invalid model pose repeat".into());
                }
                Update::MatrixModelPoseRepeat { body }
            }
            TAG_MATRIX_MODEL_POSE_REPEAT_BATCH => {
                let count = r.u32()? as usize;
                if count == 0 || count > MAX_POSE_REPEAT_BATCH {
                    return Err(format!("invalid model pose repeat batch count {count}"));
                }
                let bodies = r.u32s(count)?.collect::<Vec<_>>();
                if bodies.contains(&0) {
                    return Err("invalid model pose repeat batch body".into());
                }
                Update::MatrixModelPoseRepeatBatch(bodies)
            }
            TAG_MATRIX_MODEL_POSE_PLACE => {
                let body = r.u32()?;
                let mask = r.u32()?;
                let mut edit = crate::entity_models::PlacementEdit { mask, ..Default::default() };
                for (field, word) in edit.root_words.iter_mut().enumerate() {
                    if mask & (1 << field) != 0 {
                        *word = r.u32()?;
                    }
                }
                for (field, word) in edit.position_words.iter_mut().enumerate() {
                    if mask & (1 << (12 + field)) != 0 {
                        *word = r.u64()?;
                    }
                }
                if body == 0 || !edit.valid() {
                    return Err("invalid model pose placement edit".into());
                }
                Update::MatrixModelPosePlace { body, edit }
            }
            TAG_FIRST_PERSON => {
                let [slot, kind, right] = [r.u32()?, r.u32()?, r.u32()?];
                let [swing, equip] = r.floats()?;
                let using = r.u32()?;
                let [use_ticks, max_use, fov] = r.floats()?;
                let hand = crate::first_person::Hand {
                    slot, kind, right: right != 0, swing, equip, using, use_ticks, max_use, fov,
                    base: glam::Mat4::from_cols_array(&r.floats()?),
                };
                if !hand.valid() {
                    return Err("invalid first-person hand".into());
                }
                Update::FirstPerson(hand)
            }
            TAG_NAMEPLATE => {
                let entity = r.u32()?;
                let mut v = r.u64s(3)?.map(f64::from_bits);
                let plate = crate::entity_text::Nameplate {
                    entity,
                    origin: glam::DVec3::new(v.next().unwrap_or(0.0), v.next().unwrap_or(0.0), v.next().unwrap_or(0.0)),
                    root: glam::Mat4::from_cols_array(&r.floats()?),
                    texture: r.u32()?, sampler: r.u32()?, lightmap: r.floats()?,
                    state: r.draw_state()?, bg_width: f32::from_bits(r.u32()?),
                    glyphs: {
                        let n = r.u32()? as usize;
                        if n > crate::entity_text::MAX_NAMEPLATE_GLYPHS {
                            return Err(format!("nameplate: {n} glyphs over cap"));
                        }
                        let mut glyphs = Vec::with_capacity(n);
                        for _ in 0..n {
                            let (x, y, packed, rgba) = (r.u32()?, r.u32()?, r.u32()?, r.u32()?);
                            glyphs.push(crate::entity_text::NameGlyph {
                                x: f32::from_bits(x), y: f32::from_bits(y), packed, rgba,
                            });
                        }
                        glyphs
                    },
                };
                if !plate.valid() {
                    return Err("invalid nameplate".into());
                }
                Update::Nameplate(Box::new(plate))
            }
            TAG_SELECTION_BOX => {
                let mut v = r.u64s(6)?.map(f64::from_bits);
                let selection = crate::selection_box::SelectionBox {
                    min: glam::DVec3::new(v.next().unwrap_or(0.0), v.next().unwrap_or(0.0), v.next().unwrap_or(0.0)),
                    max: glam::DVec3::new(v.next().unwrap_or(0.0), v.next().unwrap_or(0.0), v.next().unwrap_or(0.0)),
                };
                if !selection.valid() {
                    return Err("invalid selection box".into());
                }
                Update::SelectionBox(selection)
            }
            TAG_WEATHER => {
                let (strength, partial) = (f32::from_bits(r.u32()?), f32::from_bits(r.u32()?));
                let (ticks, radius) = (r.i32()?, r.i32()?);
                let center = glam::IVec3::new(r.i32()?, r.i32()?, r.i32()?);
                let (cur_x, cur_z) = (f64::from_bits(r.u64s(1)?.next().unwrap_or(0)), f64::from_bits(r.u64s(1)?.next().unwrap_or(0)));
                let n = r.u32()? as usize;
                if n > 21 * 21 {
                    return Err(format!("{n} weather columns"));
                }
                let weather = crate::weather::Weather {
                    strength, partial, ticks, radius, center, cur_x, cur_z,
                    columns: r.u32s(n)?.collect(),
                };
                if !weather.valid() {
                    return Err("invalid weather record".into());
                }
                Update::Weather(weather)
            }
            TAG_ENTITY_TEXTURE => {
                let (id, width, height, flags) = (r.u32()?, r.u32()?, r.u32()?, r.u32()?);
                Update::EntityTexture(id, crate::entity_textures::Texture::new(width, height, flags)?)
            }
            TAG_ENTITY_TEXTURE_DATA => {
                let (id, offset, len) = (r.u32()?, r.u32()?, r.u32()? as usize);
                if len > crate::entity_textures::CHUNK_BYTES
                    || u64::from(offset) + len as u64 > crate::entity_textures::MAX_BYTES as u64
                {
                    return Err(format!("entity texture {id}: excessive data range"));
                }
                Update::EntityTextureData(id, offset, r.take(len)?.to_vec())
            }
            TAG_ENTITY_TEXTURE_DELETE => Update::EntityTextureDelete(r.u32()?),
            TAG_ENTITY_TEXTURE_REGION => {
                let (id, x, y, width, height, len) =
                    (r.u32()?, r.u32()?, r.u32()?, r.u32()?, r.u32()?, r.u32()? as usize);
                if len > crate::entity_textures::CHUNK_BYTES {
                    return Err(format!("entity texture region {id}: excessive data"));
                }
                let region = crate::entity_textures::Region { id, x, y, width, height, rgba: r.take(len)?.to_vec() };
                if !region.valid() {
                    return Err(format!("entity texture region {id}: invalid shape"));
                }
                Update::EntityTextureRegion(region)
            }
            TAG_ATLAS_LAYOUT => {
                let (id, width, height, flags, count) =
                    (r.u32()?, r.u32()?, r.u32()?, r.u32()?, r.u32()?);
                if count > 8192 {
                    return Err(format!("atlas layout {id}: too many sprites {count}"));
                }
                let mut sprites = Vec::with_capacity(count as usize);
                for _ in 0..count {
                    let n = r.u32()? as usize;
                    if n == 0 || n > 512 {
                        return Err(format!("atlas layout {id}: bad sprite name len {n}"));
                    }
                    let name = String::from_utf8(r.take(n)?.to_vec())
                        .map_err(|_| format!("atlas layout {id}: bad sprite name"))?;
                    sprites.push(crate::entity_textures::AtlasSprite {
                        name,
                        x: r.u32()?,
                        y: r.u32()?,
                        width: r.u32()?,
                        height: r.u32()?,
                        rotated: r.u32()? != 0,
                    });
                }
                let layout = crate::entity_textures::AtlasLayout { width, height, flags, sprites };
                if !layout.valid() {
                    return Err(format!("atlas layout {id}: invalid shape"));
                }
                Update::AtlasLayout(id, layout)
            }
            TAG_GUI_DRAW => {
                // Validity is enforced where the command is consumed: an unsupported
                // GUI draw must not fail the whole submitted batch.
                Update::GuiDraw(Box::new(gui_draw(r)?))
            }
            TAG_GUI_TEXT => {
                let draw = gui_draw(r)?;
                let n = r.u32()? as usize;
                if n > MAX_GLYPHS {
                    return Err(format!("gui text: {n} glyphs over cap"));
                }
                let mut glyphs = Vec::with_capacity(n);
                for _ in 0..n {
                    let (x, y, cf) = (r.u32()?, r.u32()?, r.u32()?);
                    let (x, y) = (f32::from_bits(x), f32::from_bits(y));
                    if !x.is_finite() || !y.is_finite() {
                        return Err("gui text: non-finite pen".into());
                    }
                    glyphs.push(crate::gui_text::Glyph {
                        x, y, c: cf & 0xffff, flags: cf >> 16,
                    });
                }
                Update::GuiText(Box::new(draw), glyphs)
            }
            TAG_GUI_PANORAMA => {
                let draw = gui_draw(r)?;
                let [timer, width, height] = r.floats()?;
                let params = crate::panorama::Params { timer, width, height };
                if !params.valid() || r.u32()? != 6 {
                    return Err("invalid panorama parameters".into());
                }
                let faces = (0..6).map(|_| r.string()).collect::<Result<Vec<_>, _>>()?;
                Update::GuiPanorama(Box::new(draw), params, faces)
            }
            TAG_GUI_RECTS => {
                let draw = gui_draw(r)?;
                let (kind, n) = (r.u32()?, r.u32()? as usize);
                if !crate::gui_rects::valid_kind(kind) || n > MAX_RECTS {
                    return Err(format!("gui rects: kind {kind}, {n} rects"));
                }
                let mut rects = Vec::with_capacity(n);
                for _ in 0..n {
                    let [x0, y0, x1, y1, z, u0, v0, u1, v1] = r.floats()?;
                    let rect = crate::gui_rects::Rect {
                        pos: [x0, y0, x1, y1], z, uv: [u0, v0, u1, v1], colors: [r.u32()?, r.u32()?],
                    };
                    if !rect.valid() {
                        return Err("gui rects: non-finite rect".into());
                    }
                    rects.push(rect);
                }
                Update::GuiRects(Box::new(draw), kind, rects)
            }
            TAG_FONT_METRICS => {
                let mut char_width = [0i32; 256];
                for w in &mut char_width {
                    *w = r.i32()?;
                }
                let mut glyph_width = Box::new([0u8; 65536]);
                glyph_width.copy_from_slice(r.take(65536)?);
                Update::FontMetrics(Box::new(crate::gui_text::FontMetrics {
                    char_width, glyph_width,
                }))
            }
            TAG_PARTICLES => {
                let draw = gui_draw(r)?;
                let mut basis = [0f32; 9];
                for f in &mut basis {
                    *f = f32::from_bits(r.u32()?);
                }
                if !basis.iter().all(|v| v.is_finite()) {
                    return Err("particles: non-finite basis".into());
                }
                let n = r.u32()? as usize;
                if n > MAX_PARTICLES {
                    return Err(format!("particles: {n} over cap"));
                }
                let mut particles = Vec::with_capacity(n);
                for _ in 0..n {
                    let mut f = [0f32; 14];
                    for v in &mut f {
                        *v = f32::from_bits(r.u32()?);
                    }
                    let lightmap = r.u32()?;
                    if !f.iter().all(|v| v.is_finite()) {
                        return Err("particles: non-finite value".into());
                    }
                    particles.push(crate::gui_particles::Particle {
                        pos: [f[0], f[1], f[2]],
                        scale: f[3], angle: f[4], prev_angle: f[5],
                        uv: [f[6], f[7], f[8], f[9]],
                        rgba: [f[10], f[11], f[12], f[13]],
                        lightmap,
                    });
                }
                Update::Particles(Box::new(draw), crate::gui_particles::Basis {
                    rot: [basis[0], basis[1], basis[2], basis[3], basis[4]],
                    axis: [basis[5], basis[6], basis[7]],
                    partial: basis[8],
                }, particles)
            }
            TAG_FBO_TEXTURE => {
                let (handle, width, height) = (r.u32()?, r.u32()?, r.u32()?);
                Update::FboTexture { handle, width, height }
            }
            TAG_FBO_BEGIN => Update::FboBegin(r.u32()?),
            TAG_FBO_END => Update::FboEnd,
            TAG_GUI_DRAW_SAME => Update::GuiDrawSame(r.u32()?),
            TAG_GUI_CLEAR => {
                let (mask, color_mask, depth_write) = (r.u32()?, r.u32()?, r.u32()?);
                let framebuffer = [r.u32()?, r.u32()?];
                let scissor_enabled = r.u32()?;
                let scissor = [r.i32()?, r.i32()?, r.i32()?, r.i32()?];
                let color = r.floats()?;
                let depth = f32::from_bits(r.u32()?);
                if depth_write > 1 || scissor_enabled > 1 {
                    return Err("gui clear: non-boolean flag".into());
                }
                let clear = crate::gui::Clear {
                    mask, color_mask, depth_write: depth_write == 1,
                    framebuffer, scissor_enabled: scissor_enabled == 1,
                    scissor, color, depth,
                };
                Update::GuiClear(clear)
            }
            TAG_LIST_CALL_SAME => Update::ListCallSame(r.u32()?),
            TAG_STATE_FILE => {
                let id = r.id()?;
                let (flags, map_color, tint) = (r.u32()?, r.u32()?, r.u32()?);
                let tint_kinds = r.u64()?;
                let model = r.string()?;
                let n = r.u32()? as usize;
                if n > 64 {
                    return Err(format!("{n} state file parts"));
                }
                let mut parts = Vec::with_capacity(n);
                for _ in 0..n {
                    let (x, y, uvlock) = (r.u32()?, r.u32()?, r.u32()?);
                    if x >= 360 || y >= 360 || x % 90 != 0 || y % 90 != 0 || uvlock > 1 {
                        return Err("state file part rotation out of range".into());
                    }
                    let path = r.string()?;
                    if !crate::entity_models::valid_asset_path(&path) {
                        return Err(format!("state file: bad path {path}"));
                    }
                    // Forge V1 variant `textures` override map — absent for
                    // vanilla blockstates. Keys/values are texture refs and
                    // may themselves be `#ref` chains resolved at bake time.
                    let ntex = r.u32()? as usize;
                    if ntex > 64 {
                        return Err(format!("{ntex} state part textures"));
                    }
                    let mut textures = Vec::with_capacity(ntex);
                    for _ in 0..ntex {
                        let (k, v) = (r.string()?, r.string()?);
                        if k.len() > 256 || v.len() > 256 {
                            return Err("state part texture entry too long".into());
                        }
                        textures.push((k, v));
                    }
                    parts.push(crate::model_bake::StatePart {
                        path,
                        x: (x / 90) as u8,
                        y: (y / 90) as u8,
                        uvlock: uvlock == 1,
                        textures,
                    });
                }
                let sprites = r.u32()? as usize;
                if sprites > 16 {
                    return Err(format!("{sprites} state sprites"));
                }
                let mut fluid_sprites = Vec::with_capacity(sprites);
                for _ in 0..sprites {
                    fluid_sprites.push([
                        f32::from_bits(r.u32()?), f32::from_bits(r.u32()?),
                        f32::from_bits(r.u32()?), f32::from_bits(r.u32()?),
                    ]);
                }
                Update::StateFile(id, crate::world::StateFileInfo {
                    flags, map_color, tint, tint_kinds, model, parts, sprites: fluid_sprites,
                })
            }
            TAG_MODEL_FILE => {
                let n = r.u32()? as usize;
                if n > 64 {
                    return Err(format!("model file: {n} tint pairs"));
                }
                let mut pairs = Vec::with_capacity(n);
                for _ in 0..n {
                    pairs.push((r.i32()?, r.u32()?));
                }
                let path = r.string().map_err(|e| format!("model file path: {e}"))?;
                if !crate::entity_models::valid_asset_path(&path) {
                    return Err(format!("model file: bad path {path}"));
                }
                Update::ModelFile(crate::model_bake::ModelFile { path, pairs })
            }
            TAG_BLOCK_DAMAGE => {
                let n = r.u32()? as usize;
                if n > 256 {
                    return Err(format!("{n} damaged blocks"));
                }
                let mut damages = Vec::with_capacity(n);
                for _ in 0..n {
                    let pos = r.pos()?;
                    let (stage, state, light, sides) = (r.u32()?, r.id()?, r.u32()?, r.u32()?);
                    if stage >= 10 {
                        return Err(format!("damage stage {stage}"));
                    }
                    damages.push(crate::block_damage::Damage { pos, stage, state, light, sides });
                }
                Update::BlockDamage(damages)
            }
            TAG_CALL_OWNER => Update::CallOwner(r.u32()?),
            TAG_ENTITY_SHADOW => {
                let entity = r.u32()?;
                let mut p = r.u64s(3)?.map(f64::from_bits);
                let origin = glam::DVec3::new(p.next().unwrap_or(0.0), p.next().unwrap_or(0.0), p.next().unwrap_or(0.0));
                let size = f32::from_bits(r.u32()?);
                let texture = r.u32()?;
                let lightmap = [f32::from_bits(r.u32()?), f32::from_bits(r.u32()?)];
                let flags = r.u32()?;
                let count = r.u32()? as usize;
                if count > crate::entity_shadow::MAX_QUADS {
                    return Err(format!("entity {entity}: {count} shadow quads"));
                }
                let mut quads = Vec::with_capacity(count);
                for _ in 0..count {
                    let mut q = r.u32s(6)?.map(f32::from_bits);
                    quads.push(std::array::from_fn(|_| q.next().unwrap_or(0.0)));
                }
                let shadow = crate::entity_shadow::Shadow { entity, origin, size, texture, lightmap, flags, quads };
                if !shadow.valid() {
                    return Err(format!("entity {entity}: invalid shadow"));
                }
                Update::EntityShadow(Box::new(shadow))
            }
            TAG_ENTITY_SHADOW_REPEAT => Update::EntityShadowRepeat(r.u32()?),
            TAG_LIST_CALL_MV => {
                let list = r.u32()?;
                let mut values = r.u32s(16)?.map(f32::from_bits);
                let modelview: [f32; 16] = std::array::from_fn(|_| values.next().unwrap_or(0.0));
                if !modelview.iter().all(|v| v.is_finite()) {
                    return Err(format!("list call {list}: non-finite modelview"));
                }
                Update::ListCallModelview(list, modelview)
            }
            TAG_LIST_CALL | TAG_LIST_CALL_TEX => {
                let (list, texture) = (r.u32()?, r.u32()?);
                let mut f = r.u32s(22)?.map(f32::from_bits);
                let modelview: [f32; 16] = std::array::from_fn(|_| f.next().unwrap_or(0.0));
                let color: [f32; 4] = std::array::from_fn(|_| f.next().unwrap_or(1.0));
                let lightmap: [f32; 2] = std::array::from_fn(|_| f.next().unwrap_or(0.0));
                let sampler = r.u32()?;
                let state = r.draw_state()?;
                let (tex_matrix, scissor, stencil, overlay) = if tag == TAG_LIST_CALL_TEX {
                    let mut t = r.u32s(16)?.map(f32::from_bits);
                    let tex: [f32; 16] = std::array::from_fn(|_| t.next().unwrap_or(0.0));
                    let scissor = (r.u32()? != 0)
                        .then_some([r.i32()?, r.i32()?, r.i32()?, r.i32()?]);
                    let stencil = (r.u32()? != 0)
                        .then_some(std::array::from_fn(|_| r.u32().unwrap_or(0)));
                    // Hurt/death/team tint: unit-1 env INTERPOLATE colour becomes
                    // the overlay; unit 2 re-applies the lightmap, so the shader
                    // still multiplies by it. Java writes flag + 4 floats
                    // unconditionally — consume all 20 bytes regardless of the flag.
                    let overlay_on = r.u32()? != 0;
                    let mut o = r.u32s(4)?.map(f32::from_bits);
                    let overlay: [f32; 4] = std::array::from_fn(|_| o.next().unwrap_or(0.0));
                    let overlay = if overlay_on { overlay } else { [0.0; 4] };
                    (glam::Mat4::from_cols_array(&tex), scissor, stencil, overlay)
                } else {
                    (glam::Mat4::IDENTITY, None, None, [0.0; 4])
                };
                if !crate::entity_textures::valid_sampler(sampler) {
                    return Err("invalid entity draw state".into());
                }
                Update::ListCall(crate::ListCall {
                    list, texture, modelview, color, lightmap, sampler,
                    state, tex_matrix, scissor, stencil, overlay,
                })
            }
            TAG_SECTION_LIGHT => {
                let pos = r.pos()?;
                let _has_sky = r.u32()?;
                let block_pairs = r.u32()? as usize;
                let sky_pairs = r.u32()? as usize;
                if block_pairs > 2048 || sky_pairs > 2048 {
                    return Err(format!("section {pos}: {block_pairs}/{sky_pairs} light runs"));
                }
                // (value, count) pairs expand into the block and sky 2048-byte
                // halves; an absent half (0 pairs) stays zero. Light nibble
                // arrays are mostly uniform runs, so this replaces a fixed 4 KiB
                // copy with a few dozen bytes on typical sections.
                let mut light = Box::new([0u8; 4096]);
                let mut start = 0usize;
                for (pairs, end) in [(block_pairs, 2048usize), (sky_pairs, 4096usize)] {
                    let mut half = start;
                    for _ in 0..pairs {
                        let bytes = r.take(2)?;
                        let (v, n) = (bytes[0], bytes[1] as usize);
                        if half + n > end {
                            return Err(format!("section {pos}: light run overruns half"));
                        }
                        light[half..half + n].fill(v);
                        half += n;
                    }
                    if pairs > 0 && half != end {
                        return Err(format!("section {pos}: light half ended at {half} of {end}"));
                    }
                    start = end;
                }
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
                    // `cell | tintIndex << 12`: the index selects which slot of the
                    // state's tint kinds this colour answers.
                    if cell as usize >= (SECTION_VOLUME | 15 << 12) {
                        return Err(format!("section {pos}: bad tint cell {cell}"));
                    }
                    cells.push((cell as u16, rgb & 0xFF_FFFF));
                }
                Update::Tints(pos, cells)
            }
            TAG_LIGHT_OVERRIDES => {
                let pos = r.pos()?;
                let n = r.u32()? as usize;
                if n > SECTION_VOLUME {
                    return Err(format!("section {pos}: {n} light overrides"));
                }
                let raw: Vec<u32> = r.u32s(n * 8)?.collect();
                let mut cells = Vec::with_capacity(n);
                for rec in raw.as_chunks::<8>().0 {
                    let cell = rec[0];
                    if cell as usize >= SECTION_VOLUME {
                        return Err(format!("section {pos}: bad light override cell {cell}"));
                    }
                    cells.push((cell as u16, rec[1..8].try_into().unwrap()));
                }
                Update::LightOverrides(pos, cells)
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
            TAG_CELL_QUADS => {
                let pos = r.pos()?;
                let n = r.u32()? as usize;
                if n > SECTION_VOLUME {
                    return Err(format!("section {pos}: {n} cell quad entries"));
                }
                let mut cells = Vec::with_capacity(n);
                for _ in 0..n {
                    let (cell, qn) = (r.u32()? as usize, r.u32()? as usize);
                    if cell >= SECTION_VOLUME || qn > 1024 {
                        return Err(format!("section {pos}: cell {cell} quad count {qn}"));
                    }
                    cells.push((cell as u16, state_quads(r, qn)?));
                }
                Update::CellQuads(pos, cells)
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
            tag => return Err(format!("unknown record tag {tag}")),
        };
        Ok(update)
}

/// The 900-byte GUI draw body shared by `TAG_GUI_DRAW` and `TAG_GUI_TEXT`
/// (which leaves `mesh` 0 — the caller assigns the generated text mesh).
fn gui_draw(r: &mut Reader) -> Result<crate::gui::Draw, String> {
    let (mesh, flags, fw, fh) = (r.u32()?, r.u32()?, r.u32()?, r.u32()?);
    let viewport = [r.i32()?, r.i32()?, r.i32()?, r.i32()?];
    let scissor = [r.i32()?, r.i32()?, r.i32()?, r.i32()?];
    let depth_range = r.floats()?;
    let projection = r.floats()?;
    let modelview = r.floats()?;
    let color = r.floats()?;
    let normal = r.floats()?;
    let light0 = r.floats()?;
    let light1 = r.floats()?;
    let diffuse0 = r.floats()?;
    let diffuse1 = r.floats()?;
    let ambient = r.floats()?;
    let emission = r.floats()?;
    let state = r.draw_state()?;
    let mut stages: [crate::gui::TextureStage; 3] = Default::default();
    for stage in &mut stages {
        let (texture, sampler, flags) = (r.u32()?, r.u32()?, r.u32()?);
        let matrix = r.floats()?;
        let coords = r.floats()?;
        let (mode, combine_rgb, combine_alpha) = (r.u32()?, r.u32()?, r.u32()?);
        let mut source_rgb = [0; 3];
        let mut source_alpha = [0; 3];
        let mut operand_rgb = [0; 3];
        let mut operand_alpha = [0; 3];
        for v in &mut source_rgb { *v = r.u32()?; }
        for v in &mut source_alpha { *v = r.u32()?; }
        for v in &mut operand_rgb { *v = r.u32()?; }
        for v in &mut operand_alpha { *v = r.u32()?; }
        let (rgb_scale, alpha_scale) = (r.u32()?, r.u32()?);
        let stage_color = r.floats()?;
        *stage = crate::gui::TextureStage {
            texture, sampler, flags, matrix, coords,
            mode, combine_rgb, combine_alpha,
            source_rgb, source_alpha, operand_rgb, operand_alpha,
            rgb_scale, alpha_scale, color: stage_color,
        };
    }
    Ok(crate::gui::Draw {
        mesh, flags, framebuffer: [fw, fh], viewport, scissor, depth_range,
        projection, modelview, color, normal,
        light0, light1, diffuse0, diffuse1, ambient, emission,
        state, stages,
    })
}

/// `n` quad records (`TAG_STATE_DEF`/`TAG_CELL_QUADS` share the layout): header
/// `{side+1 | face+1 << 8 | flags << 16}` then four `{x, y, z, u, v, rgba}` ints.
fn state_quads(r: &mut Reader, n: usize) -> Result<Vec<crate::world::StateQuad>, String> {
    let mut quads = Vec::with_capacity(n);
    for _ in 0..n {
        let header = r.u32()?;
        let (side, face, qf) = (header & 0xFF, (header >> 8) & 0xFF, header >> 16);
        if side > 6 || face > 6 {
            return Err("state quad side/face out of range".into());
        }
        let cull = (side != 0).then(|| crate::world::Dir::ALL[(side - 1) as usize]);
        let face_d = (face != 0).then(|| crate::world::Dir::ALL[(face - 1) as usize]);
        // Byte 3: bake-time BlockRenderLayer ordinal+1, 0 = inherit state layer.
        let layer = match (header >> 24) & 0xFF {
            0 => None,
            1 => Some(0),
            2 => Some(128),
            3 => Some(255),
            4 => Some(crate::world::TRANSLUCENT_LAYER),
            n => return Err(format!("state quad layer {n} out of range")),
        };
        let (mut pos, mut uv, mut color) = ([glam::Vec3::ZERO; 4], [[0.0; 2]; 4], [0; 4]);
        for v in 0..4 {
            pos[v] = glam::Vec3::new(f32::from_bits(r.u32()?), f32::from_bits(r.u32()?), f32::from_bits(r.u32()?));
            uv[v] = [f32::from_bits(r.u32()?), f32::from_bits(r.u32()?)];
            color[v] = r.u32()?;
        }
        quads.push(crate::world::StateQuad {
            pos, uv, color, cull, face: face_d,
            diffuse: qf & 1 != 0,
            opaque: qf & 2 != 0,
            tinted: qf & 4 != 0,
            tint_index: ((qf >> 3) & 15) as u8,
            layer,
        });
    }
    Ok(quads)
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
    // The longs may be run-length encoded (format 1: `(u32 len, u64 value)`
    // pairs summing to `long_count`) — dense sections pack to one repeated
    // long, so the pairs are far smaller than the raw array.
    let longs: Vec<u64> = match r.u32()? {
        0 => r.u64s(long_count)?.collect(),
        1 => {
            let runs = r.u32()? as usize;
            if runs == 0 || runs > long_count {
                return Err(format!("section {pos}: {runs} runs for {long_count} longs"));
            }
            let mut longs = Vec::with_capacity(long_count);
            for _ in 0..runs {
                let len = r.u32()? as usize;
                let value = r.u64()?;
                if len == 0 || len > long_count - longs.len() {
                    return Err(format!("section {pos}: run of {len} overflows {long_count} longs"));
                }
                longs.resize(longs.len() + len, value);
            }
            if longs.len() != long_count {
                return Err(format!(
                    "section {pos}: {} decoded longs, expected {long_count}",
                    longs.len()
                ));
            }
            longs
        }
        format => return Err(format!("section {pos}: bad longs format {format}")),
    };
    let blocks = match layout {
        // Sequential decode: one long at a time, shift+mask per cell — the
        // random-access form needed a real `i / per_long` division per cell.
        Layout::Padded => {
            let per_long = 64 / width;
            let mask = (1u64 << width) - 1;
            let indices = longs.iter().flat_map(move |&long| {
                (0..per_long).map(move |k| ((long >> (k * width)) & mask) as usize)
            });
            Blocks::from_palette(palette, indices)
        }
        // Straddling is already shift-only per cell (÷64 / %64 are power-of-2).
        Layout::Straddling => {
            Blocks::from_palette(palette, (0..SECTION_VOLUME).map(|i| bit_array_get(&longs, width, layout, i)))
        }
    };
    Ok(Update::Section(pos, blocks))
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

    /// A valid `gui_draw` body (904 bytes) — `Draw::default()`-equivalent
    /// values so `Draw::valid` holds for downstream consumers.
    fn gui_draw_body(mesh: u32) -> Vec<u8> {
        const IDENT: [f32; 16] = [
            1.0, 0.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0,
            0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 0.0, 1.0,
        ];
        fn u32s(p: &mut Vec<u8>, v: &[u32]) { v.iter().for_each(|x| p.extend_from_slice(&x.to_le_bytes())); }
        fn i32s(p: &mut Vec<u8>, v: &[i32]) { v.iter().for_each(|x| p.extend_from_slice(&x.to_le_bytes())); }
        fn f32s(p: &mut Vec<u8>, v: &[f32]) { v.iter().for_each(|x| p.extend_from_slice(&x.to_le_bytes())); }
        let mut p = Vec::with_capacity(904);
        u32s(&mut p, &[mesh, 0, 854, 480]);
        i32s(&mut p, &[0, 0, 854, 480]);
        i32s(&mut p, &[0; 4]);
        f32s(&mut p, &[0.0, 1.0]);
        f32s(&mut p, &IDENT);
        f32s(&mut p, &IDENT);
        f32s(&mut p, &[1.0; 4]);
        f32s(&mut p, &[0.0, 0.0, 1.0, 0.0]);
        for _ in 0..6 {
            f32s(&mut p, &[0.0; 4]);
        }
        u32s(&mut p, &[0, 515]);
        u32s(&mut p, &[770, 771, 1, 0, 32774, 32774]);
        u32s(&mut p, &[516]);
        f32s(&mut p, &[0.1]);
        f32s(&mut p, &[0.0; 4]);
        f32s(&mut p, &[0.0; 2]);
        for _ in 0..3 {
            u32s(&mut p, &[0, 0, 0]);
            f32s(&mut p, &IDENT);
            f32s(&mut p, &[0.0, 0.0, 0.0, 1.0]);
            u32s(&mut p, &[8448, 8448, 8448]);
            u32s(&mut p, &[5890, 34168, 34166]);
            u32s(&mut p, &[5890, 34168, 34166]);
            u32s(&mut p, &[768, 768, 770]);
            u32s(&mut p, &[770, 770, 770]);
            u32s(&mut p, &[1, 1]);
            f32s(&mut p, &[0.0; 4]);
        }
        debug_assert_eq!(p.len(), 904);
        p
    }

    #[test]
    fn gui_state_refs_expand_to_the_full_record() {
        // A rect run as Java would send it in full: draw body (mesh 0) + kind, n, one rect.
        let mut tail = Vec::new();
        for word in [crate::gui_rects::TEXTURED, 1] {
            tail.extend_from_slice(&word.to_le_bytes());
        }
        for f in [1.0f32, 2.0, 3.0, 4.0, 0.0, 0.0, 0.0, 1.0, 1.0] {
            tail.extend_from_slice(&f.to_le_bytes());
        }
        tail.extend_from_slice(&[0; 8]);
        let body = gui_draw_body(0);
        let full = [body.clone(), tail.clone()].concat();

        let mut states = GuiStates::default();
        let mut def = 7u32.to_le_bytes().to_vec();
        def.extend_from_slice(&body[4..]);
        // Java zeroes the per-draw range in definitions; the reference restores it.
        def[4 + GUI_REF_PER_DRAW.start..4 + GUI_REF_PER_DRAW.end].fill(0);
        assert_eq!(states.expand(TAG_GUI_STATE_DEF, &def).unwrap(), None);
        let mut reference = Vec::new();
        for word in [TAG_GUI_RECTS, 7, 0] {
            reference.extend_from_slice(&word.to_le_bytes());
        }
        // The per-draw modelview/colour ride the reference (body = mesh word + state).
        reference.extend_from_slice(&body[4 + GUI_REF_PER_DRAW.start..4 + GUI_REF_PER_DRAW.end]);
        reference.extend_from_slice(&tail);
        let (tag, expanded) = states.expand(TAG_GUI_REF, &reference).unwrap().unwrap();
        assert_eq!((tag, &expanded), (TAG_GUI_RECTS, &full));
        assert!(matches!(decode_record(tag, &expanded), Ok(Update::GuiRects(_, _, rects)) if rects.len() == 1));
        // Undefined ids and non-GUI inner tags are rejected, not guessed.
        reference[4..8].copy_from_slice(&8u32.to_le_bytes());
        assert!(states.expand(TAG_GUI_REF, &reference).is_err());
        reference[0..4].copy_from_slice(&TAG_FRAME.to_le_bytes());
        reference[4..8].copy_from_slice(&7u32.to_le_bytes());
        assert!(states.expand(TAG_GUI_REF, &reference).is_err());
    }

    #[test]
    fn font_metrics_record_carries_both_metric_arrays() {
        let mut payload = Vec::with_capacity(1024 + 65536);
        for i in 0..256i32 {
            payload.extend_from_slice(&(i * 3).to_le_bytes());
        }
        for i in 0..65536 {
            payload.push((i % 251) as u8);
        }
        let bytes = rec(TAG_FONT_METRICS, payload);
        let [Update::FontMetrics(ref m)] = decode(&bytes).unwrap()[..] else { panic!("expected font metrics") };
        assert_eq!(m.char_width[255], 255 * 3);
        assert_eq!(m.glyph_width[65535], (65535 % 251) as u8);
        assert!(decode(&bytes[..bytes.len() - 1]).is_err(), "truncated metrics rejected");
    }

    #[test]
    fn gui_text_record_decodes_draw_and_glyph_triples() {
        let mut payload = gui_draw_body(0);
        let packed = |c: u32, flags: u32| (flags << 16) | c;
        for (x, y, cf) in [(10.5f32, 20.25f32, packed(0x41, 1)), (-3.0f32, 7.0f32, packed(0x1234, 2))] {
            payload.extend_from_slice(&x.to_bits().to_le_bytes());
            payload.extend_from_slice(&y.to_bits().to_le_bytes());
            payload.extend_from_slice(&cf.to_le_bytes());
        }
        payload.splice(904..904, 2u32.to_le_bytes()); // glyph count after the draw body
        let bytes = rec(TAG_GUI_TEXT, payload);
        let [Update::GuiText(ref draw, ref glyphs)] = decode(&bytes).unwrap()[..] else { panic!("expected gui text") };
        // mesh arrives 0 — the renderer assigns the generated mesh — so
        // validate the rest of the record as it would after assignment.
        assert!(!draw.valid() && { let mut d = draw.clone(); d.mesh = 9; d.valid() });
        assert_eq!(glyphs.len(), 2);
        assert_eq!((glyphs[0].x, glyphs[0].y, glyphs[0].c, glyphs[0].flags), (10.5, 20.25, 0x41, 1));
        assert_eq!((glyphs[1].x, glyphs[1].y, glyphs[1].c, glyphs[1].flags), (-3.0, 7.0, 0x1234, 2));
        // Non-finite pens and over-cap counts are rejected.
        let mut bad = bytes.clone();
        bad[8 + 904 + 4..8 + 904 + 8].copy_from_slice(&f32::NAN.to_bits().to_le_bytes());
        assert!(decode(&bad).is_err());
        let mut cap = gui_draw_body(0);
        cap.extend_from_slice(&(MAX_GLYPHS as u32 + 1).to_le_bytes());
        assert!(decode(&rec(TAG_GUI_TEXT, cap)).is_err());
    }

    #[test]
    fn particle_record_decodes_basis_and_particle_fields() {
        let mut payload = gui_draw_body(0);
        let basis = [1.0f32, 1.0, 0.0, 0.0, 0.0, 0.0, 0.0, -1.0, 0.5];
        for f in basis {
            payload.extend_from_slice(&f.to_bits().to_le_bytes());
        }
        payload.extend_from_slice(&1u32.to_le_bytes());
        let p = [10.0f32, 20.0, 30.0, 2.0, 0.5, 0.4, 0.25, 0.5, 0.75, 1.0, 0.1, 0.2, 0.3, 0.4];
        for f in p {
            payload.extend_from_slice(&f.to_bits().to_le_bytes());
        }
        payload.extend_from_slice(&0x00f0_00e0u32.to_le_bytes());
        let bytes = rec(TAG_PARTICLES, payload);
        let [Update::Particles(ref draw, ref b, ref particles)] = decode(&bytes).unwrap()[..]
            else { panic!("expected particles") };
        assert!(!draw.valid() && { let mut d = draw.clone(); d.mesh = 9; d.valid() });
        assert_eq!(b.rot, [1.0, 1.0, 0.0, 0.0, 0.0]);
        assert_eq!(b.axis, [0.0, 0.0, -1.0]);
        assert_eq!(b.partial, 0.5);
        assert_eq!(particles.len(), 1);
        let q = particles[0];
        assert_eq!(q.pos, [10.0, 20.0, 30.0]);
        assert_eq!((q.scale, q.angle, q.prev_angle), (2.0, 0.5, 0.4));
        assert_eq!(q.uv, [0.25, 0.5, 0.75, 1.0]);
        assert_eq!(q.rgba, [0.1, 0.2, 0.3, 0.4]);
        assert_eq!(q.lightmap, 0x00f0_00e0);
        // Non-finite basis/particle values and over-cap counts are rejected.
        let mut bad = bytes.clone();
        bad[8 + 904..8 + 908].copy_from_slice(&f32::NAN.to_bits().to_le_bytes());
        assert!(decode(&bad).is_err());
        let mut bad2 = bytes.clone();
        bad2[8 + 904 + 40..8 + 904 + 44].copy_from_slice(&f32::NAN.to_bits().to_le_bytes());
        assert!(decode(&bad2).is_err());
        let mut cap = gui_draw_body(0);
        for f in basis {
            cap.extend_from_slice(&f.to_bits().to_le_bytes());
        }
        cap.extend_from_slice(&(MAX_PARTICLES as u32 + 1).to_le_bytes());
        assert!(decode(&rec(TAG_PARTICLES, cap)).is_err());
    }

    #[test]
    fn entity_texture_records_decode_in_order() {
        let mut data = Out::default().u32s(&[7, 0, 8]).0;
        data.extend([255, 0, 128, 255, 0, 255, 0, 0]);
        let bytes = stream(&[
            rec(TAG_ENTITY_TEXTURE, Out::default().u32s(&[7, 2, 1, 9]).0),
            rec(TAG_ENTITY_TEXTURE_DATA, data),
            rec(TAG_ENTITY_TEXTURE_DELETE, Out::default().u32s(&[7]).0),
        ]);
        let updates = decode(&bytes).unwrap();
        let [Update::EntityTexture(7, texture), Update::EntityTextureData(7, 0, rgba), Update::EntityTextureDelete(7)] = updates.as_slice() else {
            panic!("expected ordered texture records");
        };
        assert_eq!((texture.width, texture.height, texture.flags), (2, 1, 9));
        assert!(texture.rgba.is_empty());
        assert_eq!(rgba, &[255, 0, 128, 255, 0, 255, 0, 0]);
        // Record boundaries: 24 (texture), 52 (texture + data).
        for end in 1..bytes.len() {
            if end != 24 && end != 52 {
                assert!(decode(&bytes[..end]).is_err(), "truncated texture record at {end}");
            }
        }
    }

    #[test]
    fn malformed_entity_textures_are_rejected_before_copying() {
        for (width, height, flags) in [(0, 1, 0), (1, 0, 0), (4097, 1, 0), (u32::MAX, u32::MAX, 0), (1, 1, 256)] {
            let bytes = rec(TAG_ENTITY_TEXTURE, Out::default().u32s(&[7, width, height, flags]).0);
            assert!(decode(&bytes).is_err());
        }
        for (offset, len) in [(0, u32::MAX), (u32::MAX, 4), (0, (1 << 20) + 1), (4096 * 4096 * 4, 4)] {
            let bytes = rec(TAG_ENTITY_TEXTURE_DATA, Out::default().u32s(&[7, offset, len]).0);
            assert!(decode(&bytes).err().unwrap().contains("excessive data range"));
        }
    }

    #[test]
    #[ignore = "run Gradle entityBridgeCheck first"]
    fn texture_region_java_fixture_decodes() {
        let bytes = std::fs::read(concat!(env!("CARGO_MANIFEST_DIR"), "/../build/bridge-check/texture-region.bin")).unwrap();
        let updates = decode(&bytes).unwrap();
        let [Update::EntityTextureRegion(region)] = updates.as_slice() else {
            panic!("fixture is exactly one region record")
        };
        assert_eq!((region.id, region.x, region.y, region.width, region.height),
            (9002, 1, 1, 2, 1));
        assert_eq!(region.rgba, [64, 32, 16, 128, 1, 2, 3, 255]);
    }

    #[test]
    fn texture_region_rejects_malformed() {
        // Header with a length that doesn't match the dimensions.
        let mut bad_len = Out::default().u32s(&[7, 0, 0, 2, 1, 12]).0;
        bad_len.extend([0; 12]);
        assert!(decode(&rec(TAG_ENTITY_TEXTURE_REGION, bad_len)).is_err(), "wrong byteLen rejected");
        // Truncated payload.
        let short = Out::default().u32s(&[7, 0, 0, 2, 1, 8]).0;
        assert!(decode(&rec(TAG_ENTITY_TEXTURE_REGION, short)).is_err());
        // Out-of-bounds rectangle (x + width > MAX_SIDE).
        let mut oob = Out::default().u32s(&[7, 4096, 0, 2, 1, 8]).0;
        oob.extend([0; 8]);
        assert!(decode(&rec(TAG_ENTITY_TEXTURE_REGION, oob)).is_err(), "out-of-bounds rejected");
        // Zero id.
        let mut zero = Out::default().u32s(&[0, 0, 0, 1, 1, 4]).0;
        zero.extend([0; 4]);
        assert!(decode(&rec(TAG_ENTITY_TEXTURE_REGION, zero)).is_err(), "zero id rejected");
    }

    #[test]
    fn entity_list_reset_and_frame_end_records_decode() {
        let bytes = stream(&[
            rec(TAG_GL_LIST_RESET, Out::default().u32s(&[123]).0),
            rec(TAG_FRAME_END, Vec::new()),
        ]);
        let updates = decode(&bytes).unwrap();
        assert!(matches!(updates.as_slice(), [Update::GlListReset(123), Update::FrameEnd]));
        assert!(decode(&bytes[..7]).is_err());
    }

    #[test]
    fn world_unload_is_distinct_from_mirror_reset() {
        let bytes = stream(&[
            rec(TAG_RESET, Vec::new()),
            rec(TAG_UNLOAD_WORLD, Vec::new()),
            rec(TAG_RESET, Vec::new()),
        ]);
        assert!(matches!(decode(&bytes).unwrap().as_slice(), [Update::Reset, Update::UnloadWorld, Update::Reset]));
        assert!(decode(&bytes[..7]).is_err());
    }

    #[test]
    fn ambient_occlusion_record_roundtrip_and_validation() {
        let bytes = stream(&[
            rec(TAG_AMBIENT_OCCLUSION, Out::default().u32s(&[1]).0),
            rec(TAG_AMBIENT_OCCLUSION, Out::default().u32s(&[0]).0),
        ]);
        assert!(matches!(decode(&bytes).unwrap().as_slice(),
            [Update::AmbientOcclusion(true), Update::AmbientOcclusion(false)]));
        let on = Out::default().u32s(&[2]).0;
        assert!(decode(&rec(TAG_AMBIENT_OCCLUSION, on)).is_err(), "values > 1 rejected");
        assert!(decode(&rec(TAG_AMBIENT_OCCLUSION, Vec::new())).is_err(), "truncated record rejected");
    }

    #[test]
    fn terrain_sampler_record_roundtrip_and_validation() {
        let mut out = Out::default().u32s(&[1, 9986, 9728]);
        for v in [0.0f32, 4.0, 0.5] {
            out.0.extend(v.to_bits().to_le_bytes());
        }
        out.0.extend(4u32.to_le_bytes());
        out.0.extend(16.0f32.to_bits().to_le_bytes());
        let updates = decode(&rec(TAG_TERRAIN_SAMPLER, out.0)).unwrap();
        let [Update::TerrainSampler(layer, state)] = updates.as_slice() else { panic!("one record") };
        assert_eq!(*layer, 1);
        assert_eq!((state.min_filter, state.mag_filter, state.lod_bias, state.max_level, state.aniso), (9986, 9728, 0.5, 4, 16.0));
        assert!(decode(&rec(TAG_TERRAIN_SAMPLER, Out::default().u32s(&[4, 9728, 9728, 0, 0, 0, 0, 1]).0)).is_err(), "layer > 3 rejected");
        assert!(decode(&rec(TAG_TERRAIN_SAMPLER, Out::default().u32s(&[0, 0, 9728, 0, 0, 0, 0, 1]).0)).is_err(), "filter 0 rejected");
        assert!(decode(&rec(TAG_TERRAIN_SAMPLER, Out::default().u32s(&[0, 9728, 9728, 0, 0, f32::NAN.to_bits(), 0, 1]).0)).is_err(), "NaN bias rejected");
        assert!(decode(&rec(TAG_TERRAIN_SAMPLER, Out::default().u32s(&[0, 9728, 9728, 0, 0, 0, 0]).0)).is_err(), "truncated rejected");
        assert!(decode(&rec(TAG_TERRAIN_SAMPLER, Out::default().u32s(&[0, 9728, 9728, 0, 0, 0, 0, 0]).0)).is_err(), "aniso 0 rejected");
    }

    #[test]
    #[ignore = "run Gradle entityBridgeCheck first"]
    fn terrain_samplers_java_fixture_decodes() {
        let bytes = std::fs::read(concat!(env!("CARGO_MANIFEST_DIR"), "/../build/bridge-check/terrain-samplers.bin")).unwrap();
        let updates = decode(&bytes).unwrap();
        assert_eq!(updates.len(), 5);
        let [Update::TerrainSampler(0, s)] = &updates[..1] else { panic!() };
        assert_eq!((s.min_filter, s.max_lod, s.max_level), (9728, 4.0, 4));
        let Update::TerrainSampler(1, s1) = updates[1] else { panic!() };
        assert_eq!(s1.min_filter, 9986);
        let Update::TerrainSampler(0, s4) = updates[4] else { panic!() };
        assert_eq!((s4.min_filter, s4.mag_filter, s4.min_lod, s4.max_lod, s4.lod_bias, s4.max_level, s4.aniso), (9984, 9729, 1.0, 2.0, 1.5, 2, 2.0));
    }

    #[test]
    #[ignore = "run Gradle entityBridgeCheck first"]
    fn ambient_occlusion_java_fixture_decodes() {
        let bytes = std::fs::read(concat!(env!("CARGO_MANIFEST_DIR"), "/../build/bridge-check/ambient-occlusion.bin")).unwrap();
        assert!(matches!(decode(&bytes).unwrap().as_slice(),
            [Update::AmbientOcclusion(true), Update::AmbientOcclusion(false)]));
    }

    #[test]
    fn entity_vertex_element_count_is_bounded_before_allocation() {
        let bytes = rec(TAG_GL_LIST, Out::default().u32s(&[1, 7, 4, 24, u32::MAX]).0);
        assert!(decode(&bytes).err().unwrap().contains("vertex elements"));
    }

    #[test]
    fn entity_frame_camera_and_call_roundtrip() {
        let mut frame = Out::default().u32s(&[42, 35f32.to_bits(), (-20f32).to_bits()]).0;
        for value in [30_000_000.25f64, 65.5, -30_000_000.75] {
            frame.extend(value.to_le_bytes());
        }
        let view = crate::camera::view_rotation(35.0, -20.0);
        for value in view.to_cols_array() {
            frame.extend(value.to_le_bytes());
        }
        let mut call = Out::default().u32s(&[7, 9]).0;
        for value in glam::Mat4::IDENTITY.to_cols_array().into_iter().chain([1.0, 0.5, 0.25, 1.0, 80.0, 240.0]) {
            call.extend(value.to_le_bytes());
        }
        call.extend(Out::default().u32s(&[3, 54, 515, 770, 771, 1, 0, 32774, 32774, 516, 0.1f32.to_bits(), 0, 0, 0, 0, 0, 0]).0);
        let mut bytes = stream(&[rec(TAG_FRAME, frame), rec(TAG_LIST_CALL, call), rec(TAG_FRAME_END, Vec::new())]);
        let updates = decode(&bytes).unwrap();
        let [Update::FrameBegin(camera), Update::ListCall(call), Update::FrameEnd] = updates.as_slice() else {
            panic!("expected a complete entity frame");
        };
        assert_eq!(camera.eye, glam::DVec3::new(30_000_000.25, 65.5, -30_000_000.75));
        assert_eq!((camera.yaw, camera.pitch), (35.0, -20.0));
        assert_eq!(camera.view, view);
        assert_eq!(call.list, 7);
        assert_eq!(call.texture, 9);
        assert_eq!(call.modelview, glam::Mat4::IDENTITY.to_cols_array());
        assert_eq!(call.color, [1.0, 0.5, 0.25, 1.0]);
        assert_eq!(call.lightmap, [80.0, 240.0]);
        assert_eq!(call.sampler, 3);
        assert_eq!(call.state.flags, 54);
        assert_eq!(call.state.alpha_ref, 0.1);
        for end in 1..108 {
            assert!(decode(&bytes[..end]).is_err(), "truncated frame at {end}");
        }
        for offset in [12, 16, 44, 212, 216, 220, 224, 248] {
            let mut bad = bytes.clone();
            bad[offset..offset + 4].copy_from_slice(&u32::MAX.to_le_bytes());
            assert!(decode(&bad).is_err(), "malformed draw state at {offset}");
        }
        for offset in [56, 72, 88, 92, 96, 100, 104] {
            let mut bad = bytes.clone();
            bad[offset..offset + 4].copy_from_slice(&2.0f32.to_le_bytes());
            assert!(decode(&bad).is_err(), "nonlinear or translated camera at {offset}");
        }
        bytes[44..108].fill(0);
        assert!(decode(&bytes).is_err());
    }

    #[test]
    fn list_call_tex_decodes_with_zero_overlay_flag() {
        // TAG_LIST_CALL_TEX with envTint=0: Java still writes the four overlay
        // floats after the flag — the decoder must consume them.
        let mut call = Out::default().u32s(&[7, 9]).0;
        for value in glam::Mat4::IDENTITY.to_cols_array().into_iter().chain([1.0, 0.5, 0.25, 1.0, 80.0, 240.0]) {
            call.extend(value.to_le_bytes());
        }
        call.extend(Out::default().u32s(&[3, 54, 515, 770, 771, 1, 0, 32774, 32774, 516, 0.1f32.to_bits(), 0, 0, 0, 0, 0, 0]).0);
        // tex_matrix[16]: non-identity (why the record is tag 41), then
        // scissor flag + box, stencil flag + 14 ints, overlay flag + 4 floats.
        for value in glam::Mat4::from_scale(glam::Vec3::splat(2.0)).to_cols_array() {
            call.extend(value.to_le_bytes());
        }
        call.extend(Out::default().u32s(&[0, 0, 0, 0, 0]).0);
        call.extend(Out::default().u32s(&[0; 15]).0);
        call.extend(Out::default().u32s(&[0, 0, 0, 0, 0]).0);
        let bytes = stream(&[rec(TAG_LIST_CALL_TEX, call), rec(TAG_FRAME_END, Vec::new())]);
        let [Update::ListCall(call), Update::FrameEnd] = decode(&bytes).unwrap()[..] else {
            panic!("expected a tex call plus frame end");
        };
        assert_eq!(call.tex_matrix, glam::Mat4::from_scale(glam::Vec3::splat(2.0)));
        assert_eq!(call.overlay, [0.0; 4]);
        assert!(call.scissor.is_none() && call.stencil.is_none());

        // envTint=1: the overlay floats carry the env colour through.
        let mut tinted = bytes.clone();
        let overlay_flag = 8 + 8 + 88 + 4 + 64 + 64 + 20 + 60;
        tinted[overlay_flag..overlay_flag + 4].copy_from_slice(&1u32.to_le_bytes());
        for (i, value) in [0.4f32, 0.2, 0.1, 1.0].into_iter().enumerate() {
            tinted[overlay_flag + 4 + 4 * i..overlay_flag + 8 + 4 * i].copy_from_slice(&value.to_le_bytes());
        }
        let [Update::ListCall(call), Update::FrameEnd] = decode(&tinted).unwrap()[..] else {
            panic!("expected a tex call plus frame end");
        };
        assert_eq!(call.overlay, [0.4, 0.2, 0.1, 1.0]);
    }

    #[test]
    fn matrix_model_pose_wire_layout_and_validation() {
        let mut bytes = vec![0u8; 328];
        let mut word = |offset: usize, value: u32| bytes[offset..offset + 4].copy_from_slice(&value.to_le_bytes());
        for (offset, value) in [(0, TAG_MATRIX_MODEL_POSE), (4, 320), (8, 101), (12, 42), (16, 77), (108, 7),
            (140, 54), (144, 515), (148, 770), (152, 771), (156, 1),
            (164, 32774), (168, 32774), (172, 516), (284, 1), (324, 1)] {
            word(offset, value);
        }
        for offset in [44, 64, 84, 104, 116, 120, 124, 128, 312, 316, 320] {
            word(offset, 1f32.to_bits());
        }
        // Material tex_matrix (220..284): identity — the draw carries the
        // glint/portal texture transform verbatim.
        for offset in [220, 240, 260, 280] {
            word(offset, 1f32.to_bits());
        }
        word(176, 0.1f32.to_bits());
        let [Update::MatrixModelPose(body, ref pose, matrix)] = decode(&bytes).unwrap()[..] else { panic!("expected matrix pose") };
        assert_eq!(body, 77);
        assert_eq!(pose.model, 101);
        assert_eq!(pose.entity, 42);
        assert_eq!(pose.parts.len(), 1);
        assert_eq!(matrix, glam::Mat4::IDENTITY);
        assert_eq!(pose.material.tex_matrix, glam::Mat4::IDENTITY);
        for end in 1..bytes.len() {
            assert!(decode(&bytes[..end]).is_err(), "truncated matrix pose at {end}");
        }
        for (offset, value) in [(44, f32::NAN.to_bits()), (56, 1f32.to_bits()), (72, 1f32.to_bits()),
            (88, 1f32.to_bits()), (104, 0), (284, 0), (220, f32::NAN.to_bits())] {
            let mut invalid = bytes.clone();
            invalid[offset..offset + 4].copy_from_slice(&value.to_le_bytes());
            assert!(decode(&invalid).is_err(), "invalid matrix pose field at {offset}");
        }
    }

    #[test]
    fn shared_material_pose_wire_layout_and_validation() {
        let mut payload = Out::default().u32s(&[7, 9, 101, 42]).0;
        for value in [1.0f64, 2.0, 3.0] {
            payload.extend(value.to_le_bytes());
        }
        for i in 0..16 {
            payload.extend(if i % 5 == 0 { 1f32.to_bits() } else { 0 }.to_le_bytes());
        }
        payload.extend(1u32.to_le_bytes());
        for value in [1.0f32, 2.0, 3.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0] {
            payload.extend(value.to_le_bytes());
        }
        payload.extend(1u32.to_le_bytes());
        assert_eq!(payload.len(), 148);
        let bytes = rec(TAG_MATRIX_MODEL_POSE_SHARED_MATERIAL, payload);
        let [Update::MatrixModelPoseSharedMaterial { base_body, body, model, entity, position, root, ref parts }] =
            decode(&bytes).unwrap()[..]
        else { panic!("expected shared-material pose") };
        assert_eq!((base_body, body, model, entity), (7, 9, 101, 42));
        assert_eq!(position, glam::DVec3::new(1.0, 2.0, 3.0));
        assert_eq!(root, glam::Mat4::IDENTITY);
        assert_eq!(parts.len(), 1);
        assert_eq!(parts[0].translation, glam::Vec3::new(1.0, 2.0, 3.0));
        for end in 1..bytes.len() {
            assert!(decode(&bytes[..end]).is_err(), "truncated shared-material pose at {end}");
        }
        for (offset, value) in [(8, 0), (12, 0), (16, 0), (60, 1f32.to_bits()), (112, 0)] {
            let mut bad = bytes.clone();
            bad[offset..offset + 4].copy_from_slice(&value.to_le_bytes());
            assert!(decode(&bad).is_err(), "invalid shared-material pose field at {offset}");
        }
    }

    #[test]
    fn shared_parts_pose_wire_layout_and_validation() {
        let mut payload = Out::default().u32s(&[7, 9, 101, 42]).0;
        for value in [1.0f64, 2.0, 3.0] {
            payload.extend(value.to_le_bytes());
        }
        for i in 0..16 {
            payload.extend(if i % 5 == 0 { 1f32.to_bits() } else { 0 }.to_le_bytes());
        }
        payload.extend(7u32.to_le_bytes());
        payload.extend(0u32.to_le_bytes());
        for value in [1.0f32, 1.0, 1.0, 1.0, 240.0, 240.0] {
            payload.extend(value.to_le_bytes());
        }
        for value in [54u32, 515, 770, 771, 1, 0, 32774, 32774, 516] {
            payload.extend(value.to_le_bytes());
        }
        payload.extend(0.1f32.to_le_bytes());
        for _ in 0..10 {
            payload.extend(0f32.to_le_bytes());
        }
        for i in 0..16 {
            payload.extend(if i % 5 == 0 { 1f32.to_bits() } else { 0 }.to_le_bytes());
        }
        assert_eq!(payload.len(), 280);
        let bytes = rec(TAG_MATRIX_MODEL_POSE_SHARED_PARTS, payload);
        let [Update::MatrixModelPoseSharedParts { base_body, body, model, entity, position, root, material }] =
            decode(&bytes).unwrap()[..]
        else { panic!("expected shared-parts pose") };
        assert_eq!((base_body, body, model, entity), (7, 9, 101, 42));
        assert_eq!(position, glam::DVec3::new(1.0, 2.0, 3.0));
        assert_eq!(root, glam::Mat4::IDENTITY);
        assert_eq!(material.texture, 7);
        assert_eq!(material.tex_matrix, glam::Mat4::IDENTITY);
        for end in 1..bytes.len() {
            assert!(decode(&bytes[..end]).is_err(), "truncated shared-parts pose at {end}");
        }
        for (offset, value) in [(8, 0), (12, 0), (16, 0), (60, 1f32.to_bits()), (180, f32::NAN.to_bits())] {
            let mut bad = bytes.clone();
            bad[offset..offset + 4].copy_from_slice(&value.to_le_bytes());
            assert!(decode(&bad).is_err(), "invalid shared-parts pose field at {offset}");
        }
    }

    #[test]
    fn node_delta_pose_wire_layout_and_validation() {
        let mut payload = Out::default().u32s(&[7, 9, 101, 42, 1, 1 << 3]).0;
        payload.extend(0.5f32.to_le_bytes());
        assert_eq!(payload.len(), 28);
        let bytes = rec(TAG_MATRIX_MODEL_POSE_NODE_DELTA, payload);
        let [Update::MatrixModelPoseNodeDelta { base_body, body, model, entity, ref edits }] =
            decode(&bytes).unwrap()[..]
        else { panic!("expected node-delta pose") };
        assert_eq!((base_body, body, model, entity), (7, 9, 101, 42));
        assert_eq!(edits.len(), 1);
        assert_eq!((edits[0].node, edits[0].mask), (0, 1 << 3));
        assert_eq!(f32::from_bits(edits[0].words[3]), 0.5);
        for end in 1..bytes.len() {
            assert!(decode(&bytes[..end]).is_err(), "truncated node-delta pose at {end}");
        }
        for (offset, value) in [(8, 0), (12, 0), (16, 0), (24, 0), (28, 0), (32, f32::NAN.to_bits())] {
            let mut bad = bytes.clone();
            bad[offset..offset + 4].copy_from_slice(&value.to_le_bytes());
            assert!(decode(&bad).is_err(), "invalid node-delta pose field at {offset}");
        }
        let mut bad = bytes.clone();
        bad[28..32].copy_from_slice(&((4096u32 << 16) | (1 << 3)).to_le_bytes());
        assert!(decode(&bad).is_err(), "node-delta node index is bounded");
    }

    #[test]
    fn placement_pose_wire_layout_and_validation() {
        let mask = 1u32 | (1 << 12);
        let mut payload = Out::default().u32s(&[9, mask]).0;
        payload.extend(1.0f32.to_le_bytes());
        payload.extend(2.5f64.to_le_bytes());
        assert_eq!(payload.len(), 20);
        let bytes = rec(TAG_MATRIX_MODEL_POSE_PLACE, payload);
        let [Update::MatrixModelPosePlace { body, ref edit }] = decode(&bytes).unwrap()[..]
        else { panic!("expected placement pose") };
        assert_eq!((body, edit.mask), (9, mask));
        assert_eq!(f32::from_bits(edit.root_words[0]), 1.0);
        assert_eq!(f64::from_bits(edit.position_words[0]), 2.5);
        for end in 1..bytes.len() {
            assert!(decode(&bytes[..end]).is_err(), "truncated placement pose at {end}");
        }
        for (offset, value) in [(8, 0), (12, 0), (12, 1 << 15), (16, f32::NAN.to_bits())] {
            let mut bad = bytes.clone();
            bad[offset..offset + 4].copy_from_slice(&value.to_le_bytes());
            assert!(decode(&bad).is_err(), "invalid placement pose field at {offset}");
        }
    }

    #[test]
    fn moved_node_delta_pose_wire_layout_and_validation() {
        let mask = 1u32 | (1 << 12);
        let mut payload = Out::default().u32s(&[7, 9, 101, 42, mask]).0;
        payload.extend(1.0f32.to_le_bytes());
        payload.extend(2.5f64.to_le_bytes());
        payload.extend([1u32, 1 << 3].iter().flat_map(|word| word.to_le_bytes()));
        payload.extend(0.5f32.to_le_bytes());
        assert_eq!(payload.len(), 44);
        let bytes = rec(TAG_MATRIX_MODEL_POSE_MOVED_NODE_DELTA, payload);
        let [Update::MatrixModelPoseMovedNodeDelta { base_body, body, model, entity, ref placement, ref edits }] =
            decode(&bytes).unwrap()[..]
        else { panic!("expected moved node-delta pose") };
        assert_eq!((base_body, body, model, entity), (7, 9, 101, 42));
        assert_eq!(placement.mask, mask);
        assert_eq!(f32::from_bits(placement.root_words[0]), 1.0);
        assert_eq!(f64::from_bits(placement.position_words[0]), 2.5);
        assert_eq!(edits.len(), 1);
        assert_eq!((edits[0].node, edits[0].mask), (0, 1 << 3));
        assert_eq!(f32::from_bits(edits[0].words[3]), 0.5);
        for end in 1..bytes.len() {
            assert!(decode(&bytes[..end]).is_err(), "truncated moved node-delta pose at {end}");
        }
        for (offset, value) in [(8, 0), (12, 0), (16, 0), (24, 0), (24, 1 << 15), (28, f32::NAN.to_bits()), (40, 0), (44, 0), (48, f32::NAN.to_bits())] {
            let mut bad = bytes.clone();
            bad[offset..offset + 4].copy_from_slice(&value.to_le_bytes());
            assert!(decode(&bad).is_err(), "invalid moved node-delta pose field at {offset}");
        }
        let mut bad = bytes.clone();
        bad[44..48].copy_from_slice(&((4096u32 << 16) | (1 << 3)).to_le_bytes());
        assert!(decode(&bad).is_err(), "moved node-delta node index is bounded");
    }

    #[test]
    fn pose_repeat_batch_wire_layout_and_validation() {
        let bytes = rec(TAG_MATRIX_MODEL_POSE_REPEAT_BATCH, Out::default().u32s(&[3, 4, 9, 4]).0);
        let [Update::MatrixModelPoseRepeatBatch(ref bodies)] = decode(&bytes).unwrap()[..]
        else { panic!("expected pose repeat batch") };
        assert_eq!(bodies, &[4, 9, 4]);
        for end in 1..bytes.len() {
            assert!(decode(&bytes[..end]).is_err(), "truncated pose repeat batch at {end}");
        }
        assert!(decode(&rec(TAG_MATRIX_MODEL_POSE_REPEAT_BATCH, Out::default().u32s(&[0]).0)).is_err());
        assert!(decode(&rec(TAG_MATRIX_MODEL_POSE_REPEAT_BATCH, Out::default().u32s(&[1, 0]).0)).is_err());
        assert!(decode(&rec(TAG_MATRIX_MODEL_POSE_REPEAT_BATCH, Out::default().u32s(&[1, 4, 0]).0)).is_err(),
            "strict decode rejects trailing words");
        let mut oversized = Out::default().u32s(&[MAX_POSE_REPEAT_BATCH as u32 + 1]).0;
        oversized.resize(4 + 4 * (MAX_POSE_REPEAT_BATCH + 1), 1);
        assert!(decode(&rec(TAG_MATRIX_MODEL_POSE_REPEAT_BATCH, oversized)).is_err());
    }

    #[test]
    fn model_records_reject_cycles_counts_bad_paths_and_truncation() {
        for count in [0, crate::entity_models::MAX_PARTS as u32 + 1, u32::MAX] {
            let payload = Out::default().u32s(&[1, count]).0;
            assert!(decode(&rec(TAG_ENTITY_MODEL, payload)).is_err());
        }
        let mut pose = Out::default().u32s(&[1, 1, 7, u32::MAX]).0;
        for value in [0.0f32, 0.0, 0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0] {
            pose.extend(value.to_le_bytes());
        }
        pose.extend(1u32.to_le_bytes());
        let bytes = rec(TAG_ENTITY_MODEL, pose);
        assert!(matches!(decode(&bytes).unwrap()[0], Update::EntityModel(_)));
        for end in 1..bytes.len() {
            assert!(decode(&bytes[..end]).is_err());
        }
        for (offset, value) in [(20, 0), (24, f32::NAN.to_bits()), (60, 2)] {
            let mut bad = bytes.clone();
            bad[offset..offset + 4].copy_from_slice(&value.to_le_bytes());
            assert!(decode(&bad).is_err());
        }
        for path in ["../skin.png", "assets/../skin.png", "assets/a\\b.png"] {
            let payload = Out::default().u32s(&[7]).string(path).0;
            assert!(decode(&rec(TAG_RESOURCE_TEXTURE, payload)).is_err());
        }
        let payload = Out::default().u32s(&[7]).string("assets/minecraft/textures/entity/pig/pig.png").0;
        assert!(matches!(decode(&rec(TAG_RESOURCE_TEXTURE, payload)).unwrap()[0],
            Update::ResourceTexture(7, _)));
    }

    #[test]
    fn entity_fire_wire_layout_and_validation() {
        let mut fire = Out::default().u32s(&[42]).0;
        for value in [30_000_000.25f64, 65.5, -30_000_000.75] {
            fire.extend(value.to_le_bytes());
        }
        for value in [0.9f32, 0.9, 0.0, 180.0, 240.0, 240.0] {
            fire.extend(value.to_le_bytes());
        }
        assert_eq!(fire.len(), 52);
        let bytes = rec(TAG_ENTITY_FIRE, fire);
        assert_eq!(bytes.len(), 60);
        let [Update::EntityFire(fire)] = decode(&bytes).unwrap()[..] else { panic!("expected entity fire") };
        assert_eq!(fire.position.x, 30_000_000.25);
        assert_eq!(fire.layers(), Some(2));
        assert_eq!(fire.view_yaw, 180.0);
        for end in 1..bytes.len() {
            assert!(decode(&bytes[..end]).is_err());
        }
        for (offset, value) in [(36, 0.0f32), (36, f32::MIN_POSITIVE), (40, -1.0), (44, f32::INFINITY), (48, f32::NAN)] {
            let mut bad = bytes.clone();
            bad[offset..offset + 4].copy_from_slice(&value.to_le_bytes());
            assert!(decode(&bad).is_err());
        }
    }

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

    /// One v2 record: `u32 tag, u32 len, u8 payload[len]`. `Out` builds payloads;
    /// `rec` wraps them in the header the ring carries.
    fn rec(tag: u32, payload: Vec<u8>) -> Vec<u8> {
        let mut v = Vec::with_capacity(8 + payload.len());
        v.extend_from_slice(&tag.to_le_bytes());
        v.extend_from_slice(&(payload.len() as u32).to_le_bytes());
        v.extend_from_slice(&payload);
        v
    }

    /// A whole stream of framed records.
    fn stream(records: &[Vec<u8>]) -> Vec<u8> {
        records.concat()
    }

    fn palette_record(pos: IVec3, bits: u32, palette: &[u32], longs: &[u64]) -> Vec<u8> {
        let mut payload = Out::default()
            .u32s(&[pos.x as u32, pos.y as u32, pos.z as u32, bits, palette.len() as u32])
            .u32s(palette)
            .u32s(&[longs.len() as u32, 0])
            .0;
        longs.iter().for_each(|l| payload.extend_from_slice(&l.to_le_bytes()));
        rec(TAG_PALETTE_SECTION, payload)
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
    fn rle_longs_roundtrip_and_reject_bad_runs() {
        // (len, value) pairs must reconstruct the same blocks as the raw form.
        // 3008 is a whole-long boundary at 4 bits (16 cells per long).
        let indices: Vec<u32> = (0..SECTION_VOLUME as u32)
            .map(|i| if i < 3008 { 1 } else { 2 })
            .collect();
        let longs = mc_bit_array(&indices, 4);
        let mut payload = Out::default()
            .u32s(&[0, 0, 0, 4, 2])
            .u32s(&[11, 12])
            .u32s(&[longs.len() as u32, 1, 2])
            .0;
        payload.extend_from_slice(&188u32.to_le_bytes());
        payload.extend_from_slice(&longs[0].to_le_bytes());
        payload.extend_from_slice(&68u32.to_le_bytes());
        payload.extend_from_slice(&longs[188].to_le_bytes());
        let (_, blocks) = only_section(decode(&rec(TAG_PALETTE_SECTION, payload)).unwrap());
        assert_eq!(blocks.get(0), 12);
        assert_eq!(blocks.get(3007), 12);
        // Palette index 2 is past the 2-entry palette — decodes as nothing.
        assert_eq!(blocks.get(3008), 0);

        // A run past `long_count` is a corrupt record, not a truncated read.
        let mut bad = Out::default()
            .u32s(&[0, 0, 0, 4, 1])
            .u32s(&[11])
            .u32s(&[256, 1, 1])
            .0;
        bad.extend_from_slice(&300u32.to_le_bytes());
        bad.extend_from_slice(&7u64.to_le_bytes());
        assert!(decode(&rec(TAG_PALETTE_SECTION, bad)).is_err());
    }

    #[test]
    fn records_decode_in_order() {
        let state_def = Out::default()
            .u32s(&[7, 0b1100, 0x707070, u32::MAX])
            .u32s(&[0x1004, 0]) // tintKinds: index 0 custom, index 3 grass
            .string("minecraft:stone#normal")
            .u32s(&[0, 0]).0;
        let roots = Out::default()
            .u32s(&[2])
            .string("C:/packs/faithful.zip")
            .string("C:/libraries/minecraft-1.12.2-client.jar").0;
        let bytes = stream(&[
            rec(TAG_STATE_DEF, state_def),
            rec(TAG_ASSET_ROOTS, roots),
            rec(TAG_UNIFORM_SECTION, Out::default().u32s(&[1, 2, 3, 7]).0),
            rec(TAG_CLEAR_SECTION, Out::default().u32s(&[4, 5, 6]).0),
            rec(TAG_SET_BLOCK, Out::default().u32s(&[(-17i32) as u32, 64, 3, 7]).0),
            rec(TAG_UNLOAD_CHUNK, Out::default().u32s(&[(-5i32) as u32, 6]).0),
            rec(TAG_RESET, Vec::new()),
            rec(TAG_OVERRIDES, Out::default().u32s(&[1, 2, 3, 2, 10, 7, 4095, 8]).0),
        ]);
        let updates = decode(&bytes).unwrap();
        assert!(matches!(&updates[0], Update::StateDef(7, info)
            if info.flags == 0b1100 && info.map_color == 0x707070 && info.model == "minecraft:stone#normal"
                && info.tint_kinds == 0x1004));
        assert!(matches!(&updates[1], Update::AssetRoots(r) if r.len() == 2 && r[0].ends_with("faithful.zip")));
        assert!(matches!(updates[2], Update::Section(p, Blocks::Uniform(7)) if p == IVec3::new(1, 2, 3)));
        assert!(matches!(updates[3], Update::Section(p, Blocks::Uniform(0)) if p == IVec3::new(4, 5, 6)));
        assert!(matches!(updates[4], Update::SetBlock(p, 7) if p == IVec3::new(-17, 64, 3)));
        assert!(matches!(updates[5], Update::UnloadChunk(-5, 6)));
        assert!(matches!(updates[6], Update::Reset));
        assert!(matches!(&updates[7], Update::Overrides(p, c) if *p == IVec3::new(1, 2, 3) && c == &[(10, 7), (4095, 8)]));
        let bad = Out::default().u32s(&[0, 0, 0, 1, 4096, 7]).0;
        assert!(decode(&rec(TAG_OVERRIDES, bad)).is_err());
        let mut cells = Out::default().u32s(&[1, (-2i32) as u32]).0;
        cells.extend(Out::default().u32s(&[4; 256]).0);
        let biomes = stream(&[
            rec(TAG_BIOME, Out::default().u32s(&[4, 0xFF7FB238, 0x48B518, 0x3F76E4, 1]).0),
            rec(TAG_CHUNK_BIOMES, cells),
        ]);
        let updates = decode(&biomes).unwrap();
        assert!(matches!(updates[0], Update::Biome(4, [0x7FB238, 0x48B518, 0x3F76E4], 1)));
        assert!(matches!(&updates[1], Update::ChunkBiomes(1, -2, ids) if ids[255] == 4));
    }

    #[test]
    fn light_overrides_and_indexed_tints_decode() {
        // (cell, own packed, six side packs) — the flat-lighting record.
        let light = Out::default()
            .u32s(&[1, 2, 3, 1, 42, 0xF0_00F0, 1, 2, 3, 4, 5, 6]).0;
        let updates = decode(&rec(TAG_LIGHT_OVERRIDES, light)).unwrap();
        assert!(matches!(&updates[0], Update::LightOverrides(p, c)
            if *p == IVec3::new(1, 2, 3) && c == &[(42, [0xF0_00F0, 1, 2, 3, 4, 5, 6])]));
        let bad = Out::default().u32s(&[0, 0, 0, 1, 4096, 0, 0, 0, 0, 0, 0, 0]).0;
        assert!(decode(&rec(TAG_LIGHT_OVERRIDES, bad)).is_err());
        // Tint records carry the index in the cell field's top nibble.
        let tints = Out::default().u32s(&[0, 0, 0, 1, 5 | (3 << 12), 0xFF00]).0;
        let updates = decode(&rec(TAG_TINTS, tints)).unwrap();
        assert!(matches!(&updates[0], Update::Tints(_, c) if c == &[((5 | 3 << 12) as u16, 0xFF00)]));
    }

    #[test]
    fn state_quads_carry_their_tint_index() {
        // qf = Q_TINTED | index << 3 in header byte 2: index 3 rides the wire.
        let header = 3u32 << 8 | (4 | 3 << 3) << 16;
        let mut quad = vec![header];
        quad.extend([0u32; 24]);
        let def = Out::default()
            .u32s(&[7, 0, 0x707070, u32::MAX])
            .u32s(&[0, 0])
            .string("m#v")
            .u32s(&[1])
            .u32s(&quad)
            .u32s(&[0]).0;
        let updates = decode(&rec(TAG_STATE_DEF, def)).unwrap();
        assert!(matches!(&updates[0], Update::StateDef(7, info)
            if info.quads[0].tinted && info.quads[0].tint_index == 3));
    }

    #[test]
    fn direct_sections_are_compressed() {
        let ids: Vec<u32> = (0..SECTION_VOLUME as u32).map(|i| 1 + i % 3).collect();
        let payload = Out::default().u32s(&[7, 0, 8]).u32s(&ids).0;
        let (pos, blocks) = only_section(decode(&rec(TAG_DIRECT_SECTION, payload)).unwrap());
        assert_eq!(pos, IVec3::new(7, 0, 8));
        assert!(matches!(&blocks, Blocks::Small { palette, .. } if palette.len() == 3));
        assert_eq!((blocks.get(0), blocks.get(4095)), (1, ids[4095]));
    }

    #[test]
    fn live_decode_rejects_trailing_payload_bytes() {
        assert!(decode_record(TAG_RESET, &[]).is_ok());
        let err = decode_record(TAG_RESET, &[0]).err().unwrap();
        assert!(err.contains("trailing payload"), "{err}");
    }

    #[test]
    fn known_tags_reach_every_decoded_record() {
        assert!(known_tag(TAG_MATRIX_MODEL_POSE_REPEAT));
        assert!(known_tag(TAG_MATRIX_MODEL_POSE_SHARED_MATERIAL));
        assert!(known_tag(TAG_MATRIX_MODEL_POSE_SHARED_PARTS));
        assert!(known_tag(TAG_MATRIX_MODEL_POSE_NODE_DELTA));
        assert!(known_tag(TAG_MATRIX_MODEL_POSE_PLACE));
        assert!(known_tag(TAG_MATRIX_MODEL_POSE_REPEAT_BATCH));
        assert!(known_tag(TAG_MATRIX_MODEL_POSE_MOVED_NODE_DELTA));
        assert!(known_tag(TAG_ENTITY_SHADOW_REPEAT));
        assert!(!known_tag(TAG_ENTITY_SHADOW_REPEAT + 1));
        assert!(coalesce_droppable(TAG_MATRIX_MODEL_POSE_REPEAT_BATCH));
        assert!(coalesce_droppable(TAG_ENTITY_SHADOW_REPEAT));
        assert!(!coalesce_droppable(TAG_MATRIX_MODEL_POSE_PLACE));
        assert!(!coalesce_droppable(TAG_MATRIX_MODEL_POSE_MOVED_NODE_DELTA));
        let repeat = rec(TAG_ENTITY_SHADOW_REPEAT, Out::default().u32s(&[9]).0);
        assert!(matches!(decode(&repeat).unwrap()[0], Update::EntityShadowRepeat(9)));
        assert!(decode(&rec(TAG_ENTITY_SHADOW_REPEAT, Out::default().u32s(&[9, 0]).0)).is_err(),
            "strict decode rejects trailing words");
        let bytes = rec(TAG_MATRIX_MODEL_POSE_REPEAT, Out::default().u32s(&[7]).0);
        assert!(matches!(decode(&bytes).unwrap()[0], Update::MatrixModelPoseRepeat { body: 7 }));
        assert!(decode(&rec(TAG_MATRIX_MODEL_POSE_REPEAT, Out::default().u32s(&[0]).0)).is_err());
    }

    #[test]
    fn malformed_input_is_an_error_not_a_panic() {
        assert!(decode(&[1, 0, 0]).is_err());
        assert!(decode(&99u32.to_le_bytes()).is_err());
        let mut bad_bits = palette_record(IVec3::ZERO, 4, &[1], &[0; 256]);
        bad_bits[20..24].copy_from_slice(&40u32.to_le_bytes());
        assert!(decode(&bad_bits).is_err());
        assert!(decode(&palette_record(IVec3::ZERO, 4, &[1], &[0; 10])).is_err());
        assert!(decode(&rec(TAG_UNIFORM_SECTION, Out::default().u32s(&[0, 0, 0, MAX_STATE_ID]).0)).is_err());
        assert!(decode(&rec(TAG_STATE_DEF, Out::default().u32s(&[1, 0, 0, 0, 999_999]).0)).is_err());
        assert!(decode(&rec(TAG_STATE_DEF, Out::default().u32s(&[1, 0, 0, 0, 2, 0xFFFF_FFFF]).0)).is_err());
    }

    #[test]
    fn pad_and_unknown_records_are_skipped_by_the_ring_not_the_decoder() {
        // Tag 0 is ring padding: the decoder treats it as unknown if one leaks through.
        assert!(decode(&rec(crate::feed::TAG_PAD, Vec::new())).is_ok());
        assert!(decode(&rec(45, Out::default().u32s(&[1, 2, 3]).0)).is_err(), "future tag unknown to strict decode");
    }

    #[test]
    fn cell_quads_decode_per_cell_geometry() {
        // One entry: cell 5, one quad (cull DOWN, face UP, diffuse).
        let mut payload = Out::default().u32s(&[0, 0, 0, 1, 5, 1, 1 | (2 << 8) | (1 << 16)]);
        for _ in 0..4 {
            payload = payload.u32s(&[0f32.to_bits(), 0f32.to_bits(), 0f32.to_bits(), 0f32.to_bits(), 0f32.to_bits(), 0xFFFF_FFFF]);
        }
        let updates = decode(&rec(TAG_CELL_QUADS, payload.0)).unwrap();
        let Some(Update::CellQuads(pos, cells)) = updates.first() else { panic!("cell quads update") };
        assert_eq!(*pos, IVec3::ZERO);
        assert_eq!(cells.len(), 1);
        assert_eq!(cells[0].0, 5);
        assert_eq!(cells[0].1.len(), 1);
        assert_eq!((cells[0].1[0].cull, cells[0].1[0].face), (Some(crate::world::Dir::Down), Some(crate::world::Dir::Up)));
        assert!(cells[0].1[0].diffuse);
        // Cell and entry bounds mirror the tints/overrides records.
        assert!(decode(&rec(TAG_CELL_QUADS, Out::default().u32s(&[0, 0, 0, 1, 4096, 0]).0)).is_err());
        assert!(decode(&rec(TAG_CELL_QUADS, Out::default().u32s(&[0, 0, 0, 4097]).0)).is_err());
        // A declared quad count past the per-cell cap is rejected.
        assert!(decode(&rec(TAG_CELL_QUADS, Out::default().u32s(&[0, 0, 0, 1, 5, 1025]).0)).is_err());
        // A truncated record is a framing error, not a partial decode.
        let mut short = rec(TAG_CELL_QUADS, Out::default().u32s(&[0, 0, 0, 1, 5, 1]).0);
        short.truncate(short.len() - 2);
        assert!(decode(&short).is_err());
    }
}
