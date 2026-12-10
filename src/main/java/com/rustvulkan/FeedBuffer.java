/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;



/**
 * Off-heap staging buffer for world-feed records (format in {@code native/src/protocol.rs}).
 * Records accumulate during a tick and {@link NativeRender#submit} copies them into the shared
 * ring; if the buffer fills up mid-tick it is submitted early. Each record is framed
 * {@code [tag u32][payload length u32][payload]}: callers still declare sizes with the tag
 * included, {@link #begin} adds the length word. Client thread only.
 */
final class FeedBuffer {

    static final int TAG_PALETTE_SECTION = 1;
    static final int TAG_DIRECT_SECTION = 2;
    static final int TAG_CLEAR_SECTION = 3;
    static final int TAG_UNLOAD_CHUNK = 4;
    static final int TAG_RESET = 5;
    static final int TAG_UNIFORM_SECTION = 6;
    static final int TAG_STATE_DEF = 7;
    static final int TAG_SET_BLOCK = 8;
    static final int TAG_ASSET_ROOTS = 9;
    static final int TAG_OVERRIDES = 10;
    static final int TAG_BIOME = 11;
    static final int TAG_CHUNK_BIOMES = 12;
    static final int TAG_TINTS = 13;
    static final int TAG_COLUMN_COLORS = 14;
    static final int TAG_SECTION_LIGHT = 15;
    /** Diagnostic: Rust logs its light matrix at a block position. */
    static final int TAG_PROBE = 16;
    /** A compiled GL display list's geometry: list, mode, vertexCount, stride, elements, bytes. */
    static final int TAG_GL_LIST = 17;
    /** Start of a rendered frame's entity draws. */
    static final int TAG_FRAME = 18;
    /** One display-list call: list, texture, modelview[16], rgba, lightmap xy. */
    static final int TAG_LIST_CALL = 19;
    static final int TAG_GL_LIST_RESET = 20;
    static final int TAG_FRAME_END = 21;
    static final int TAG_ENTITY_TEXTURE = 22;
    static final int TAG_ENTITY_TEXTURE_DATA = 23;
    static final int TAG_ENTITY_TEXTURE_DELETE = 24;
    static final int TAG_ENTITY_MODEL = 26;
    static final int TAG_RESOURCE_TEXTURE = 28;
    static final int TAG_ENTITY_FIRE = 29;
    /** A file the resource manager resolved: {@code string path, u32 total} —
     * declares the bytes {@link #TAG_ASSET_FILE_DATA} chunks fill in order. */
    static final int TAG_ASSET_FILE = 30;
    /** {@code string path, u32 offset, u8 data[offset..]} for a declared {@link #TAG_ASSET_FILE}. */
    static final int TAG_ASSET_FILE_DATA = 31;
    static final int TAG_MATRIX_MODEL_POSE = 32;
    static final int TAG_UNLOAD_WORLD = 33;
    static final int TAG_AMBIENT_OCCLUSION = 34;
    static final int TAG_TERRAIN_SAMPLER = 35;
    static final int TAG_ENTITY_TEXTURE_REGION = 36;
    static final int TAG_GUI_DRAW = 37;
    static final int TAG_GUI_CLEAR = 38;
    /** `u32 mesh`: repeat the last full {@link #TAG_GUI_DRAW} that referenced this
     * mesh handle — the record is state-only, so a probed-identical draw is 8 B. */
    static final int TAG_GUI_DRAW_SAME = 39;
    static final int TAG_LIST_CALL_SAME = 40;
    static final int TAG_LIST_CALL_TEX = 41;
    static final int TAG_POST_EFFECT = 42;
    /** {@code f64 min[3], max[3]}: crosshair block selection box, world-space. */
    static final int TAG_SELECTION_BOX = 43;
    static final int TAG_WEATHER = 44;
    /** Semantic text draw: the {@link #TAG_GUI_DRAW} state block (mesh 0) then
     * {@code u32 n, n x [f32 x, f32 y, u32 char|flags]} — Rust regenerates glyph quads. */
    static final int TAG_GUI_TEXT = 46;
    /** Font metrics: {@code i32 charWidth[256], u8 glyphWidth[65536]}. */
    static final int TAG_FONT_METRICS = 47;
    /** Semantic particle batch: the {@link #TAG_GUI_DRAW} state block (mesh 0)
     * then the billboard basis {@code f32[9]} (the five {@code renderParticles}
     * rotation args rotX/rotZ/rotYZ/rotXY/rotXZ, {@code cameraViewDir} xyz, and
     * partialTicks), {@code u32 n}, then {@code n x} particles:
     * {@code f32 pos[3], f32 scale, f32 angle, f32 prevAngle, f32 uv[4],
     * f32 rgba[4], u32 lightmap}. Rust regenerates the quads with vanilla's
     * corner + quaternion math; emitted only when every vertex in the batch
     * came from a claimed base {@code Particle.renderParticle} call. */
    static final int TAG_PARTICLES = 48;
    /** Native main-menu panorama: the {@link #TAG_GUI_DRAW} state block (mesh 0)
     * then {@code f32 panoramaTimer, f32 guiWidth, f32 guiHeight}. */
    static final int TAG_GUI_PANORAMA = 49;
    /** Semantic {@code Gui} helper run: the {@link #TAG_GUI_DRAW} state block
     * (mesh 0), {@code u32 kind, u32 n}, then {@code n x [f32 x0, y0, x1, y1, z,
     * u0, v0, u1, v1, u32 color0, color1]}. */
    static final int TAG_GUI_RECTS = 50;
    /** {@code u32 id, u8 state[900]}: a GUI draw state (the draw body after its mesh word). */
    static final int TAG_GUI_STATE_DEF = 51;
    /** {@code u32 tag, u32 state, u32 mesh}, then the rest of {@code tag}'s payload after its
     * draw body: a GUI draw-family record whose state was defined once by tag 51. */
    static final int TAG_GUI_REF = 52;
    /** {@code u32 list, f32 modelview[16]}: the last full list call for {@code list} with a new modelview. */
    static final int TAG_LIST_CALL_MV = 53;
    /** {@code u32 owner}: entity the following list calls belong to; -1 drops every replay base. */
    static final int TAG_CALL_OWNER = 54;
    /** Native entity shadow: see {@code NativeShadow} / {@code entity_shadow.rs}. */
    static final int TAG_ENTITY_SHADOW = 55;
    /** {@code u32 flags}: per-dimension world flags — bit 0 = has sky light. */
    static final int TAG_WORLD_FLAGS = 56;
    /** {@code u32 handle, w, h, flags, n; then n x [u32 len, utf8 name, u32 x,y,w,h,rotated]}:
     *  the blocks-atlas sprite layout — Rust stitches the identical atlas from assets. */
    static final int TAG_ATLAS_LAYOUT = 57;
    /** {@code u32 handle, u32 width, u32 height}: the texture handle names a Rust
     * render target — the FBO's draws replay on the GPU instead of a pixel readback. */
    static final int TAG_FBO_TEXTURE = 58;
    /** {@code u32 handle}: opens an FBO lane — subsequent draw/clear records target
     *  that render target until {@link #TAG_FBO_END}. */
    static final int TAG_FBO_BEGIN = 59;
    /** Closes the current FBO lane. */
    static final int TAG_FBO_END = 60;
    /** Native nameplate (tag 61): {@code u32 entity; f64 origin[3]; f32 root[16];
     * u32 texture,sampler; f32 lightmap[2]; the tag-19 draw state; f32 bgHalfWidth;
     * u32 n; n x [f32 x, f32 y, u32 charFlags, u32 rgba]} — world-space text the
     * shared FontMetrics expand (name plates, player/mob/custom-name labels). */
    static final int TAG_NAMEPLATE = 61;
    /** Native leash (tag 62): {@code u32 entity; f64 holder[3]; f64 neck[3];
     * f32 lightmap[2]; u32 flags} — vanilla {@code renderLeash} endpoints, Rust
     * tessellates the two catenary strips. */
    static final int TAG_LEASH = 62;
    static final int TAG_FIRST_PERSON = 63;
    static final int TAG_MATRIX_MODEL_POSE_SAME = 64;
    /** {@code u32 op, u32 id}: op 0 opens a retained GUI segment, 1 closes it
     * (Rust keeps the commands between), 2 replays the kept commands. */
    static final int TAG_GUI_SEGMENT = 65;
    /** Pixels of an atlas sprite Rust can't load by name: {@code string name,
     * u32 width, height, frames, frameTime, interpolate, entryCount,
     * (u32 index, u32 ticks)[entryCount], u8 rgba[width*height*frames*4]} —
     * frames stacked top to bottom. Sent ahead of TAG_ATLAS_LAYOUT. */
    static final int TAG_ATLAS_SPRITE = 66;
    /** {@code u32 n, n x [i32 tint, u32 mesh], string path}: an item model JSON
     *  for Rust to bake into Java-allocated mesh ids — replaces the quad export. */
    static final int TAG_MODEL_FILE = 67;
    /** State-def header + {@code u32 n, n x [u32 x, u32 y, u32 uvlock, string path]}:
     *  a state whose geometry Rust bakes from blockstate/model JSON files —
     *  replaces the quad payload of TAG_STATE_DEF. */
    static final int TAG_STATE_FILE = 68;
    /** Native dig-crack overlay: {@code u32 n, n x [i32 x,y,z, u32 stage, u32 stateId,
     *  u32 packedLight, u32 sideMask]} — Rust rebuilds vanilla's retextured damage
     *  quads from the state defs it owns; light/sides are Java's own world answers. */
    static final int TAG_BLOCK_DAMAGE = 69;
    /** Per-cell quads of extended-state models: {@code i32 cx,cy,cz, u32 n,
     *  n x [u32 cell, u32 quadCount, quadCount x 25 ints]} — Forge blocks whose
     *  baked model depends on {@code IExtendedBlockState} (tile in unlisted
     *  properties) get their real quads per block, like vanilla's renderBlock. */
    static final int TAG_CELL_QUADS = 70;
    /** Per-cell packed lightmap coordinates for blocks whose
     * {@code getPackedLightmapCoords}/{@code getLightValue(world,pos)} is
     * position-dependent: {@code cx, cy, cz, count, (cell, packed[7])*}
     * (centre plus six side positions). */
    static final int TAG_LIGHT_OVERRIDES = 71;
    /** {@code u32 body}: the pose this key last sent is unchanged in body,
     * position and root — redraw the cached pose exactly where it was. */
    static final int TAG_MATRIX_MODEL_POSE_REPEAT = 72;
    /** {@code u32 baseBody,u32 body,u32 model,u32 entity,f64 position[3],f32 root[16],u32 nodes,(transform)*}:
     * replacement node transforms whose material is reused verbatim from {@code baseBody}. */
    static final int TAG_MATRIX_MODEL_POSE_SHARED_MATERIAL = 73;
    /** {@code u32 baseBody,u32 body,u32 model,u32 entity,f64 position[3],f32 root[16],material}:
     * replacement material whose node transforms are reused verbatim from {@code baseBody}. */
    static final int TAG_MATRIX_MODEL_POSE_SHARED_PARTS = 74;
    /** {@code u32 baseBody,u32 body,u32 model,u32 entity,u32 n, n x [u32 node<<16|fieldMask, changed words...]}:
     * sparse node-transform edits; material, position and root are reused verbatim from {@code baseBody}. */
    static final int TAG_MATRIX_MODEL_POSE_NODE_DELTA = 75;
    /** {@code u32 body,u32 mask,changed root f32 words,changed position f64 words}:
     * sparse placement edit for an unchanged pose body. Mask bits 0..11 select
     * the writable affine root fields in column-major order (skipping the fixed
     * projective row); bits 12..14 select position x/y/z. */
    static final int TAG_MATRIX_MODEL_POSE_PLACE = 76;
    /** {@code u32 n, n x u32 body}: a consecutive run of unchanged cached poses,
     * redrawn in the same order as individual {@link #TAG_MATRIX_MODEL_POSE_REPEAT}s. */
    static final int TAG_MATRIX_MODEL_POSE_REPEAT_BATCH = 77;
    /** {@code u32 baseBody,u32 body,u32 model,u32 entity,u32 placementMask,
     * changed placement words,u32 n,n x [u32 node<<16|fieldMask,changed words...]}:
     * sparse node edits plus a sparse placement edit; only the material block is
     * reused verbatim from {@code baseBody}. Placement words use the same mask
     * order as {@link #TAG_MATRIX_MODEL_POSE_PLACE}. */
    static final int TAG_MATRIX_MODEL_POSE_MOVED_NODE_DELTA = 78;
    /** {@code u32 entity}: redraw the latest complete shadow record for this entity unchanged. */
    static final int TAG_ENTITY_SHADOW_REPEAT = 79;
    private static final ValueLayout.OfInt I32 = ValueLayout.JAVA_INT_UNALIGNED.withOrder(ByteOrder.LITTLE_ENDIAN);
    private static final ValueLayout.OfLong I64 = ValueLayout.JAVA_LONG_UNALIGNED.withOrder(ByteOrder.LITTLE_ENDIAN);
    private static final long CAPACITY = 2L << 20;

