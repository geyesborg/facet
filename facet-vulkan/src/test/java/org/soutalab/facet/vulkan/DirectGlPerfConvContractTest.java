package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.frame.ActiveRenderTargets;
import org.soutalab.facet.core.glcompat.DirectGlDrawState;
import org.soutalab.facet.core.glcompat.PrimitiveTopology;
import org.soutalab.facet.core.state.RenderStateKey;
import org.soutalab.facet.vulkan.VulkanDirectGlSink.BufferRec;
import org.soutalab.facet.vulkan.VulkanDirectGlSink.CachedProgramSet;
import org.soutalab.facet.vulkan.VulkanDirectGlSink.PipelineKey;
import org.soutalab.facet.vulkan.VulkanDirectGlSink.ProgramSetSlotCache;
import org.soutalab.facet.vulkan.VulkanDirectGlSink.ResolvedSampler;
import org.soutalab.facet.vulkan.VulkanDirectGlSink.SamplerSetFrameCache;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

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

    @Test
    void samplerSetFrameCacheReusesWithinFrameAndClearsOnNextGeneration() {
        SamplerSetFrameCache cache = new SamplerSetFrameCache(2);
        ResolvedSampler[] s1 = {new ResolvedSampler(1L, 10L, 100L, 5)};
        ResolvedSampler[] s1Same = {new ResolvedSampler(999L, 10L, 100L, 5)};
        ResolvedSampler[] s2 = {new ResolvedSampler(2L, 20L, 200L, 5)};
        ResolvedSampler[] s3 = {new ResolvedSampler(3L, 30L, 300L, 5)};

        assertEquals(0L, cache.find(1L, s1));
        cache.put(1L, s1, 501L);
        assertEquals(501L, cache.find(1L, s1));
        assertEquals(501L, cache.find(1L, s1Same));

        cache.put(1L, s2, 502L);
        assertEquals(502L, cache.find(1L, s2));
        // Capacity cap of 2: s3 is not cached, existing entries stay intact.
        cache.put(1L, s3, 503L);
        assertEquals(0L, cache.find(1L, s3));
        assertEquals(2, cache.size());

        // Advancing frame generation invalidates the previous frame's sets.
        assertEquals(0L, cache.find(2L, s1));
        assertEquals(0, cache.size());
        cache.put(2L, s1, 601L);
        assertEquals(601L, cache.find(2L, s1));
    }

    @Test
    void reusablePipelineKeyMatchesCopiedKeyWithoutAllocatingList() {
        Map<PipelineKey, Long> cache = new HashMap<>();
        PipelineKey lookup = new PipelineKey(4);
        DirectGlDrawState state1 = new DirectGlDrawState(RenderStateKey.DEFAULT, 7L, PrimitiveTopology.TRIANGLES, 0);
        DirectGlDrawState state2 = new DirectGlDrawState(RenderStateKey.DEFAULT, 8L, PrimitiveTopology.TRIANGLES, 0);
        List<ActiveRenderTargets.RenderTargetView> colorsA = List.of(
                new ActiveRenderTargets.RenderTargetView(1L, 37,
                        ActiveRenderTargets.LoadOp.LOAD, ActiveRenderTargets.StoreOp.STORE));
        List<ActiveRenderTargets.RenderTargetView> colorsB = List.of(
                new ActiveRenderTargets.RenderTargetView(2L, 44,
                        ActiveRenderTargets.LoadOp.LOAD, ActiveRenderTargets.StoreOp.STORE));

        lookup.set(state1, 11L, 22L, colorsA, 126, false, 99L);
        PipelineKey stored = lookup.copy();
        cache.put(stored, 777L);

        // Mutate lookup to a different key, then back to the first: stored key must stay immutable and match.
        lookup.set(state2, 11L, 22L, colorsB, 126, true, 99L);
        assertNull(cache.get(lookup));

        lookup.set(state1, 11L, 22L, colorsA, 126, false, 99L);
        assertEquals(777L, cache.get(lookup));
        assertEquals(7L, stored.state().programHandle());
    }
}
