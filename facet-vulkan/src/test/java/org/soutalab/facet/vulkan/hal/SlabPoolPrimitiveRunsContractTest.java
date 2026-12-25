package org.soutalab.facet.vulkan.hal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.longs.Long2LongRBTreeMap;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

/**
 * Contract tests for the slab ledger's primitive free-run tables (#1822 seat 95).
 * <p>
 * Every allocate splits a free run and every release merges one back, and the runs lived in a
 * boxed {@code TreeMap<Long, Long>} per slab (with the slab bands in a {@code List<Integer>}):
 * offsets and lengths are page multiples far outside the {@code Long} cache, so each split and
 * merge allocated boxed keys and values on the per-frame staging churn path. The runs now live
 * in a primitive {@link Long2LongRBTreeMap} and the bands in an {@link IntArrayList}. The floor
 * probe on release is the head map's last key (fastutil 7.1's sorted map has no
 * {@code floorEntry}), and the after-run probe reads the map's 0 default, exact because run
 * lengths are always positive. These tests pin the exact placement and merge meaning the boxed
 * tables gave: merge with the before run, the after run, both, and neither; alignment padding
 * staying free; chunk-band segregation; deferred release merging only once collected; and a
 * deterministic churn holding the no-overlap and byte-accounting invariants throughout.
 */
class SlabPoolPrimitiveRunsContractTest {

    private static final int PAGE = 4096;

    @Test
    void freeRunAndBandTablesArePrimitive() throws Exception {
        Field runs = SlabPool.class.getDeclaredField("freeRunsBySlab");
        assertTrue(runs.getGenericType().getTypeName().contains(Long2LongRBTreeMap.class.getName()),
                runs.getGenericType().getTypeName());
        Field bands = SlabPool.class.getDeclaredField("bandBySlab");
        assertEquals(IntArrayList.class, bands.getType());
    }

    @Test
    void releaseMergesWithBeforeAfterBothAndNeither() {
        SlabPool pool = new SlabPool(16L * PAGE, PAGE, 2);
        SlabPool.Allocation a = pool.allocate(PAGE, 1L);
        SlabPool.Allocation b = pool.allocate(PAGE, 1L);
        SlabPool.Allocation c = pool.allocate(PAGE, 1L);
        SlabPool.Allocation d = pool.allocate(PAGE, 1L);
        assertEquals(0L, a.offset());
        assertEquals(PAGE, b.offset());
        assertEquals(2L * PAGE, c.offset());
        assertEquals(3L * PAGE, d.offset());
        assertEquals(12L * PAGE, pool.largestFreeRun());

        // Neither neighbour free: b's page stands alone between live a and c.
        pool.free(b);
        assertEquals(12L * PAGE, pool.largestFreeRun());
        // After neighbour free: d merges into the tail run.
        pool.free(d);
        assertEquals(13L * PAGE, pool.largestFreeRun());
        // Both neighbours free: c joins b's page to the merged tail.
        pool.free(c);
        assertEquals(15L * PAGE, pool.largestFreeRun());
        assertEquals(PAGE, pool.usedBytes());
        // After neighbour free at offset 0: the slab is whole again.
        pool.free(a);
        assertEquals(16L * PAGE, pool.largestFreeRun());
        assertEquals(0L, pool.usedBytes());
        assertEquals(16L * PAGE, pool.freeBytes());
        assertEquals(0, pool.liveAllocationCount());
    }

    @Test
    void alignmentPaddingStaysFreeAndReusable() {
        SlabPool pool = new SlabPool(64L * PAGE, PAGE, 2);
        pool.allocate(PAGE, 1L);
        SlabPool.Allocation aligned = pool.allocate(PAGE, 3L * PAGE);
        assertEquals(3L * PAGE, aligned.offset());

        SlabPool.Allocation padding = pool.allocate(2L * PAGE, 1L);
        assertNotNull(padding);
        assertEquals(PAGE, padding.offset());
        assertEquals(aligned.slab(), padding.slab());
    }

