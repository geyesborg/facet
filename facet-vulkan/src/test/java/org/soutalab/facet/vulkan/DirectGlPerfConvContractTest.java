package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.VulkanDirectGlSink.BufferRec;
import org.soutalab.facet.vulkan.VulkanDirectGlSink.CachedProgramSet;
import org.soutalab.facet.vulkan.VulkanDirectGlSink.ProgramSetSlotCache;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * CPU contract tests for DirectGl converter performance fixes (DS-1 / DS-2 / DS-3 / DS-21).
 */
class DirectGlPerfConvContractTest {

    @Test
    void programSetSlotCacheReusesHitAndDistinguishesBufferRecIdentity() {
        ProgramSetSlotCache cache = new ProgramSetSlotCache(4);
        BufferRec b1 = new BufferRec();
        BufferRec b2 = new BufferRec();

        BufferRec[] guests = {b1};
        long[] vkBuffers = {100L};
        long[] offsets = {0L};
        long[] ranges = {256L};

        CachedProgramSet e1 = CachedProgramSet.create(11L, 1L, 900L, 64, 1, guests, vkBuffers, offsets, ranges);
        assertNull(cache.put(e1));
        assertTrue(b1.referencedByProgramSets);
        assertEquals(List.of(b1), e1.referenced);

        // Exact match returns the cached entry without reallocation.
        CachedProgramSet hit = cache.find(900L, 64, 1, guests, vkBuffers, offsets, ranges);
        assertSame(e1, hit);

        // Different BufferRec instance with the same VkBuffer handle (e.g. recycled handle after destroy) must miss.
        BufferRec[] guests2 = {b2};
        assertNull(cache.find(900L, 64, 1, guests2, vkBuffers, offsets, ranges));

        // Different offset or uniform range must miss.
        assertNull(cache.find(900L, 128, 1, guests, vkBuffers, offsets, ranges));
        assertNull(cache.find(900L, 64, 1, guests, vkBuffers, new long[]{16L}, ranges));
    }

    @Test
    void programSetSlotCacheEvictsLruAndRetiresOnBufferOrProgramDestroy() {
        ProgramSetSlotCache cache = new ProgramSetSlotCache(2);
        BufferRec b1 = new BufferRec();
        BufferRec b2 = new BufferRec();
        BufferRec b3 = new BufferRec();

        CachedProgramSet e1 = CachedProgramSet.create(1L, 10L, 900L, 64, 1,
                new BufferRec[]{b1}, new long[]{101L}, new long[]{0L}, new long[]{64L});
        CachedProgramSet e2 = CachedProgramSet.create(2L, 10L, 900L, 64, 1,
                new BufferRec[]{b2}, new long[]{102L}, new long[]{0L}, new long[]{64L});
        CachedProgramSet e3 = CachedProgramSet.create(3L, 10L, 900L, 64, 1,
                new BufferRec[]{b3}, new long[]{103L}, new long[]{0L}, new long[]{64L});

        assertNull(cache.put(e1));
        assertNull(cache.put(e2));
        // Touch e1 so e2 becomes LRU.
        assertSame(e1, cache.find(900L, 64, 1,
                new BufferRec[]{b1}, new long[]{101L}, new long[]{0L}, new long[]{64L}));
        // Inserting e3 evicts e2 (LRU).
        CachedProgramSet evicted = cache.put(e3);
        assertSame(e2, evicted);
        assertEquals(2, cache.size());

        // Evicting by BufferRec removes only entries referencing b1.
        List<CachedProgramSet> retired = new ArrayList<>();
        cache.evictReferencing(b1, retired::add);
        assertEquals(List.of(e1), retired);
        assertEquals(1, cache.size());

        // drainAll retires remaining entries on program destroy.
        retired.clear();
        cache.drainAll(retired::add);
        assertEquals(List.of(e3), retired);
        assertEquals(0, cache.size());
    }
}