    /** Per-tag byte accounting: which record types dominate the feed. Diagnostic —
     * logs a breakdown every 2 s while records are being emitted. Off unless
     * {@code -Drustvulkan.stats}. */
    private static final boolean STATS = Boolean.getBoolean("rustvulkan.stats")
            || java.nio.file.Files.exists(java.nio.file.Path.of("rustvulkan-feed-stats.txt"));
    private static final long[] TAG_BYTES = new long[256];
    private static final long[] TAG_COUNT = new long[256];
    private static final long[] COVERAGE_BYTES = new long[3];
    private static final long[] COVERAGE_COUNT = new long[3];
    private static long nextTagLog;
    private static final String[] TAG_NAMES = {
            "?", "palette", "direct", "clearSec", "unloadChunk", "reset", "uniform", "stateDef",
            "setBlock", "assetRoots", "overrides", "biome", "chunkBiomes", "tints", "columnColors",
            "sectionLight", "probe", "glList", "frame", "listCall", "glListReset", "frameEnd",
            "tex", "texData", "texDelete", "dead25", "model", "dead27", "resTex", "fire",
            "assetFile", "assetData", "matrixPose", "unloadWorld", "ambOccl", "terrainSamp", "texRegion",
            "guiDraw", "guiClear", "guiSame", "listSame", "listTex", "postFx", "selBox", "weather",
            "dead45", "guiText", "fontMetrics", "particles", "panorama", "guiRects", "guiStateDef", "guiRef", "listMv", "callOwner", "shadow",
            "worldFlags", "atlasLayout", "fboTex", "fboBegin", "fboEnd", "nameplate", "leash", "firstPerson", "poseSame", "guiSegment", "atlasSprite",
            "modelFile", "stateFile", "blockDamage", "cellQuads", "lightOverrides", "poseRepeat", "poseSharedMat", "poseSharedParts", "poseNodeDelta", "posePlace", "poseRepeatBatch", "poseMovedDelta", "shadowRepeat" };

