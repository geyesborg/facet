package org.soutalab.facet.forge.terrain;

/**
 * One chunk column's cloned raw data for the shared section cache (redesign PR-2):
 * the presence flag, the 256-entry height map and the 256-entry biome array that
 * {@code ForgeSectionScanner.captureRaw} clones per column into every
 * {@link RawSectionNeighborhood}. Column data is shared by the three vertical
 * sections a neighbourhood takes from the column, and - unlike section data - it is
 * keyed and invalidated per column: a block edit rewrites the height map of exactly
 * the column it lands in, while chunk load / unload / re-send replaces the whole
 * column at once.
 * <p>
 * Immutable after capture, like {@link ClonedSectionSlice}; the reference count and
 * the cache-membership flag are {@link RawSectionCache}'s bookkeeping.
 */
final class ClonedColumnSlice {
    boolean present;
    final int[] heightMap = new int[256];
    final byte[] biomeArray = new byte[256];

    /** Live neighbourhood holds; only mutated by {@link RawSectionCache}. */
    int refs;
    /** Whether the cache map currently holds this slice under its key. */
    boolean inCache;
}
