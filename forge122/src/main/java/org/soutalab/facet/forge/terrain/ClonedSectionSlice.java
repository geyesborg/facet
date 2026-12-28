package org.soutalab.facet.forge.terrain;

import net.minecraft.block.state.IBlockState;

import java.util.Arrays;

/**
 * One section's cloned raw data, captured once on the render thread and shared by
 * reference across every neighbourhood that overlaps it (redesign PR-2, probe
 * {@code facet.terrain.sharedSectionCache}): the per-build 3&times;3&times;3 clone in
 * {@code ForgeSectionScanner.captureRaw} used to re-copy all 27 sections for every
 * single-section build, so a section loaded once was cloned up to 27 times. A slice is
 * the same bulk-copied data {@link RawSectionNeighborhood} used to own per cell -
 * palette states with their table-mapped dense ids, the packed backing longs, the two
 * light arrays - held in one object the neighbourhood assembles as a view instead.
 * <p>
 * A slice is immutable after capture: invalidation never edits one, it only drops the
 * cache's reference (see {@link RawSectionCache}), so a build that already assembled
 * the slice into its neighbourhood keeps a consistent point-in-time snapshot - the
 * same semantics the per-build clone gave it. The palette dense ids are mapped
 * through the face table that was current at capture time, so the slice also records
 * that table and its column-tint epoch; a lookup against a different table or epoch
 * is a miss, mirroring the scanner's own static state-cache discipline.
 * <p>
 * The reference count and the cache-membership flag are {@link RawSectionCache}'s
 * bookkeeping, mutated only under that cache's monitor. A slice is immutable while
 * cached or held; once it is both uncached and unreferenced, the cache may reset
 * every logical field and pool it for the next miss while retaining its array
 * capacities behind private scratch fields.
 */
final class ClonedSectionSlice {
    /** Length of each cloned light array (a 16x16x16 nibble array). */
    static final int LIGHT_BYTES = 2048;

    boolean storagePresent;
    boolean storageNonEmpty;
    int bitsPerEntry;
    long[] backingLongs;
    int backingLength;
    final IBlockState[] paletteStates = new IBlockState[256];
    final int[] paletteDenseIds = new int[256];
    final boolean[] paletteDynamic = new boolean[256];
    /** Palette entries whose cells must be read from the live world ({@code captureLiveCells}). */
    final boolean[] paletteLive = new boolean[256];
    boolean hasLive;
    int paletteLength;
    byte[] skyLight;
    byte[] blockLight;

    /** The face table the dense ids were mapped through (identity-compared). */
    ForgeBlockFaceData table;
    /** The table's column-tint epoch at capture time. */
    long epoch;
    /** Live neighbourhood holds; only mutated by {@link RawSectionCache}. */
    int refs;
    /** Whether the cache map currently holds this slice under its key. */
    boolean inCache;

    // Reusable capacity buffers for pooled slices. They stay private to the slice
    // and are never published through the captured fields until the next capture
    // overwrites their full length, so resetting the public fields to their fresh
    // null defaults loses no reuse capacity.
    private long[] backingScratch;
    private byte[] skyLightScratch;
    private byte[] blockLightScratch;
    /** Whether the slice currently rests in the cache's reuse pool. */
    boolean pooled;
    /** Cache session generation this slice was acquired/installed under. */
    long cacheGeneration;
    /** Whether every logical field and palette array still has its fresh default. */
    private boolean pristine = true;

    /** Marks this slice as carrying captured or externally written state. */
    void markDirty() {
        pristine = false;
    }

    /**
     * Restores every captured field and palette array to its fresh-instance value,
     * retaining only the private capacity buffers for the next capture.
     */
    void reset() {
        if (pristine) {
            return;
        }
        storagePresent = false;
        storageNonEmpty = false;
        bitsPerEntry = 0;
        if (backingLongs != null) {
            if (backingScratch == null || backingScratch.length < backingLongs.length) {
                backingScratch = backingLongs;
            }
            backingLongs = null;
        }
        backingLength = 0;
        Arrays.fill(paletteStates, null);
        Arrays.fill(paletteDenseIds, 0);
        Arrays.fill(paletteDynamic, false);
        Arrays.fill(paletteLive, false);
        hasLive = false;
        paletteLength = 0;
        if (skyLight != null) {
            if (skyLight.length == LIGHT_BYTES) {
                skyLightScratch = skyLight;
            }
            skyLight = null;
        }
        if (blockLight != null) {
            if (blockLight.length == LIGHT_BYTES) {
                blockLightScratch = blockLight;
            }
            blockLight = null;
        }
        table = null;
        epoch = 0L;
        refs = 0;
        inCache = false;
        pooled = false;
        cacheGeneration = 0L;
        pristine = true;
    }

    /**
     * Returns a buffer of exactly {@code len} longs: the retained buffer when its
     * capacity matches, otherwise a fresh allocation. Exact length keeps the
     * captured backing array identical to a fresh slice's.
     */
    long[] ensureBacking(int len) {
        long[] buf = backingScratch;
        if (buf == null || buf.length != len) {
            buf = new long[len];
            backingScratch = buf;
        }
        backingLongs = buf;
        backingLength = len;
        return buf;
    }

    /** Returns the retained 2048-byte sky-light buffer and publishes it on the slice. */
    byte[] skyLightBuffer() {
        byte[] buf = skyLightScratch;
        if (buf == null || buf.length != LIGHT_BYTES) {
            buf = new byte[LIGHT_BYTES];
            skyLightScratch = buf;
        }
        skyLight = buf;
        return buf;
    }

    /** Returns the retained 2048-byte block-light buffer and publishes it on the slice. */
    byte[] blockLightBuffer() {
        byte[] buf = blockLightScratch;
        if (buf == null || buf.length != LIGHT_BYTES) {
            buf = new byte[LIGHT_BYTES];
            blockLightScratch = buf;
        }
        blockLight = buf;
        return buf;
    }
}