    /** Coarse coverage classes for the feed-stats diagnostic. This intentionally
     * counts only user-visible draw/feature records: definitions, terrain data,
     * textures, frame markers, state blocks and other infrastructure are class 0
     * so bulk one-shot uploads do not hide the semantic/generic draw ratio. */
    private static final int COVERAGE_OTHER = 0;
    private static final int COVERAGE_SEMANTIC = 1;
    private static final int COVERAGE_GENERIC = 2;

    private static int coverageClass(int tag) {
        return switch (tag) {
            case TAG_MATRIX_MODEL_POSE, TAG_MATRIX_MODEL_POSE_SAME,
                    TAG_MATRIX_MODEL_POSE_REPEAT, TAG_MATRIX_MODEL_POSE_SHARED_MATERIAL,
                    TAG_MATRIX_MODEL_POSE_SHARED_PARTS, TAG_MATRIX_MODEL_POSE_NODE_DELTA,
                    TAG_MATRIX_MODEL_POSE_PLACE, TAG_MATRIX_MODEL_POSE_REPEAT_BATCH,
                    TAG_MATRIX_MODEL_POSE_MOVED_NODE_DELTA,
                    TAG_ENTITY_FIRE, TAG_ENTITY_SHADOW, TAG_WEATHER, TAG_SELECTION_BOX,
                    TAG_GUI_TEXT, TAG_PARTICLES, TAG_GUI_PANORAMA, TAG_GUI_RECTS,
                    TAG_NAMEPLATE, TAG_LEASH, TAG_BLOCK_DAMAGE, TAG_ENTITY_SHADOW_REPEAT -> COVERAGE_SEMANTIC;
            case TAG_LIST_CALL, TAG_LIST_CALL_SAME, TAG_LIST_CALL_TEX, TAG_LIST_CALL_MV,
                    TAG_GUI_DRAW, TAG_GUI_DRAW_SAME -> COVERAGE_GENERIC;
            default -> COVERAGE_OTHER;
        };
    }

