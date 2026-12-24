package org.soutalab.facet.forge.terrain;

import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Perf seat 75 (#1822): the shared section cache's two tables are primitive-keyed
 * linked maps instead of boxed access-order {@code LinkedHashMap<Long, ...>}s, so
 * the per-capture probes (27 section + 9 column lookups) stop boxing the packed
 * key. The LRU contract must stay exact: a lookup, a peek and a reinstall each
 * move their entry to the newest end, exactly as the access-order map did, so
 * eviction still takes the eldest unreferenced slice first.
 */
class RawSectionCachePrimitiveTablesContractTest {

    private static ClonedSectionSlice slice() {
        ClonedSectionSlice slice = new ClonedSectionSlice();
        slice.table = null;
        slice.epoch = 0L;
        return slice;
    }

    private static long key(int i) {
        return RawSectionCache.packSection(i, 1, 0);
    }

    private static void installReleased(RawSectionCache cache, long key) {
        ClonedSectionSlice slice = slice();
        cache.installSection(key, slice);
        cache.releaseSection(slice);
    }

    @Test
    void bothTablesArePrimitiveKeyed() throws Exception {
        for (String name : new String[] {"sections", "columns"}) {
            Field field = RawSectionCache.class.getDeclaredField(name);
            assertEquals(Long2ObjectLinkedOpenHashMap.class, field.getType(),
                    name + " must not box the packed long key");
        }
    }

    @Test
    void lookupMovesEntryToNewestSoEvictionTakesTheNextEldest() {
        RawSectionCache cache = new RawSectionCache(3, 2);
        installReleased(cache, key(0));
        installReleased(cache, key(1));
        installReleased(cache, key(2));

        ClonedSectionSlice touched = cache.lookupSection(key(0), null, 0L);
        assertNotNull(touched);
        cache.releaseSection(touched);

        installReleased(cache, key(3));
        assertEquals(3, cache.unreferencedSections(), "the bound holds");
        assertNull(cache.lookupSection(key(1), null, 0L),
                "key(1) became eldest once the lookup refreshed key(0)");
        assertNotNull(cache.lookupSection(key(0), null, 0L));
        assertNotNull(cache.lookupSection(key(2), null, 0L));
        assertNotNull(cache.lookupSection(key(3), null, 0L));
    }

    @Test
    void peekAlsoRefreshesLruPosition() {
        RawSectionCache cache = new RawSectionCache(3, 2);
        installReleased(cache, key(0));
        installReleased(cache, key(1));
        installReleased(cache, key(2));

        assertTrue(cache.peekSection(key(0), null, 0L));
        assertEquals(3, cache.unreferencedSections(), "peek takes no hold");

        installReleased(cache, key(3));
        assertNull(cache.lookupSection(key(1), null, 0L),
                "the peek refreshed key(0), as the access-order get did");
        assertNotNull(cache.lookupSection(key(0), null, 0L));
    }

    @Test
    void reinstallMovesKeyToNewestAndDetachesThePreviousSlice() {
        RawSectionCache cache = new RawSectionCache(3, 2);
        ClonedSectionSlice first = slice();
        cache.installSection(key(0), first);
        cache.releaseSection(first);
        installReleased(cache, key(1));
        installReleased(cache, key(2));

        ClonedSectionSlice replacement = slice();
        cache.installSection(key(0), replacement);
        cache.releaseSection(replacement);
        assertTrue(replacement.inCache, "the replacement is the cached slice");
        assertFalse(first.inCache, "the previous slice was detached");

        installReleased(cache, key(3));
        assertNull(cache.lookupSection(key(1), null, 0L),
                "reinstalling key(0) refreshed it; key(1) is eldest");
        assertSame(replacement, cache.lookupSection(key(0), null, 0L));
    }

    @Test
    void columnLookupRefreshesAndEvictsEldestColumn() {
        RawSectionCache cache = new RawSectionCache(3, 2);
        long[] cols = new long[3];
        for (int i = 0; i < cols.length; i++) {
            cols[i] = RawSectionCache.packColumn(i, 7);
        }
        for (int i = 0; i < 2; i++) {
            ClonedColumnSlice column = new ClonedColumnSlice();
            cache.installColumn(cols[i], column);
            cache.releaseColumn(column);
        }
        ClonedColumnSlice touched = cache.lookupColumn(cols[0]);
        assertNotNull(touched);
        cache.releaseColumn(touched);

        ClonedColumnSlice newest = new ClonedColumnSlice();
        cache.installColumn(cols[2], newest);
        cache.releaseColumn(newest);

        assertEquals(2, cache.unreferencedColumns(), "the column bound holds");
        assertNull(cache.lookupColumn(cols[1]), "eldest column evicted");
        assertNotNull(cache.lookupColumn(cols[0]));
        assertNotNull(cache.lookupColumn(cols[2]));
    }
}
