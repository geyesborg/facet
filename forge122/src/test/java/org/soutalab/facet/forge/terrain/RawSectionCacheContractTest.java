package org.soutalab.facet.forge.terrain;

import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.TestInstances;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * The shared section cache's contract (redesign PR-2): reference counting, the
 * table/epoch generation gate, detach-only invalidation, and the bounded LRU over
 * unreferenced slices. Exercised without a world - the cache is pure bookkeeping;
 * the world reads that fill a slice live in the scanner.
 */
class RawSectionCacheContractTest {

    @BeforeAll
    static void bootstrap() {
        // The releaseAll test builds a RawSectionNeighborhood, whose block access
        // touches Blocks.AIR at construction.
        Bootstrap.register();
    }

    private static ClonedSectionSlice slice(ForgeBlockFaceData table, long epoch) {
        ClonedSectionSlice slice = new ClonedSectionSlice();
        slice.table = table;
        slice.epoch = epoch;
        return slice;
    }

    @Test
    void installThenLookupHitsAndHoldsAreCounted() {
        RawSectionCache cache = new RawSectionCache();
        long key = RawSectionCache.packSection(1, 2, 3);
        ClonedSectionSlice installed = slice(null, 7L);
        cache.installSection(key, installed);
        assertEquals(1, installed.refs, "install counts the first hold");
        assertEquals(1, cache.cachedSections());
        assertEquals(0, cache.unreferencedSections());

        ClonedSectionSlice hit = cache.lookupSection(key, null, 7L);
        assertSame(installed, hit);
        assertEquals(2, installed.refs, "a hit takes another hold");

        cache.releaseSection(installed);
        assertEquals(1, installed.refs);
        assertEquals(0, cache.unreferencedSections(), "still held: not eviction-eligible");
        cache.releaseSection(installed);
        assertEquals(0, installed.refs);
        assertEquals(1, cache.unreferencedSections(), "the last release makes it reusable stock");

        assertSame(installed, cache.lookupSection(key, null, 7L),
                "an unreferenced slice is still served, not re-captured");
        assertEquals(0, cache.unreferencedSections());
        assertTrue(cache.hits() >= 2);
    }

    @Test
    void lookupMissesOnEmptyCache() {
        RawSectionCache cache = new RawSectionCache();
        assertNull(cache.lookupSection(RawSectionCache.packSection(0, 0, 0), null, 0L));
        assertNull(cache.lookupColumn(RawSectionCache.packColumn(0, 0)));
        assertEquals(2, cache.misses());
    }

    @Test
    void epochMismatchMissesAndDetachesTheStaleSlice() {
        RawSectionCache cache = new RawSectionCache();
        long key = RawSectionCache.packSection(4, 5, 6);
        ClonedSectionSlice stale = slice(null, 7L);
        cache.installSection(key, stale);
        cache.releaseSection(stale);
        assertEquals(1, cache.unreferencedSections());

        assertNull(cache.lookupSection(key, null, 8L),
                "a slice captured under another table epoch is never handed out");
        assertEquals(0, cache.cachedSections(), "the stale entry is detached on the spot");
        assertEquals(0, cache.unreferencedSections(),
                "detaching an unreferenced slice returns its stock count");

        cache.releaseSection(stale);
        assertEquals(0, cache.unreferencedSections(),
                "releasing a detached slice does not corrupt the counts");
    }

    @Test
    void tableIdentityMismatchMisses() {
        ForgeBlockFaceData a = allocateTable();
        ForgeBlockFaceData b = allocateTable();
        assumeTrue(a != null && b != null && a != b,
                "two uninitialised table instances are needed for the identity check");
        RawSectionCache cache = new RawSectionCache();
        long key = RawSectionCache.packSection(7, 8, 9);
        cache.installSection(key, slice(a, 3L));
        assertNull(cache.lookupSection(key, b, 3L),
                "dense ids are table-relative: another table's slice is a miss");
        assertEquals(0, cache.cachedSections());
    }

