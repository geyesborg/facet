package org.soutalab.facet.vulkan.terrain.lane1;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

/**
 * Behaviour of the region-arena page pool (final-form Step 6): the deferred-release and
 * alignment semantics it shares with {@link SlabRegion} (the ledger it replaces behind the
 * region-hierarchy probe), plus a randomized model check - no live range ever overlaps
 * another, every returned offset honours its alignment, and the byte accounting is exact.
 */
class RegionArenaTest {

    @Test
    void firstFitAndAlignment() {
        RegionArena arena = new RegionArena(RegionArena.PAGE_BYTES);
        long a = arena.allocate(100, 16);
        assertEquals(0L, a);
        long b = arena.allocate(100, 256);
        assertEquals(256L, b);
        assertEquals(200L, arena.usedBytes());
    }

    @Test
    void nonPowerOfTwoAlignmentLandsOnRecordBoundaries() {
        // The general slab's record stride is 84 (GeneralQuad.BYTE_SIZE): ranges must start
        // on multiples of the requested alignment even when the bump pointer does not.
        RegionArena arena = new RegionArena(RegionArena.PAGE_BYTES);
        assertEquals(0L, arena.allocate(100, 16));
        assertEquals(168L, arena.allocate(80, 84));
        assertEquals(252L, arena.allocate(160, 84));
    }

    @Test
    void deferredFreeBecomesReusableOnlyAfterCollection() {
        RegionArena arena = new RegionArena(RegionArena.PAGE_BYTES);
        long a = arena.allocate(RegionArena.PAGE_BYTES, 16);
        assertEquals(0L, a);
        assertEquals(-1L, arena.allocate(16, 16));
        arena.releaseDeferred(a, RegionArena.PAGE_BYTES, 7L);
        assertEquals(-1L, arena.allocate(16, 16), "release is deferred until the timeline passes");
        arena.collectCompleted(6L);
        assertEquals(-1L, arena.allocate(16, 16), "timeline 6 has not passed the release at 7");
        arena.collectCompleted(7L);
        assertEquals(0L, arena.allocate(RegionArena.PAGE_BYTES, 16));
    }

    @Test
    void freedNeighboursCoalesceWithinAPage() {
        RegionArena arena = new RegionArena(RegionArena.PAGE_BYTES);
        long a = arena.allocate(128, 16);
        long b = arena.allocate(128, 16);
        long c = arena.allocate(128, 16);
        arena.releaseDeferred(a, 128, 1L);
        arena.releaseDeferred(b, 128, 1L);
        arena.releaseDeferred(c, 128, 1L);
        arena.collectCompleted(1L);
        // The page was evicted whole at the collect, so the full page is lettable again.
        assertEquals(0L, arena.allocate(RegionArena.PAGE_BYTES, 16),
                "three neighbour frees return the whole page");
    }

    @Test
    void mixedTimelineCollectionKeepsUncompletedReleasesPending() {
        RegionArena arena = new RegionArena(RegionArena.PAGE_BYTES);
        long a = arena.allocate(128, 16);
        long b = arena.allocate(128, 16);
        long c = arena.allocate(128, 16);
        long d = arena.allocate(128, 16);
        arena.releaseDeferred(a, 128, 3L);
        arena.releaseDeferred(b, 128, 1L);
        arena.releaseDeferred(c, 128, 2L);
        arena.releaseDeferred(d, 128, 1L);
        arena.collectCompleted(1L);
        assertEquals(2, arena.pendingFreeCount(), "the releases at 2 and 3 stay pending");
        assertEquals(256L, arena.usedBytes());
        assertEquals(b, arena.allocate(128, 16), "a collected run is reusable inside its page");
        assertEquals(d, arena.allocate(128, 16));
        assertEquals(-1L, arena.allocate(RegionArena.PAGE_BYTES, 16),
                "a and c are still held by their timelines, so no page-sized range fits");
        arena.collectCompleted(3L);
        assertEquals(0, arena.pendingFreeCount());
        assertEquals(256L, arena.usedBytes(), "only the re-allocated b and d ranges remain");
    }

    @Test
    void randomizedModelKeepsRangesDisjointAlignedAndAccounted() {
        long capacity = 4 * RegionArena.PAGE_BYTES;
        RegionArena arena = new RegionArena(capacity);
        Random random = new Random(0x57E96L);
        long[] alignments = {4L, 16L, 84L, 256L};
        // Occupied ranges (offset -> size): live allocations plus releases whose timeline
        // has not been collected yet - the arena still holds both kinds.
        TreeMap<Long, Long> occupied = new TreeMap<>();
        List<long[]> releasable = new ArrayList<>(); // [offset, size]
        List<long[]> pending = new ArrayList<>();    // [offset, size, timeline]
        long timeline = 0L;
        for (int step = 0; step < 4000; step++) {
            int op = random.nextInt(100);
            if (op < 55) {
                long size = 16L + random.nextInt(8192);
                long alignment = alignments[random.nextInt(alignments.length)];
                long offset = arena.allocate(size, alignment);
                if (offset < 0L) {
                    continue;
                }
                assertEquals(0L, offset % alignment, "offset honours the alignment");
                assertTrue(offset + size <= capacity, "range stays inside the capacity");
                Map.Entry<Long, Long> before = occupied.floorEntry(offset);
                assertTrue(before == null || before.getKey() + before.getValue() <= offset,
                        "no overlap with the previous occupied range");
                Map.Entry<Long, Long> after = occupied.ceilingEntry(offset + 1);
                assertTrue(after == null || offset + size <= after.getKey(),
                        "no overlap with the next occupied range");
                occupied.put(offset, size);
                releasable.add(new long[]{offset, size});
            } else if (op < 80 && !releasable.isEmpty()) {
                long[] victim = releasable.remove(random.nextInt(releasable.size()));
                long at = timeline + random.nextInt(3);
                arena.releaseDeferred(victim[0], victim[1], at);
                pending.add(new long[]{victim[0], victim[1], at});
            } else {
                timeline += random.nextInt(3);
                arena.collectCompleted(timeline);
                for (int i = pending.size() - 1; i >= 0; i--) {
                    if (pending.get(i)[2] <= timeline) {
                        occupied.remove(pending.get(i)[0]);
                        pending.remove(i);
                    }
                }
            }
            long expectedUsed = 0L;
            for (long size : occupied.values()) {
                expectedUsed += size;
            }
            assertEquals(expectedUsed, arena.usedBytes(), "byte accounting stays exact");
            assertEquals(pending.size(), arena.pendingFreeCount(), "pending count stays exact");
        }
    }
}