    private static String tagName(int slot) {
        if (slot < 128) {
            return slot < TAG_NAMES.length ? TAG_NAMES[slot] : Integer.toString(slot);
        }
        int nested = slot - 128;
        return "ref" + (nested < TAG_NAMES.length ? TAG_NAMES[nested] : Integer.toString(nested));
    }

    /** Scalar writes go through a plain direct buffer: it has no memory session, so an
     * indexed put is a bounds check and a store. A view of an {@code Arena} segment pays a
     * session validity check on every put (~10% of the client thread in a JFR profile). */
    private final ByteBuffer view = ByteBuffer.allocateDirect((int) CAPACITY).order(ByteOrder.LITTLE_ENDIAN);
    /** Segment view of the same memory for bulk copies and submission. */
    private final MemorySegment buffer = MemorySegment.ofBuffer(view);
    private long position;
    /** Incremented whenever {@link #position} restarts at zero, so a caller collecting
     * a byte window can tell that bytes it expected are no longer in the staging buffer. */
    private long writeEpoch;
    /** End offset the current record must reach; the declared size becomes the record's
     * length word, so a record that writes anything but its declared size desynchronizes
     * the decoder. */
    private long expectedEnd;
    /** Consecutive unchanged pose ids pending as one batch. They are emitted only when
     * another kind of record (or a flush/digest boundary) needs the wire position, so
     * the batch cannot move ahead of cache-mutating pose records. */
    private final int[] poseRepeatIds = new int[512];
    private int poseRepeatCount;
    private boolean writingPoseRepeatBatch;

