package org.soutalab.facet.forge.terrain;

import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;

import java.util.ArrayDeque;
import java.util.Iterator;

/**
 * The reference-counted per-section raw cache of redesign PR-2 (probe
 * {@code facet.terrain.sharedSectionCache}, driven from {@code FacetTerrainDriver}):
 * {@link ClonedSectionSlice}s and {@link ClonedColumnSlice}s captured once from the
 * live world and shared by every overlapping neighbourhood build, instead of the
 * per-build 3&times;3&times;3 full clone.
 * <p>
 * Ownership and lifetime: a lookup that hits returns the slice with its reference
 * count already incremented; the caller records the hold on the neighbourhood
 * ({@link RawSectionNeighborhood}'s held arrays) and {@link #releaseAll} returns
 * every hold when the build completes. A freshly captured slice enters through
 * {@link #installSection} / {@link #installColumn} with its first hold already
 * counted. Slices with no holds stay cached for reuse, bounded by
 * {@link #MAX_UNREFERENCED_SLICES} / {@link #MAX_UNREFERENCED_COLUMNS} with
 * least-recently-used eviction (the redesign verdict's bound against reference-count
 * leaks pinning the cache open); a held slice is never evicted. Evicted, detached,
 * or replaced slices that carry neither a cache entry nor any hold are reset and
 * pooled up to {@link #MAX_POOLED_SLICES}, so a later miss reuses the slice and
 * its palette/light/backing capacities instead of allocating fresh arrays.
 * <p>
 * Invalidation never mutates a slice: it detaches the entry from the map, so holders
 * keep their consistent snapshot and only future lookups miss. The driver invalidates
 * from every seat that learns the world changed - chunk load / unload / re-send,
 * section vanish, block-area rebuilds, light promotion, the light-fingerprint sweep -
 * and a lookup also misses when the slice's face table or column-tint epoch no longer
 * matches the caller's, which is what retires slices across a table rebuild.
 * <p>
 * All methods are synchronized: lookups and installs run on the render thread, but a
 * build's completion callback can release its holds from a mesh worker thread. The
 * critical sections are map operations only; the world reads that fill a fresh slice
 * happen outside this class, before install.
 */
final class RawSectionCache {
    static final int MAX_UNREFERENCED_SLICES = 1024;
    static final int MAX_UNREFERENCED_COLUMNS = 256;
    static final int MAX_POOLED_SLICES = 256;

    private final int maxUnreferencedSlices;
    private final int maxUnreferencedColumns;
    private final int maxPooledSlices;
    // Unreferenced, uncached slices whose captured arrays can be reused by a later
    // miss instead of allocating a fresh ClonedSectionSlice (and its palette/light/
    // backing arrays) while flying. LIFO keeps recently used buffers warm.
    private final ArrayDeque<ClonedSectionSlice> sectionPool = new ArrayDeque<>();
    // Primitive-keyed linked tables: every neighbourhood build probes these per
    // section/column (27 + 9 lookups), and the boxed access-order LinkedHashMaps
    // boxed the packed long key on each probe, install and detach. The LRU order
    // is kept exact by moving to last on the same seats the access-order map
    // moved on - lookup/peek gets and install puts; invalidation gets are plain,
    // because the entry is detached immediately after and survivor order is the
    // same either way.
    private final Long2ObjectLinkedOpenHashMap<ClonedSectionSlice> sections =
            new Long2ObjectLinkedOpenHashMap<>(256);
    private final Long2ObjectLinkedOpenHashMap<ClonedColumnSlice> columns =
            new Long2ObjectLinkedOpenHashMap<>(64);

    RawSectionCache() {
        this(MAX_UNREFERENCED_SLICES, MAX_UNREFERENCED_COLUMNS, MAX_POOLED_SLICES);
    }

    /**
     * Test seam: the production bounds, shrunk so eviction is exercisable without a
     * thousand slices; the reuse-pool bound shrinks with the shrunken cache bound.
     */
    RawSectionCache(int maxUnreferencedSlices, int maxUnreferencedColumns) {
        this(maxUnreferencedSlices, maxUnreferencedColumns,
                Math.min(MAX_POOLED_SLICES, Math.max(0, maxUnreferencedSlices)));
    }

