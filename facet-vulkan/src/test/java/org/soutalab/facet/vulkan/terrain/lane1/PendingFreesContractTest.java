package org.soutalab.facet.vulkan.terrain.lane1;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract for the deferred-release storage of both slab ledgers (perfnext census
 * #13): pending releases are kept in primitive parallel arrays instead of one
 * {@code long[3]} per release, and this test pins the observable semantics that
 * storage change must preserve - the pending SET under mixed timelines (the bag
 * is swap-removed, so order is not part of the contract), the used/free byte
 * accounting, growth far beyond the initial array capacity, and reuse of a range
 * only once its timeline has been collected. Both ledgers run the same scenarios
 * through the {@link SlabAllocator} interface.
 */
class PendingFreesContractTest {

    private static List<SlabAllocator> ledgers(long capacity) {
        return List.of(new SlabRegion(capacity), new RegionArena(capacity));
    }

    @Test
    void pendingSetSurvivesGrowthAndMixedTimelineCollects() {
        for (SlabAllocator ledger : ledgers(64L * 1024L)) {
            // 40 allocations released with staggered timelines: well past the
            // initial pending-array capacity, so the storage must grow.
            long[] offsets = new long[40];
            for (int i = 0; i < offsets.length; i++) {
                offsets[i] = ledger.allocate(1024L, 16L);
                assertTrue(offsets[i] >= 0L, "allocation " + i + " fits");
            }
            for (int i = 0; i < offsets.length; i++) {
                ledger.releaseDeferred(offsets[i], 1024L, (i % 5) + 1L);
            }
            assertEquals(40, ledger.pendingFreeCount());
            assertEquals(40L * 1024L, ledger.usedBytes(),
                    "usedBytes still counts every not-yet-collected release");

            ledger.collectCompleted(2L);
            assertEquals(24, ledger.pendingFreeCount(),
                    "timelines 1 and 2 (16 of 40) collect; 3, 4 and 5 stay pending");
            assertEquals(24L * 1024L, ledger.usedBytes());

            ledger.collectCompleted(5L);
            assertEquals(0, ledger.pendingFreeCount());
            assertEquals(0L, ledger.usedBytes());
            assertEquals(ledger.capacity(), ledger.freeBytes(),
                    "every range is reusable once all timelines pass");
        }
    }

    @Test
    void uncollectedRangesStayUnusableWhileCollectedNeighboursCoalesce() {
        for (SlabAllocator ledger : ledgers(4096L)) {
            long a = ledger.allocate(1024L, 16L);
            long b = ledger.allocate(1024L, 16L);
            long c = ledger.allocate(1024L, 16L);
            ledger.allocate(1024L, 16L); // d: fills the ledger and stays live throughout
            ledger.releaseDeferred(a, 1024L, 9L);
            ledger.releaseDeferred(b, 1024L, 1L);
            ledger.releaseDeferred(c, 1024L, 1L);
            ledger.collectCompleted(1L);
            assertEquals(1, ledger.pendingFreeCount(), "only a's release is still pending");
            assertEquals(b, ledger.allocate(2048L, 16L),
                    "b and c coalesce into one reusable run; a's range stays held");
            assertEquals(-1L, ledger.allocate(1024L, 16L),
                    "no other 1024 range is free while a is pending and d is live");
            ledger.collectCompleted(9L);
            assertEquals(a, ledger.allocate(1024L, 16L));
        }
    }

    @Test
    void seededInterleaveMatchesPendingSetModel() {
        // A simple list model of the pending set (timelines only) and the live
        // byte total; after every step the ledger's pendingFreeCount and
        // usedBytes must match it exactly, whatever order the bag collects in.
        for (SlabAllocator ledger : ledgers(256L * 1024L)) {
            Random random = new Random(0xC0FFEE);
            List<long[]> live = new ArrayList<>(); // [offset, size]
            List<long[]> pending = new ArrayList<>(); // [timeline, size]
            long liveBytes = 0L;
            long timeline = 0L;
            for (int step = 0; step < 600; step++) {
                int op = random.nextInt(3);
                if (op == 0 || live.isEmpty()) {
                    long size = 256L * (1 + random.nextInt(8));
                    long offset = ledger.allocate(size, 16L);
                    if (offset >= 0L) {
                        live.add(new long[]{offset, size});
                        liveBytes += size;
                    }
                } else if (op == 1) {
                    long[] range = live.remove(random.nextInt(live.size()));
                    timeline++;
                    ledger.releaseDeferred(range[0], range[1], timeline);
                    pending.add(new long[]{timeline, range[1]});
                    liveBytes -= range[1];
                } else {
                    long completed = timeline == 0L ? 0L : random.nextInt((int) timeline + 1);
                    ledger.collectCompleted(completed);
                    pending.removeIf(entry -> entry[0] <= completed);
                }
                long pendingBytes = 0L;
                for (long[] entry : pending) {
                    pendingBytes += entry[1];
                }
                assertEquals(pending.size(), ledger.pendingFreeCount());
                assertEquals(liveBytes + pendingBytes, ledger.usedBytes());
            }
            ledger.collectCompleted(Long.MAX_VALUE);
            assertEquals(0, ledger.pendingFreeCount());
            assertEquals(liveBytes, ledger.usedBytes());
        }
    }
}
