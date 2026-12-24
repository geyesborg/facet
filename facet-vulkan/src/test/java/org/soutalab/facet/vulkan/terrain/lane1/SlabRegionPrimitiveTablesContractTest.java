package org.soutalab.facet.vulkan.terrain.lane1;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import it.unimi.dsi.fastutil.longs.Long2LongRBTreeMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectRBTreeMap;
import it.unimi.dsi.fastutil.longs.LongRBTreeSet;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

/**
 * Contract tests for the slab region ledger's primitive run tables (#1822 seat 96).
 * <p>
 * Every allocation removes one free run and reinserts up to two remainders, and every collected
 * or immediate release coalesces through both the offset-ordered run map and the size-ordered
 * index, and both lived in boxed {@code TreeMap}s: offsets and sizes are slab-scale byte counts
 * far outside the {@code Long} cache, so each split and merge allocated boxed keys and values on
 * the LOD tile residency path. The runs now live in a primitive {@link Long2LongRBTreeMap} and
 * the size index in a {@link Long2ObjectRBTreeMap} of {@link LongRBTreeSet}s. fastutil 7.1's
 * sorted maps have no {@code ceilingEntry}/{@code lowerEntry}, so the neighbour probes read the
 * tail/head maps' first/last keys, and {@code removeRun} reads the map's 0 default, exact
 * because run sizes are always positive. These tests pin the exact placement and merge meaning
 * the boxed tables gave: first fit taking the lowest fitting offset across size buckets,
 * coalescing with the before run, the after run, both and neither, non-power-of-two alignment
 * padding staying free, deferred release merging only once collected, and a deterministic churn
 * holding the no-overlap and byte-accounting invariants throughout.
 */
class SlabRegionPrimitiveTablesContractTest {

    @Test
    void runTablesArePrimitive() throws Exception {
        Field runs = SlabRegion.class.getDeclaredField("freeRuns");
        assertEquals(Long2LongRBTreeMap.class, runs.getType());
        Field bySize = SlabRegion.class.getDeclaredField("runsBySize");
        assertEquals(Long2ObjectRBTreeMap.class, bySize.getType());
        assertTrue(bySize.getGenericType().getTypeName().contains(LongRBTreeSet.class.getName()),
                bySize.getGenericType().getTypeName());
    }

    @Test
    void firstFitTakesLowestFittingOffsetAcrossSizeBuckets() {
        SlabRegion region = new SlabRegion(4096L);
        long a = region.allocate(512L, 1L);
        long b = region.allocate(256L, 1L);
        long c = region.allocate(1024L, 1L);
        long d = region.allocate(256L, 1L);
        assertEquals(0L, a);
        assertEquals(512L, b);
        assertEquals(768L, c);
        assertEquals(1792L, d);
        // Free a small run low (256 at 512) and leave the large tail run (2048 at 2048):
        // a 200-byte request fits both buckets and must take the lower offset, a 300-byte
        // request fits only the tail bucket.
        region.releaseImmediate(b, 256L);
        assertEquals(512L, region.allocate(200L, 1L));
        assertEquals(2048L, region.allocate(300L, 1L));
        assertEquals(512L + 1024L + 256L + 200L + 300L, region.usedBytes());
        assertEquals(4096L - region.usedBytes(), region.freeBytes());
    }

    @Test
    void releaseCoalescesWithBeforeAfterBothAndNeither() {
        SlabRegion region = new SlabRegion(1024L);
        long a = region.allocate(256L, 1L);
        long b = region.allocate(256L, 1L);
        long c = region.allocate(256L, 1L);
        long d = region.allocate(256L, 1L);
        assertEquals(0L, a);
        assertEquals(256L, b);
        assertEquals(512L, c);
        assertEquals(768L, d);
        assertEquals(-1L, region.allocate(1L, 1L));

        // Neither neighbour free: b stands alone between live a and c.
        region.releaseImmediate(b, 256L);
        assertEquals(-1L, region.allocate(512L, 1L));
        // After neighbour free: d merges with b's run only through c, still live, so no merge;
        // freeing c then joins b, c and d into one 768 run (both neighbours).
        region.releaseImmediate(d, 256L);
        assertEquals(-1L, region.allocate(512L, 1L));
        region.releaseImmediate(c, 256L);
        assertEquals(256L, region.allocate(768L, 1L));
        // Before neighbour free at offset 0: the region is whole again.
        region.releaseImmediate(256L, 768L);
        region.releaseImmediate(a, 256L);
        assertEquals(0L, region.allocate(1024L, 1L));
        assertEquals(1024L, region.usedBytes());
        assertEquals(0L, region.freeBytes());
    }