    /** Test seam with an explicit reuse-pool bound. */
    RawSectionCache(int maxUnreferencedSlices, int maxUnreferencedColumns, int maxPooledSlices) {
        this.maxUnreferencedSlices = maxUnreferencedSlices;
        this.maxUnreferencedColumns = maxUnreferencedColumns;
        this.maxPooledSlices = Math.max(0, maxPooledSlices);
    }
    private int unreferencedSlices;
    private int unreferencedColumns;

    // Diagnostic counters for the A/B leg and the contract tests; the hot path pays
    // one increment per lookup, nothing more.
    private long hits;
    private long misses;
    private long installs;
    private long evictions;
    private long invalidations;
    /** Bumped by clear(): slices from an older session must not enter the pool. */
    private long generation;

    /** The cache's own section packing; driver-side callers convert their keys to coordinates first. */
    static long packSection(int x, int y, int z) {
        return ((long) (x & 0x3FFFFF) << 42) | ((long) (z & 0x3FFFFF) << 20) | (y & 0xFFFFF);
    }

    /** The cache's own column packing (the chunk position packing, for familiarity). */
    static long packColumn(int cx, int cz) {
        return net.minecraft.util.math.ChunkPos.asLong(cx, cz);
    }

    // ------------------------------------------------------------------
    // Lookup / install / release
    // ------------------------------------------------------------------

    /**
     * Hands out a slice for a cache miss: a reset slice from the bounded reuse pool
     * when one is available, otherwise a fresh slice. The caller owns it until it is
     * installed or recycled back through {@link #recycleUnusedSection}.
     */
    synchronized ClonedSectionSlice acquireSection() {
        ClonedSectionSlice slice = sectionPool.pollLast();
        if (slice == null) {
            slice = new ClonedSectionSlice();
        } else {
            slice.pooled = false;
            slice.reset();
        }
        slice.cacheGeneration = generation;
        return slice;
    }

    /**
     * Returns an acquired slice that was never installed (a declined capture) to
     * the reuse pool; guarded like every recycle against held or cached slices.
     */
    synchronized void recycleUnusedSection(ClonedSectionSlice slice) {
        recycleSection(slice);
    }

    /**
     * Returns the cached slice for the key with a hold already taken, or {@code null}
     * when there is none or the slice was captured against another face table / epoch
     * (a stale-generation entry is detached on the spot, so it cannot be handed out
     * again and does not linger against the bound).
     */
    synchronized ClonedSectionSlice lookupSection(long key, ForgeBlockFaceData table, long epoch) {
        ClonedSectionSlice slice = sections.getAndMoveToLast(key);
        if (slice == null) {
            misses++;
            return null;
        }
        if (slice.table != table || slice.epoch != epoch) {
            detachSection(key, slice);
            misses++;
            return null;
        }
        if (slice.refs == 0) {
            unreferencedSlices--;
        }
        slice.refs++;
        hits++;
        return slice;
    }

    /**
     * Whether a current-generation slice is cached for the key, taking no hold
     * and moving no counter. The cold-fill warm split uses it to skip sections
     * whose palette states were already populated when their slice was
     * installed; the capture that follows takes the real hold.
     */
    synchronized boolean peekSection(long key, ForgeBlockFaceData table, long epoch) {
        ClonedSectionSlice slice = sections.getAndMoveToLast(key);
        return slice != null && slice.table == table && slice.epoch == epoch;
    }

    /** Column counterpart of {@link #lookupSection}; column data carries no table generation. */
    synchronized ClonedColumnSlice lookupColumn(long key) {
        ClonedColumnSlice slice = columns.getAndMoveToLast(key);
        if (slice == null) {
            misses++;
            return null;
        }
        if (slice.refs == 0) {
            unreferencedColumns--;
        }
        slice.refs++;
        hits++;
        return slice;
    }

