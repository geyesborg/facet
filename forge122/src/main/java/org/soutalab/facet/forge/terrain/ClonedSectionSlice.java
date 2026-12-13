package org.soutalab.facet.forge.terrain;

import net.minecraft.block.state.IBlockState;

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
 * bookkeeping, mutated only under that cache's monitor.
 */
final class ClonedSectionSlice {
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

    long[] ensureBacking(int len) {
        if (backingLongs == null || backingLongs.length < len) {
            backingLongs = new long[len];
        }
        backingLength = len;
        return backingLongs;
    }
}