    @Test
    void nonPowerOfTwoAlignmentPaddingStaysFreeAndReusable() {
        SlabRegion region = new SlabRegion(8192L);
        assertEquals(0L, region.allocate(100L, 1L));
        // Record stride 84: the next range starts on a multiple of 84, padding [100, 168) free.
        assertEquals(168L, region.allocate(84L, 84L));
        assertEquals(100L, region.allocate(68L, 1L), "the alignment padding is a reusable run");
        assertEquals(8192L - region.usedBytes(), region.freeBytes());
    }

    @Test
    void deferredReleaseMergesOnlyOnceCollected() {
        SlabRegion region = new SlabRegion(1024L);
        long a = region.allocate(512L, 1L);
        long b = region.allocate(512L, 1L);
        region.releaseDeferred(a, 512L, 7L);
        region.releaseDeferred(b, 512L, 9L);
        assertEquals(2, region.pendingFreeCount());
        assertEquals(-1L, region.allocate(512L, 1L), "deferred ranges are not reusable yet");
        region.collectCompleted(7L);
        assertEquals(1, region.pendingFreeCount());
        assertEquals(0L, region.allocate(512L, 1L), "only the completed release came back");
        region.collectCompleted(9L);
        assertEquals(0, region.pendingFreeCount());
        assertEquals(512L, region.allocate(512L, 1L));
        assertEquals(1024L, region.usedBytes());
    }

    @Test
    void deterministicChurnHoldsNoOverlapAndByteAccounting() {
        SlabRegion region = new SlabRegion(1L << 20);
        Random random = new Random(0x1822_0096L);
        List<long[]> live = new ArrayList<long[]>();
        List<long[]> pending = new ArrayList<long[]>();
        long timeline = 0L;
        for (int step = 0; step < 4000; step++) {
            int action = random.nextInt(10);
            if (action < 5 || live.isEmpty()) {
                long size = 1L + random.nextInt(8192);
                long alignment = new long[] {1L, 16L, 84L, 256L}[random.nextInt(4)];
                long offset = region.allocate(size, alignment);
                if (offset >= 0L) {
                    assertEquals(0L, offset % alignment, "offset honours the alignment");
                    for (long[] range : live) {
                        assertTrue(offset + size <= range[0] || range[0] + range[1] <= offset,
                                "allocation overlaps a live range at step " + step);
                    }
                    for (long[] range : pending) {
                        assertTrue(offset + size <= range[0] || range[0] + range[1] <= offset,
                                "allocation overlaps a pending release at step " + step);
                    }
                    live.add(new long[] {offset, size});
                }
            } else if (action < 8) {
                long[] range = live.remove(random.nextInt(live.size()));
                region.releaseImmediate(range[0], range[1]);
            } else if (action == 8) {
                long[] range = live.remove(random.nextInt(live.size()));
                region.releaseDeferred(range[0], range[1], ++timeline);
                pending.add(new long[] {range[0], range[1], timeline});
            } else {
                long completed = timeline - random.nextInt(3);
                region.collectCompleted(completed);
                pending.removeIf(range -> range[2] <= completed);
            }
            assertEquals(region.capacity() - region.usedBytes(), region.freeBytes(),
                    "used + free == capacity at step " + step);
            assertEquals(pending.size(), region.pendingFreeCount(), "pending count at step " + step);
        }
        for (long[] range : live) {
            region.releaseImmediate(range[0], range[1]);
        }
        region.collectCompleted(Long.MAX_VALUE);
        assertEquals(0L, region.usedBytes());
        assertEquals(region.capacity(), region.freeBytes());
        assertEquals(0L, region.allocate(region.capacity(), 1L), "the region coalesced whole again");
    }
}
