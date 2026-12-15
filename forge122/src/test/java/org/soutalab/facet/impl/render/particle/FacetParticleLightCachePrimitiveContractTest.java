package org.soutalab.facet.impl.render.particle;

import org.junit.jupiter.api.Test;

import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Executing contract for the primitive striped store: a stored value of 0 is a real hit
 * (packed light for a fully dark cell), and the lookup/store hot path allocates no boxed
 * keys or values. The allocation bound executes the production path and measures this
 * thread's allocated bytes, the same shape as the other primitive-store contracts
 * (DirectGlProgramStorePrimitiveMapTest); it is not a source-shape assertion.
 */
class FacetParticleLightCachePrimitiveContractTest {

    @Test
    void storedZeroIsAHitNotAMiss() {
        FacetParticleLightCache cache = new FacetParticleLightCache(16);
        cache.store(5, 64, 5, 0);
        assertEquals(0, cache.lookup(5, 64, 5));
        assertEquals(1, cache.hits());
        assertEquals(0, cache.misses());
    }

    @Test
    void lookupAndStoreAllocateNoBoxedKeysOrValues() {
        FacetParticleLightCache cache = new FacetParticleLightCache(8192);
        // Fill 256 cells with keys/values far outside the Long/Integer caches.
        for (int i = 0; i < 256; i++) {
            cache.store(1000 + i, 64, -1000 - i, 0x00F000A0 + i);
        }
        long expected = 0;
        for (int round = 0; round < 100_000; round++) {
            expected += 0x00F000A0 + (round & 0xFF);
        }
        ThreadMXBean threads = ManagementFactory.getThreadMXBean();
        assumeTrue(threads instanceof com.sun.management.ThreadMXBean,
                "thread allocation accounting unavailable");
        com.sun.management.ThreadMXBean accounting = (com.sun.management.ThreadMXBean) threads;
        long tid = Thread.currentThread().getId();
        long before = accounting.getThreadAllocatedBytes(tid);
        long sum = 0;
        for (int round = 0; round < 100_000; round++) {
            int i = round & 0xFF;
            sum += cache.lookup(1000 + i, 64, -1000 - i);
            // Re-store of an existing key must also stay allocation-free on the value side.
            cache.store(1000 + i, 64, -1000 - i, 0x00F000A0 + i);
        }
        long allocated = accounting.getThreadAllocatedBytes(tid) - before;
        assertEquals(expected, sum);
        assertTrue(allocated < 64 * 1024,
                "lookup/store allocated " + allocated + " bytes over 100k rounds");
    }
}
