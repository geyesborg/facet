package org.soutalab.facet.impl.render.particle;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Contract test for the lookup/store split: the particle render path computes brightness
 * directly on a miss instead of allocating a capturing supplier per particle per pass, so
 * lookup/store must preserve getOrCompute's counters, capacity bound, and disabled behavior.
 */
class FacetParticleLightCacheLookupStoreTest {

    @Test
    void lookupMissThenStoreThenHit() {
        FacetParticleLightCache cache = new FacetParticleLightCache(4);
        assertEquals(FacetParticleLightCache.MISS, cache.lookup(1, 64, -2));
        assertEquals(0, cache.hits());
        assertEquals(1, cache.misses());

        cache.store(1, 64, -2, 0x00F000A0);
        assertEquals(0x00F000A0, cache.lookup(1, 64, -2));
        assertEquals(1, cache.hits());
        assertEquals(1, cache.misses());
        assertEquals(1, cache.size());
    }

    @Test
    void disabledLookupAndStoreRecordNothing() {
        FacetParticleLightCache cache = new FacetParticleLightCache(4);
        cache.store(1, 64, -2, 7);
        cache.setEnabled(false);
        assertEquals(FacetParticleLightCache.MISS, cache.lookup(1, 64, -2));
        cache.store(2, 64, -2, 9);
        assertEquals(0, cache.hits());
        assertEquals(0, cache.misses());
        assertEquals(0, cache.capped());
        assertEquals(0, cache.size());
    }

    @Test
    void storeRespectsCapacityAndFirstValueWins() {
        FacetParticleLightCache cache = new FacetParticleLightCache(1);
        cache.store(0, 64, 0, 11);
        cache.store(0, 64, 0, 22);
        assertEquals(11, cache.lookup(0, 64, 0));
        assertEquals(1, cache.size());

        cache.store(1, 64, 0, 33);
        // Both stores past the bound count as capped, as getOrCompute counted them before.
        assertEquals(2, cache.capped());
        assertEquals(FacetParticleLightCache.MISS, cache.lookup(1, 64, 0));
    }

    @Test
    void getOrComputeStillSharesTheSameEntriesAndCounters() {
        FacetParticleLightCache cache = new FacetParticleLightCache(4);
        cache.store(3, 64, 3, 0x00A000F0);
        assertEquals(0x00A000F0, cache.getOrCompute(3, 64, 3, () -> 0));
        assertEquals(1, cache.hits());
        assertEquals(0, cache.misses());
    }
}