    @Test
    void invalidationDetachesButHoldersKeepTheirSlice() {
        RawSectionCache cache = new RawSectionCache();
        long key = RawSectionCache.packSection(2, 3, 4);
        ClonedSectionSlice held = slice(null, 1L);
        cache.installSection(key, held);

        cache.invalidateSection(key);
        assertEquals(0, cache.cachedSections());
        assertNull(cache.lookupSection(key, null, 1L), "a detached slice is not findable");
        assertFalse(held.inCache);
        assertEquals(1, held.refs, "the holder's count is untouched by invalidation");

        cache.releaseSection(held);
        assertEquals(0, held.refs);
        assertEquals(0, cache.unreferencedSections(),
                "a detached slice never re-enters the reusable stock");

        ClonedSectionSlice fresh = slice(null, 1L);
        cache.installSection(key, fresh);
        assertSame(fresh, cache.lookupSection(key, null, 1L),
                "the key accepts a fresh slice after invalidation");
    }

    @Test
    void invalidateColumnDropsTheColumnAndAllItsSectionsOnly() {
        RawSectionCache cache = new RawSectionCache();
        long colKey = RawSectionCache.packColumn(3, 4);
        cache.installColumn(colKey, new ClonedColumnSlice());
        for (int y = 0; y < 16; y++) {
            cache.installSection(RawSectionCache.packSection(3, y, 4), slice(null, 0L));
        }
        long otherKey = RawSectionCache.packSection(9, 9, 9);
        cache.installSection(otherKey, slice(null, 0L));
        assertEquals(17, cache.cachedSections());
        assertEquals(1, cache.cachedColumns());

        cache.invalidateColumn(colKey, 3, 4);

        assertEquals(0, cache.cachedColumns());
        assertEquals(1, cache.cachedSections(), "only the other column's section survives");
        assertNotNull(cache.lookupSection(otherKey, null, 0L));
        assertNull(cache.lookupColumn(colKey));
    }

    @Test
    void invalidateSectionBoxDropsExactlyTheBox() {
        RawSectionCache cache = new RawSectionCache();
        for (int x = 0; x < 5; x++) {
            cache.installSection(RawSectionCache.packSection(x, 4, 0), slice(null, 0L));
        }
        cache.invalidateSectionBox(1, 4, 0, 3, 4, 0);
        assertNull(cache.lookupSection(RawSectionCache.packSection(1, 4, 0), null, 0L));
        assertNull(cache.lookupSection(RawSectionCache.packSection(2, 4, 0), null, 0L));
        assertNull(cache.lookupSection(RawSectionCache.packSection(3, 4, 0), null, 0L));
        assertNotNull(cache.lookupSection(RawSectionCache.packSection(0, 4, 0), null, 0L));
        assertNotNull(cache.lookupSection(RawSectionCache.packSection(4, 4, 0), null, 0L));
    }

    @Test
    void lruEvictsEldestUnreferencedAndNeverAHeldSlice() {
        RawSectionCache cache = new RawSectionCache(3, 2);
        long heldKey = RawSectionCache.packSection(100, 0, 0);
        ClonedSectionSlice held = slice(null, 0L);
        cache.installSection(heldKey, held);

        long[] keys = new long[5];
        for (int i = 0; i < keys.length; i++) {
            keys[i] = RawSectionCache.packSection(i, 1, 0);
            ClonedSectionSlice s = slice(null, 0L);
            cache.installSection(keys[i], s);
            cache.releaseSection(s);
        }
        assertEquals(3, cache.unreferencedSections(), "the bound holds after the burst");
        assertTrue(cache.evictions() >= 2, "the eldest unreferenced slices were evicted");
        assertNull(cache.lookupSection(keys[0], null, 0L), "eldest evicted first");
        assertNull(cache.lookupSection(keys[1], null, 0L));
        assertNotNull(cache.lookupSection(keys[4], null, 0L), "the newest survive");
        assertSame(held, cache.lookupSection(heldKey, null, 0L),
                "a held slice is never evicted, however old");
    }