    /** Queues one unchanged pose id. The id must already refer to a complete cached pose;
     * batching is a purely lexical compression and publishes no new cache state. */
    void poseRepeat(int bodyId) {
        if (bodyId <= 0) {
            throw new IllegalArgumentException("model pose body must be positive");
        }
        if (position != expectedEnd) {
            throw new IllegalStateException("pose repeat inside an incomplete feed record");
        }
        // Preserve draw order against the other deferred record kinds: flushing a
        // pending glyph/rect run here first makes that run's `begin` publish the
        // pose batch accumulated before it.
        GuiCapture.interleave(TAG_MATRIX_MODEL_POSE_REPEAT);
        if (poseRepeatCount == poseRepeatIds.length) {
            finishPoseRepeats();
        }
        poseRepeatIds[poseRepeatCount++] = bodyId;
    }

    /** Emits the pending pose-repeat run immediately before the stream's next byte.
     * Reentrancy is expected only through {@link #begin}'s capacity flush. */
    void finishPoseRepeats() {
        if (poseRepeatCount == 0 || writingPoseRepeatBatch) {
            return;
        }
        writingPoseRepeatBatch = true;
        try {
            int count = poseRepeatCount;
            begin(TAG_MATRIX_MODEL_POSE_REPEAT_BATCH, 8L + 4L * count)
                    .putInt(count).putInts(poseRepeatIds, 0, count);
            poseRepeatCount = 0;
        } finally {
            writingPoseRepeatBatch = false;
        }
    }

    void resetWorld(boolean unloaded, boolean hasSkyLight) {
        begin(unloaded ? TAG_UNLOAD_WORLD : TAG_RESET, 4);
        // Per-dimension flags the world mirror needs before sections arrive —
        // bit 0: has sky light (missing light data defaults to full sky vs 0).
        begin(TAG_WORLD_FLAGS, 8).putInt(hasSkyLight ? 1 : 0);
        // World/reset lifecycle also resets the published fog/sampler snapshots (not per frame).
        FogCapture.reset();
        TerrainSamplingCapture.reset();
    }

    /** Vanilla ambient-occlusion (smooth lighting) toggle: `u32 0/1`. */
    void ambientOcclusion(boolean enabled) {
        begin(TAG_AMBIENT_OCCLUSION, 8).putInt(enabled ? 1 : 0);
    }

    /** Actual GL sampler state of one terrain layer (0..3): 8 x u32 after the tag. */
    void terrainSampler(int layer, int min, int mag, float minLod, float maxLod, float bias, int maxLevel, float aniso) {
        begin(TAG_TERRAIN_SAMPLER, 36)
                .putInt(layer).putInt(min).putInt(mag)
                .putInt(Float.floatToRawIntBits(minLod)).putInt(Float.floatToRawIntBits(maxLod))
                .putInt(Float.floatToRawIntBits(bias)).putInt(maxLevel)
                .putInt(Float.floatToRawIntBits(aniso));
    }

    /** A CPU-origin pixel rectangle for an already-captured texture: 6 x u32 +
     * {@code rgba.length} payload bytes after the tag (28 B header). */
    void textureRegion(int id, int x, int y, int width, int height, byte[] rgba) {
        long total = rgba == null ? -1 : 28L + rgba.length;
        if (rgba == null || id <= 0 || x < 0 || y < 0
                || width <= 0 || height <= 0 || width > 4096 || height > 4096
                || x > 4096 - width || y > 4096 - height
                || rgba.length > (1 << 20)
                || (long) width * height * 4 != rgba.length || total > CAPACITY) {
            throw new IllegalArgumentException("Invalid texture region");
        }
        begin(TAG_ENTITY_TEXTURE_REGION, total)
                .putInt(id).putInt(x).putInt(y).putInt(width).putInt(height)
                .putInt(rgba.length).putBytes(rgba);
    }