    @Test
    void chunkBandStaysSegregatedAndRecyclesWholeChunks() {
        SlabPool pool = new SlabPool(256L * PAGE, PAGE, 4);
        SlabPool.Allocation chunk = pool.allocate(64L * 1024, 64L);
        assertNotNull(chunk);
        assertEquals(0L, chunk.offset());

        SlabPool.Allocation small = pool.allocate(PAGE, 1L);
        assertNotNull(small);
        assertTrue(small.slab() != chunk.slab(), "small request must not carve the chunk slab");

        pool.free(chunk);
        SlabPool.Allocation again = pool.allocate(64L * 1024, 64L);
        assertNotNull(again);
        assertEquals(chunk.slab(), again.slab());
        assertEquals(0L, again.offset());
    }

    @Test
    void deferredReleaseMergesOnlyOnceCollected() {
        SlabPool pool = new SlabPool(16L * PAGE, PAGE, 2);
        pool.allocate(PAGE, 1L);
        SlabPool.Allocation b = pool.allocate(PAGE, 1L);
        pool.freeDeferred(b, 10L);

        SlabPool.Allocation c = pool.allocate(PAGE, 1L);
        assertEquals(2L * PAGE, c.offset(), "deferred range must not be handed out again");
        assertEquals(0, pool.collectCompleted(9L));
        assertEquals(1, pool.collectCompleted(10L));

        SlabPool.Allocation d = pool.allocate(PAGE, 1L);
        assertEquals(PAGE, d.offset(), "collected range is first fit again");
    }

    @Test
    void deterministicChurnKeepsPlacementAndAccountingInvariants() {
        long slabSize = 64L * PAGE;
        SlabPool pool = new SlabPool(slabSize, PAGE, 6);
        long[] sizes = {1L, 100L, PAGE, 2L * PAGE, 4L * PAGE, 64L * 1024, 32L * PAGE};
        long[] alignments = {1L, 64L, PAGE, 4L * PAGE};
        Random random = new Random(95L);
        List<SlabPool.Allocation> live = new ArrayList<>();
        List<SlabPool.Allocation> deferred = new ArrayList<>();
        long timeline = 0L;

        for (int step = 0; step < 4000; step++) {
            int action = random.nextInt(10);
            if (action < 6 || live.isEmpty()) {
                SlabPool.Allocation allocation = pool.allocate(
                        sizes[random.nextInt(sizes.length)],
                        alignments[random.nextInt(alignments.length)]);
                if (allocation != null) {
                    for (SlabPool.Allocation other : live) {
                        assertNoOverlap(allocation, other);
                    }
                    for (SlabPool.Allocation other : deferred) {
                        assertNoOverlap(allocation, other);
                    }
                    live.add(allocation);
                }
            } else if (action < 8) {
                pool.free(live.remove(random.nextInt(live.size())));
            } else if (action == 8) {
                SlabPool.Allocation allocation = live.remove(random.nextInt(live.size()));
                pool.freeDeferred(allocation, ++timeline);
                deferred.add(allocation);
            } else {
                int collected = pool.collectCompleted(timeline);
                assertEquals(deferred.size(), collected);
                deferred.clear();
            }
            if (live.size() > 120) {
                pool.free(live.remove(0));
            }
            long held = 0L;
            for (SlabPool.Allocation allocation : live) {
                held += allocation.size();
            }
            for (SlabPool.Allocation allocation : deferred) {
                held += allocation.size();
            }
            assertEquals(held, pool.usedBytes(), "step " + step);
            assertEquals(slabSize * pool.slabCount() - held, pool.freeBytes(), "step " + step);
            assertTrue(pool.largestFreeRun() >= 0L && pool.largestFreeRun() <= slabSize,
                    "step " + step);
            assertEquals(live.size() + deferred.size(), pool.liveAllocationCount(), "step " + step);
        }

        pool.collectCompleted(Long.MAX_VALUE);
        for (SlabPool.Allocation allocation : live) {
            pool.free(allocation);
        }
        assertEquals(0L, pool.usedBytes());
        assertEquals(0, pool.liveAllocationCount());
        assertEquals(slabSize, pool.largestFreeRun(), "every slab whole again after full release");
    }

    private static void assertNoOverlap(SlabPool.Allocation a, SlabPool.Allocation b) {
        if (a.slab() != b.slab()) {
            return;
        }
        assertTrue(a.offset() + a.size() <= b.offset() || b.offset() + b.size() <= a.offset(),
                "overlap in slab " + a.slab() + ": [" + a.offset() + "," + (a.offset() + a.size())
                        + ") vs [" + b.offset() + "," + (b.offset() + b.size()) + ")");
    }
}