    @Test
    void evictedUnreferencedSliceIsPooledResetAndReused() {
        RawSectionCache cache = new RawSectionCache(1, 1, 1);
        long key0 = RawSectionCache.packSection(10, 0, 0);
        ClonedSectionSlice first = slice(null, 7L);
        first.storagePresent = true;
        first.storageNonEmpty = true;
        first.bitsPerEntry = 4;
        first.backingLongs = new long[] {1L, 2L};
        first.backingLength = 2;
        first.paletteStates[0] = Blocks.AIR.getDefaultState();
        first.paletteDenseIds[0] = 9;
        first.paletteDynamic[0] = true;
        first.paletteLive[0] = true;
        first.hasLive = true;
        first.paletteLength = 5;
        first.skyLight = new byte[ClonedSectionSlice.LIGHT_BYTES];
        first.blockLight = new byte[ClonedSectionSlice.LIGHT_BYTES];
        cache.installSection(key0, first);
        cache.releaseSection(first);
        assertEquals(1, cache.unreferencedSections());
        assertEquals(0, cache.pooledSections(),
                "an unreferenced slice still held by the cache is not pooled");

        long key1 = RawSectionCache.packSection(11, 0, 0);
        ClonedSectionSlice second = slice(null, 7L);
        cache.installSection(key1, second);
        cache.releaseSection(second);

        assertFalse(first.inCache);
        assertEquals(0, first.refs);
        assertEquals(1, cache.pooledSections(), "LRU eviction returns the eldest slice to the pool");
        assertEquals(0, first.epoch);
        assertNull(first.table);
        assertFalse(first.storagePresent);
        assertFalse(first.storageNonEmpty);
        assertEquals(0, first.bitsPerEntry);
        assertEquals(0, first.backingLength);
        assertNull(first.backingLongs);
        assertEquals(0, first.paletteLength);
        assertFalse(first.hasLive);
        assertNull(first.skyLight);
        assertNull(first.blockLight);
        for (int i = 0; i < 256; i++) {
            assertNull(first.paletteStates[i], "palette states reset to null at " + i);
            assertEquals(0, first.paletteDenseIds[i]);
            assertFalse(first.paletteDynamic[i]);
            assertFalse(first.paletteLive[i]);
        }

        ClonedSectionSlice acquired = cache.acquireSection();
        assertSame(first, acquired, "the next cache miss acquires the recycled slice");
        assertEquals(0, cache.pooledSections());
        assertNotNull(acquired.paletteStates, "the pooled slice keeps its palette arrays");
        assertNotNull(acquired.paletteDenseIds);
        assertNotNull(acquired.paletteDynamic);
        assertNotNull(acquired.paletteLive);

        cache.recycleUnusedSection(acquired);
        assertEquals(1, cache.pooledSections(), "a declined capture can return its slice");
        assertSame(acquired, cache.acquireSection(),
                "the recycled declined slice is handed out again");
        assertEquals(0, cache.pooledSections());
    }

    @Test
    void heldAndStillCachedSlicesAreNeverPooled() {
        RawSectionCache cache = new RawSectionCache(4, 2, 4);

        long heldKey = RawSectionCache.packSection(20, 0, 0);
        ClonedSectionSlice held = slice(null, 3L);
        cache.installSection(heldKey, held);
        cache.invalidateSection(heldKey);
        assertEquals(0, cache.pooledSections(), "a detached slice with a live hold is not pooled");
        ClonedSectionSlice firstAcquire = cache.acquireSection();
        assertNotSame(held, firstAcquire, "a held slice is never handed out from the pool");
        assertEquals(1, held.refs, "the holder's count is untouched");
        assertEquals(3L, held.epoch, "a held slice is not reset while its holder reads it");
        assertNull(cache.lookupSection(heldKey, null, 3L));

        long cachedKey = RawSectionCache.packSection(21, 0, 0);
        ClonedSectionSlice cached = slice(null, 5L);
        cache.installSection(cachedKey, cached);
        cache.releaseSection(cached);
        assertEquals(0, cache.pooledSections(),
                "an unreferenced slice that is still cached is not pooled");
        ClonedSectionSlice secondAcquire = cache.acquireSection();
        assertNotSame(cached, secondAcquire, "a cached slice is never handed out from the pool");
        assertNotSame(held, secondAcquire);

        cache.releaseSection(held);
        assertEquals(1, cache.pooledSections(),
                "only the last hold release makes a detached slice poolable");
        ClonedSectionSlice pooled = cache.acquireSection();
        assertSame(held, pooled, "the released slice is the one reused");
    }