    /**
     * Enters a freshly captured slice under its key with its first hold counted. Any
     * previous entry for the key is detached (its holders keep it; it just stops
     * being findable).
     */
    synchronized void installSection(long key, ClonedSectionSlice slice) {
        if (slice.pooled) {
            sectionPool.remove(slice);
            slice.pooled = false;
        }
        slice.cacheGeneration = generation;
        // A manually built slice may not have gone through capture/buffer paths;
        // mark it so a later detach resets every field before pooling.
        slice.markDirty();
        ClonedSectionSlice previous = sections.putAndMoveToLast(key, slice);
        if (previous != null && previous != slice) {
            detachEntry(previous);
        }
        slice.inCache = true;
        slice.refs = 1;
        installs++;
        trimSections();
    }

    /** Column counterpart of {@link #installSection}. */
    synchronized void installColumn(long key, ClonedColumnSlice slice) {
        ClonedColumnSlice previous = columns.putAndMoveToLast(key, slice);
        if (previous != null && previous != slice) {
            detachEntry(previous);
        }
        slice.inCache = true;
        slice.refs = 1;
        installs++;
        trimColumns();
    }

    /** Returns one hold on a section slice; a slice whose last hold leaves becomes eviction-eligible. */
    synchronized void releaseSection(ClonedSectionSlice slice) {
        if (slice == null || slice.refs <= 0) {
            return;
        }
        if (--slice.refs == 0) {
            if (slice.inCache) {
                unreferencedSlices++;
                trimSections();
            } else {
                recycleSection(slice);
            }
        }
    }

    /** Column counterpart of {@link #releaseSection}. */
    synchronized void releaseColumn(ClonedColumnSlice slice) {
        if (slice == null || slice.refs <= 0) {
            return;
        }
        if (--slice.refs == 0 && slice.inCache) {
            unreferencedColumns++;
            trimColumns();
        }
    }

    /**
     * Returns every hold a neighbourhood recorded and clears its held arrays, so the
     * neighbourhood can go back to the scheduler pool without carrying references
     * into its next (possibly uncached) capture.
     */
    synchronized void releaseAll(RawSectionNeighborhood raw) {
        if (raw.heldSlices != null) {
            for (ClonedSectionSlice slice : raw.heldSlices) {
                if (slice != null) {
                    releaseSection(slice);
                }
            }
            java.util.Arrays.fill(raw.heldSlices, null);
        }
        if (raw.heldColumns != null) {
            for (ClonedColumnSlice column : raw.heldColumns) {
                if (column != null) {
                    releaseColumn(column);
                }
            }
            java.util.Arrays.fill(raw.heldColumns, null);
        }
    }

    // ------------------------------------------------------------------
    // Invalidation (driver funnels; detach-only, never mutates a slice)
    // ------------------------------------------------------------------

    synchronized void invalidateSection(long key) {
        ClonedSectionSlice slice = sections.get(key);
        if (slice != null) {
            detachSection(key, slice);
            invalidations++;
        }
    }

    /** Detaches one column and every section slice it carries (chunk unload / re-send / arrival). */
    synchronized void invalidateColumn(long colKey, int cx, int cz) {
        ClonedColumnSlice column = columns.get(colKey);
        if (column != null) {
            detachColumn(colKey, column);
            invalidations++;
        }
        for (int y = 0; y < 16; y++) {
            invalidateSection(packSection(cx, y, cz));
        }
    }

    /** Detaches every section slice in the inclusive section box (the block-edit light reach). */
    synchronized void invalidateSectionBox(int x0, int y0, int z0, int x1, int y1, int z1) {
        for (int x = x0; x <= x1; x++) {
            for (int y = y0; y <= y1; y++) {
                for (int z = z0; z <= z1; z++) {
                    invalidateSection(packSection(x, y, z));
                }
            }
        }
    }

    /**
     * Detaches the 3&times;3&times;3 of slices around a section plus the 3&times;3 of
     * column slices around its column: the light-fingerprint sweep's footprint, used
     * when the live light no longer matches what a resident mesh was built from.
     */
    synchronized void invalidateNeighbourhoodOf(int sx, int sy, int sz) {
        invalidateSectionBox(sx - 1, Math.max(0, sy - 1), sz - 1,
                sx + 1, Math.min(15, sy + 1), sz + 1);
        for (int cx = sx - 1; cx <= sx + 1; cx++) {
            for (int cz = sz - 1; cz <= sz + 1; cz++) {
                long colKey = packColumn(cx, cz);
                ClonedColumnSlice column = columns.get(colKey);
                if (column != null) {
                    detachColumn(colKey, column);
                    invalidations++;
                }
            }
        }
    }