    /** Starts a record of {@code bytes} bytes (tag included), submitting what's queued if it wouldn't fit. */
    FeedBuffer begin(int tag, long bytes) {
        if (bytes < 4 || bytes > CAPACITY - 4) {
            throw new IllegalArgumentException("Feed record size out of bounds: " + bytes);
        }
        if (position != expectedEnd) {
            throw new IllegalStateException("incomplete feed record: wrote " + position
                    + " of " + expectedEnd + " declared bytes before tag " + tag);
        }
        if (!writingPoseRepeatBatch) {
            finishPoseRepeats();
            // A repeat batch stands for poses already queued before any pending
            // glyph/rect run. Suppress interleaving while writing it; the record
            // that triggered the batch flushes those runs immediately after it.
            GuiCapture.interleave(tag);
        }
        if (digesting) {
            fold();
        }
        if (position + bytes + 4 > CAPACITY) {
            flush();
        }
        digestFrom = position;
        expectedEnd = position + bytes + 4;
        return putInt(tag).putInt((int) (bytes - 4));
    }

    FeedBuffer putInt(int value) {
        view.putInt((int) position, value);
        position += 4;
        return this;
    }

    FeedBuffer putByte(int value) {
        view.put((int) position, (byte) value);
        position += 1;
        return this;
    }

    FeedBuffer putLong(long value) {
        view.putLong((int) position, value);
        position += 8;
        return this;
    }

    // -- Content digest: a running hash of the records written while enabled,
    // so two passes that wrote the same bytes can be recognised.
    private boolean digesting;
    private long digest;
    private long digestFrom;
    /** The same hash split by record tag (a GUI_REF counts under the tag it
     * stands for, offset by 128), to tell which kind of record changed. */
    private final long[] digestByTag = new long[256];

    /** Starts hashing the records begun from here on (the last one is complete). */
    void digestStart() {
        finishPoseRepeats();
        digesting = true;
        digest = 0x9E3779B97F4A7C15L;
        digestFrom = position;
        java.util.Arrays.fill(digestByTag, 0);
    }

    /** Per-tag hashes of the last digest (valid after {@link #digestEnd}). */
    long[] digestByTag() {
        return digestByTag.clone();
    }

    /** Names the tags whose records differ between two {@link #digestByTag} results. */
    static String digestDiff(long[] a, long[] b) {
        StringBuilder names = new StringBuilder();
        for (int i = 0; i < a.length; i++) {
            if (a[i] != b[i]) {
                int tag = i >= 128 ? i - 128 : i;
                names.append(names.length() > 0 ? "," : "").append(i >= 128 ? "ref:" : "")
                        .append(tag < TAG_NAMES.length ? TAG_NAMES[tag] : String.valueOf(tag));
            }
        }
        return names.toString();
    }

    /** The hash of every record completed since {@link #digestStart}. */
    long digestEnd() {
        if (position != expectedEnd) {
            throw new IllegalStateException("digest over an incomplete feed record");
        }
        finishPoseRepeats();
        fold();
        digesting = false;
        return digest;
    }

    /** Folds the records in {@code [digestFrom, position)} — walked by their
     * framing ({@code u32 tag, u32 len}) — into the digests. */
    private void fold() {
        long at = digestFrom;
        while (at + 8 <= position) {
            int tag = view.getInt((int) at);
            long end = Math.min(position, at + 8 + (view.getInt((int) at + 4) & 0xFFFFFFFFL));
            int slot = tag == TAG_GUI_REF && at + 12 <= end ? 128 + (view.getInt((int) at + 8) & 127) : tag & 127;
            long h = 0x9E3779B97F4A7C15L;
            long i = at;
            for (; i + 8 <= end; i += 8) {
                h = Long.rotateLeft((h ^ view.getLong((int) i)) * 0xFF51AFD7ED558CCDL, 29);
            }
            for (; i < end; i++) {
                h = (h ^ view.get((int) i)) * 0x100000001B3L;
            }
            digest = Long.rotateLeft(digest ^ h, 17) * 0xFF51AFD7ED558CCDL;
            digestByTag[slot] = Long.rotateLeft(digestByTag[slot] ^ h, 17) * 0xFF51AFD7ED558CCDL;
            at = end;
        }
        digestFrom = position;
    }

    /** Write offset, for {@link #copyOut}/{@link #rewind} (GUI state dedup). */
    long position() {
        return position;
    }

    /** Generation of the staging buffer's contents; changes when a flush or discard
     *  restarts {@link #position}, invalidating byte windows collected across it. */
    long writeEpoch() {
        return writeEpoch;
    }

    /** Copies already-written bytes out, starting at offset {@code at}. */
    void copyOut(long at, byte[] dst) {
        MemorySegment.copy(buffer, ValueLayout.JAVA_BYTE, at, dst, 0, dst.length);
    }