    @Test
    void poolIsBoundedAndClearedByClear() {
        RawSectionCache cache = new RawSectionCache(4, 2, 1);
        long keyA = RawSectionCache.packSection(30, 0, 0);
        ClonedSectionSlice a = slice(null, 0L);
        cache.installSection(keyA, a);
        cache.releaseSection(a);
        cache.invalidateSection(keyA);
        assertEquals(1, cache.pooledSections());

        long keyB = RawSectionCache.packSection(31, 0, 0);
        ClonedSectionSlice b = slice(null, 0L);
        cache.installSection(keyB, b);
        cache.releaseSection(b);
        cache.invalidateSection(keyB);
        assertEquals(1, cache.pooledSections(), "the pool bound holds");

        ClonedSectionSlice acquired = cache.acquireSection();
        assertSame(a, acquired);
        assertNotSame(b, acquired, "a slice over the pool bound is dropped, not pooled");
        assertEquals(0, cache.pooledSections());

        long keyC = RawSectionCache.packSection(32, 0, 0);
        ClonedSectionSlice c = slice(null, 1L);
        cache.installSection(keyC, c);
        cache.releaseSection(c);
        cache.invalidateSection(keyC);
        assertEquals(1, cache.pooledSections());

        long heldKey = RawSectionCache.packSection(33, 0, 0);
        ClonedSectionSlice held = slice(null, 2L);
        cache.installSection(heldKey, held);
        long detachedKey = RawSectionCache.packSection(34, 0, 0);
        ClonedSectionSlice detachedHeld = slice(null, 3L);
        cache.installSection(detachedKey, detachedHeld);
        cache.invalidateSection(detachedKey);
        assertEquals(1, detachedHeld.refs, "detached but still held before clear");
        cache.clear();
        assertEquals(0, cache.pooledSections(), "clear() empties the reuse pool");
        ClonedSectionSlice afterClear = cache.acquireSection();
        assertNotSame(c, afterClear, "a cleared pooled slice is not handed out");

        cache.releaseSection(held);
        cache.releaseSection(detachedHeld);
        assertEquals(0, cache.pooledSections(),
                "neither a cached nor a detached-held slice repopulates the pool after clear()");
    }

    @Test
    void releaseAllReturnsEveryHoldAndClearsTheHeldArrays() {
        RawSectionCache cache = new RawSectionCache();
        RawSectionNeighborhood raw = new RawSectionNeighborhood();
        raw.heldSlices = new ClonedSectionSlice[27];
        raw.heldColumns = new ClonedColumnSlice[9];
        ClonedSectionSlice[] slices = new ClonedSectionSlice[3];
        for (int i = 0; i < slices.length; i++) {
            long key = RawSectionCache.packSection(i, i, i);
            slices[i] = slice(null, 0L);
            cache.installSection(key, slices[i]);
            raw.heldSlices[i * 7] = cache.lookupSection(key, null, 0L);
            assertEquals(2, slices[i].refs, "install hold plus assembly hold");
        }
        ClonedColumnSlice column = new ClonedColumnSlice();
        long colKey = RawSectionCache.packColumn(1, 1);
        cache.installColumn(colKey, column);
        raw.heldColumns[4] = cache.lookupColumn(colKey);

        cache.releaseAll(raw);

        for (ClonedSectionSlice s : slices) {
            assertEquals(1, s.refs, "releaseAll returns exactly the assembly holds");
        }
        assertEquals(1, column.refs);
        for (ClonedSectionSlice s : raw.heldSlices) {
            assertNull(s, "the held arrays are cleared for pooled reuse");
        }
        for (ClonedColumnSlice c : raw.heldColumns) {
            assertNull(c);
        }
    }

    @Test
    void clearDetachesEverythingAndLateReleasesStayHarmless() {
        RawSectionCache cache = new RawSectionCache();
        ClonedSectionSlice held = slice(null, 0L);
        long key = RawSectionCache.packSection(5, 5, 5);
        cache.installSection(key, held);
        ClonedSectionSlice idle = slice(null, 0L);
        long idleKey = RawSectionCache.packSection(6, 6, 6);
        cache.installSection(idleKey, idle);
        cache.releaseSection(idle);
        assertEquals(1, cache.unreferencedSections());

        cache.clear();

        assertEquals(0, cache.cachedSections());
        assertEquals(0, cache.unreferencedSections());
        assertNull(cache.lookupSection(key, null, 0L));
        cache.releaseSection(held);
        cache.releaseSection(idle);
        assertEquals(0, cache.unreferencedSections(),
                "releases landing after a clear do not resurrect stock");
    }

    /**
     * Two distinct table references without running the (private, atlas-bound)
     * constructor: the cache only ever identity-compares the reference, so an
     * uninitialised instance is a faithful stand-in. Null when the allocation
     * route is unavailable, in which case the identity test skips.
     */
    private static ForgeBlockFaceData allocateTable() {
        try {
            return TestInstances.allocate(ForgeBlockFaceData.class);
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            return null;
        }
    }
}