    /** Drops every entry (world switch). Held slices stay valid for their holders. */
    synchronized void clear() {
        for (ClonedSectionSlice slice : sections.values()) {
            slice.inCache = false;
        }
        for (ClonedColumnSlice column : columns.values()) {
            column.inCache = false;
        }
        sections.clear();
        columns.clear();
        sectionPool.clear();
        // Any slice acquired, installed, or detached-held before this clear is
        // from the retired session and must not repopulate the pool on release.
        generation++;
        unreferencedSlices = 0;
        unreferencedColumns = 0;
    }

    // ------------------------------------------------------------------
    // Bookkeeping
    // ------------------------------------------------------------------

    private void detachSection(long key, ClonedSectionSlice slice) {
        if (sections.get(key) == slice) {
            sections.remove(key);
        }
        detachEntry(slice);
    }

    private void detachColumn(long key, ClonedColumnSlice slice) {
        if (columns.get(key) == slice) {
            columns.remove(key);
        }
        detachEntry(slice);
    }

    private void detachEntry(ClonedSectionSlice slice) {
        if (slice.inCache) {
            slice.inCache = false;
            if (slice.refs == 0) {
                unreferencedSlices--;
                recycleSection(slice);
            }
        }
    }

    /**
     * Pools a slice only when no cache entry and no consumer hold references it.
     * The reset moves reusable buffers behind the private scratch fields and puts
     * every published field back to its fresh-instance value.
     */
    private void recycleSection(ClonedSectionSlice slice) {
        if (slice == null || slice.inCache || slice.refs != 0
                || slice.pooled || slice.cacheGeneration != generation) {
            return;
        }
        if (maxPooledSlices <= 0 || sectionPool.size() >= maxPooledSlices) {
            return;
        }
        // Force the clear even if the slice still claims to be pristine: external
        // field writes are not allowed to survive into the next capture.
        slice.markDirty();
        slice.reset();
        slice.pooled = true;
        sectionPool.addLast(slice);
    }

    private void detachEntry(ClonedColumnSlice slice) {
        if (slice.inCache) {
            slice.inCache = false;
            if (slice.refs == 0) {
                unreferencedColumns--;
            }
        }
    }

    private void trimSections() {
        if (unreferencedSlices <= maxUnreferencedSlices) {
            return;
        }
        Iterator<Long2ObjectMap.Entry<ClonedSectionSlice>> it =
                sections.long2ObjectEntrySet().iterator();
        while (it.hasNext() && unreferencedSlices > maxUnreferencedSlices) {
            ClonedSectionSlice slice = it.next().getValue();
            if (slice.refs == 0) {
                it.remove();
                slice.inCache = false;
                unreferencedSlices--;
                evictions++;
                recycleSection(slice);
            }
        }
    }

    private void trimColumns() {
        if (unreferencedColumns <= maxUnreferencedColumns) {
            return;
        }
        Iterator<Long2ObjectMap.Entry<ClonedColumnSlice>> it =
                columns.long2ObjectEntrySet().iterator();
        while (it.hasNext() && unreferencedColumns > maxUnreferencedColumns) {
            ClonedColumnSlice slice = it.next().getValue();
            if (slice.refs == 0) {
                it.remove();
                slice.inCache = false;
                unreferencedColumns--;
                evictions++;
            }
        }
    }

    // ------------------------------------------------------------------
    // Diagnostics (A/B leg + contract tests)
    // ------------------------------------------------------------------

    synchronized long hits() {
        return hits;
    }

    synchronized long misses() {
        return misses;
    }

    synchronized long installs() {
        return installs;
    }

    synchronized long evictions() {
        return evictions;
    }

    synchronized long invalidations() {
        return invalidations;
    }

    synchronized int cachedSections() {
        return sections.size();
    }

    synchronized int cachedColumns() {
        return columns.size();
    }

    synchronized int unreferencedSections() {
        return unreferencedSlices;
    }

    synchronized int unreferencedColumns() {
        return unreferencedColumns;
    }

    synchronized int pooledSections() {
        return sectionPool.size();
    }
}