    /** Drops everything written from {@code to} on — the record started there —
     * so a replacement record can be begun in its place. */
    void rewind(long to) {
        if (to < 0 || to > position) {
            throw new IllegalArgumentException("rewind past the write position");
        }
        position = to;
        expectedEnd = to;
        digestFrom = Math.min(digestFrom, to);
    }

    /** {@code u32} length, then the bytes (UTF-8 for strings). */
    FeedBuffer putString(byte[] utf8) {
        putInt(utf8.length);
        MemorySegment.copy(utf8, 0, buffer, ValueLayout.JAVA_BYTE, position, utf8.length);
        position += utf8.length;
        return this;
    }

    /** Raw bytes, no length prefix. */
    FeedBuffer putBytes(byte[] bytes) {
        MemorySegment.copy(bytes, 0, buffer, ValueLayout.JAVA_BYTE, position, bytes.length);
        position += bytes.length;
        return this;
    }

    /** Splices already-framed records back into the stream — the entity-repeat
     * cache replays one render's emitted bytes verbatim. Runs {@link #begin}'s
     * between-record bookkeeping: pending GL state goes out first, the GUI
     * retention sees each spliced tag, and the digest folds the bytes in. The
     * caller guarantees {@code bytes} holds only complete records. */
    void splice(byte[] bytes) {
        if (position != expectedEnd) {
            throw new IllegalStateException("splice into an incomplete feed record");
        }
        if (bytes.length == 0) {
            return;
        }
        finishPoseRepeats();
        if (digesting) {
            fold();
        }
        for (int at = 0; at < bytes.length;) {
            if (at + 8 > bytes.length) {
                throw new IllegalArgumentException("splice trailing partial record header");
            }
            int tag = (bytes[at] & 0xFF) | (bytes[at + 1] & 0xFF) << 8
                    | (bytes[at + 2] & 0xFF) << 16 | bytes[at + 3] << 24;
            long payload = (bytes[at + 4] & 0xFFL) | ((bytes[at + 5] & 0xFFL) << 8)
                    | ((bytes[at + 6] & 0xFFL) << 16) | ((bytes[at + 7] & 0xFFL) << 24);
            long record = 8 + payload;
            if (record > bytes.length - at) {
                throw new IllegalArgumentException("splice record overruns the cached window");
            }
            GuiCapture.interleave(tag);
            // Interleaving a pending glyph/rect run may itself append records. Check
            // capacity after it, per copied record: those bytes must land before the
            // spliced record, and a flush here must first fold them into the digest.
            if (position + record > CAPACITY) {
                if (digesting) {
                    fold();
                }
                flush();
                digestFrom = position;
            }
            MemorySegment.copy(bytes, at, buffer, ValueLayout.JAVA_BYTE, position, (int) record);
            position += record;
            expectedEnd = position;
            at += (int) record;
        }
    }

    FeedBuffer putBytes(ByteBuffer bytes) {
        int count = bytes.remaining();
        buffer.asSlice(position, count).copyFrom(MemorySegment.ofBuffer(bytes));
        position += count;
        return this;
    }

    /** Bulk copy of raw float bits (little-endian), as a putInt per value would write. */
    FeedBuffer putFloats(float[] values) {
        MemorySegment.copy(values, 0, buffer, F32, position, values.length);
        position += 4L * values.length;
        return this;
    }

    private static final ValueLayout.OfFloat F32 = ValueLayout.JAVA_FLOAT_UNALIGNED.withOrder(ByteOrder.LITTLE_ENDIAN);

    FeedBuffer putInts(int[] values, int count) {
        return putInts(values, 0, count);
    }

    FeedBuffer putInts(int[] values, int offset, int count) {
        MemorySegment.copy(values, offset, buffer, I32, position, count);
        position += 4L * count;
        return this;
    }

    FeedBuffer putLongs(long[] values) {
        MemorySegment.copy(values, 0, buffer, I64, position, values.length);
        position += 8L * values.length;
        return this;
    }

    /** Copies the {@code count} bytes ending at the current write position — i.e. the
     * payload of the record that just finished — for the GUI draw-record cache. */
    byte[] tail(int count) {
        return buffer.asSlice(position - count, count).toArray(ValueLayout.JAVA_BYTE);
    }

    /** Same readback as {@link #tail} but into a caller-owned array — no allocation. */
    void tailInto(byte[] dst, int count) {
        MemorySegment.copy(buffer, ValueLayout.JAVA_BYTE, position - count, dst, 0, count);
    }

    /** Drops everything queued (used before a world reset, which supersedes it). */
    void discard() {
        poseRepeatCount = 0;
        position = 0;
        expectedEnd = 0;
        writeEpoch++;
    }

    /** Ring bytes still free once every staged record commits — the producer pacing
     * signal. {@link #position} bytes are owed a flush, so headroom is what a writer
     * may still queue before the next commit could exceed the ring's free space. */
    long headroom() {
        return NativeRender.freeSpace() - position;
    }

    /** Staged bytes owed a commit — drain loops flush mid-pass once a batch
     *  is large enough to be worth presenting early. */
    long staged() {
        return position;
    }

    /** Count the records exactly as they are submitted. Counting in {@link #begin}
     * would include full GUI draws later rewound into references and miss spliced
     * replay/world blobs; scanning the completed batch measures the real wire mix. */
    private void accountSubmitted() {
        long at = 0;
        while (at < position) {
            if (at + 8 > position) {
                throw new IllegalStateException("partial feed record header in submitted batch");
            }
            int tag = view.getInt((int) at);
            long payload = view.getInt((int) at + 4) & 0xFFFFFFFFL;
            long record = 8 + payload;
            if (record < 8 || at + record > position) {
                throw new IllegalStateException("feed record overruns submitted batch");
            }
            if (tag > 0 && tag < 128) {
                // A GUI reference names the draw-family record it stands for. Semantic
                // text/rect/particle records use that same reference compression, so
                // both coverage and the breakdown must follow the embedded tag rather
                // than the outer tag 52. Slots 128..255 are reference-of-tag slots.
                int coverageTag = tag == TAG_GUI_REF && payload >= 4
                        ? view.getInt((int) at + 8) : tag;
                int slot = tag == TAG_GUI_REF && coverageTag > 0 && coverageTag < 128
                        ? 128 + coverageTag : tag;
                TAG_COUNT[slot]++;
                TAG_BYTES[slot] += record;
                int coverage = coverageClass(coverageTag);
                COVERAGE_COUNT[coverage]++;
                COVERAGE_BYTES[coverage] += record;
            }
            at += record;
        }
    }

    private static void maybeLogTagStats() {
        long now = System.nanoTime();
        if (now < nextTagLog) {
            return;
        }
        nextTagLog = now + 2_000_000_000L;
        long[] coverageCount = COVERAGE_COUNT.clone();
        long[] coverageBytes = COVERAGE_BYTES.clone();
        java.util.Arrays.fill(COVERAGE_COUNT, 0);
        java.util.Arrays.fill(COVERAGE_BYTES, 0);
        StringBuilder tags = new StringBuilder();
        for (int t = 1; t < TAG_BYTES.length; t++) {
            if (TAG_BYTES[t] > 0) {
                tags.append(' ').append(tagName(t))
                        .append('=').append(TAG_COUNT[t]).append('/')
                        .append(TAG_BYTES[t] / 1024).append('K');
            }
            TAG_BYTES[t] = 0;
            TAG_COUNT[t] = 0;
        }
        StringBuilder line = new StringBuilder("feed tags: semantic-draw=")
                .append(coverageCount[COVERAGE_SEMANTIC]).append('/')
                .append(coverageBytes[COVERAGE_SEMANTIC] / 1024)
                .append("K generic-draw=")
                .append(coverageCount[COVERAGE_GENERIC]).append('/')
                .append(coverageBytes[COVERAGE_GENERIC] / 1024)
                .append("K other=")
                .append(coverageCount[COVERAGE_OTHER]).append('/')
                .append(coverageBytes[COVERAGE_OTHER] / 1024)
                .append('K').append(tags);
        RustVulkanMod.LOGGER.info(line.toString());
    }

    void flush() {
        if (position != expectedEnd) {
            throw new IllegalStateException("incomplete feed record: wrote " + position
                    + " of " + expectedEnd + " declared bytes before flush");
        }
        finishPoseRepeats();
        if (!GuiCapture.wire()) {
            // The Java renderer presents: nothing reads the feed. The staged
            // records are dropped here, at the one place they would cross to
            // the Rust renderer, so every producer keeps working unchanged.
            // -Drustvulkan.feed=true keeps the feed for comparing renderers.
            position = 0;
            expectedEnd = 0;
            writeEpoch++;
            return;
        }
        if (position > 0) {
            if (STATS) {
                accountSubmitted();
            }
            NativeRender.submit(buffer, position);
            position = 0;
            expectedEnd = 0;
            writeEpoch++;
            if (STATS) {
                maybeLogTagStats();
            }
        }
        // Recovery queued by submit/pollRescue runs here, not inside submit: its
        // reset + resend records must never write into a batch still being copied.
        NativeRender.drainRescue();
    }

}
