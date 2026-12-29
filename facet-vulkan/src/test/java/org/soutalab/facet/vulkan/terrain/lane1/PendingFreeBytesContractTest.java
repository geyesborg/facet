package org.soutalab.facet.vulkan.terrain.lane1;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract for the parked-bytes accounting seat of #3484: {@code pendingFreeBytes}
 * is the requested-byte sum of deferred releases not yet collected, on both slab
 * ledgers. A deferred release adds, collection subtracts only the entries it
 * actually collects, an immediate release never enters it, and a refused call
 * (allocation that does not fit, out-of-range release) moves no state. Nothing
 * reads the counter yet; this pins it so the eviction gate can trust it.
 */
class PendingFreeBytesContractTest {

    private static List<SlabAllocator> ledgers(long capacity) {
        return List.of(new SlabRegion(capacity), new RegionArena(capacity));
    }

    @Test
    void deferredReleaseAddsAndCollectSubtractsOnlyCompletedEntries() {
        for (SlabAllocator ledger : ledgers(64L * 1024L)) {
            long a = ledger.allocate(1024L, 16L);
            long b = ledger.allocate(2048L, 16L);
            long live = ledger.allocate(512L, 16L);
            assertTrue(a >= 0L && b >= 0L && live >= 0L);
            assertEquals(0L, ledger.pendingFreeBytes(), "live allocations are not parked");

            ledger.releaseDeferred(a, 1024L, 3L);
            ledger.releaseDeferred(b, 2048L, 7L);
            assertEquals(3072L, ledger.pendingFreeBytes());
            assertEquals(3584L, ledger.usedBytes(), "parked bytes stay inside usedBytes");
            assertTrue(ledger.pendingFreeBytes() <= ledger.usedBytes());

            ledger.collectCompleted(2L);
            assertEquals(3072L, ledger.pendingFreeBytes(), "nothing completed yet");

            ledger.collectCompleted(3L);
            assertEquals(2048L, ledger.pendingFreeBytes(),
                    "the timeline-3 entry collects at its boundary; timeline 7 stays parked");
            assertEquals(2560L, ledger.usedBytes());

            ledger.collectCompleted(Long.MAX_VALUE);
            assertEquals(0L, ledger.pendingFreeBytes());
            assertEquals(512L, ledger.usedBytes(), "the live allocation is untouched");
        }
    }

    @Test
    void wholeCapacityRangeIsAValidDeferredRelease() {
        for (SlabAllocator ledger : ledgers(64L * 1024L)) {
            long whole = ledger.allocate(64L * 1024L, 16L);
            assertTrue(whole >= 0L, "the whole capacity fits");
            ledger.releaseDeferred(whole, 64L * 1024L, 1L);
            assertEquals(64L * 1024L, ledger.pendingFreeBytes());
            assertEquals(ledger.usedBytes(), ledger.pendingFreeBytes());
            ledger.collectCompleted(1L);
            assertEquals(0L, ledger.pendingFreeBytes());
            assertEquals(0L, ledger.usedBytes());
        }
    }

    @Test
    void immediateReleaseAndRefusedAllocationNeverEnterPendingBytes() {
        for (SlabAllocator ledger : ledgers(4096L)) {
            long a = ledger.allocate(1024L, 16L);
            ledger.allocate(1024L, 16L);
            ledger.allocate(1024L, 16L);
            ledger.allocate(1024L, 16L);
            assertEquals(-1L, ledger.allocate(1024L, 16L), "a full ledger refuses");
            assertEquals(0L, ledger.pendingFreeBytes(), "a refused allocation parks nothing");

            ledger.releaseImmediate(a, 1024L);
            assertEquals(0L, ledger.pendingFreeBytes(),
                    "an immediate release is reusable now, never parked");
            assertEquals(0, ledger.pendingFreeCount());
            assertEquals(3072L, ledger.usedBytes());
        }
    }

    @Test
    void refusedReleasesThrowAndMoveNoState() {
        for (SlabAllocator ledger : ledgers(4096L)) {
            long a = ledger.allocate(1024L, 16L);
            ledger.releaseDeferred(a, 1024L, 5L);
            long used = ledger.usedBytes();
            long free = ledger.freeBytes();

            long[][] refused = {
                    {-1L, 1024L},
                    {0L, 0L},
                    {0L, -1024L},
                    {3073L, 1024L},
                    {4096L, 1L},
                    {Long.MAX_VALUE - 512L, 1024L},
                    {0L, Long.MAX_VALUE},
                    {1024L, Long.MAX_VALUE - 512L},
            };
            for (long[] range : refused) {
                assertThrows(IllegalArgumentException.class,
                        () -> ledger.releaseDeferred(range[0], range[1], 9L),
                        "deferred [" + range[0] + ", +" + range[1] + ") is outside the region");
                assertThrows(IllegalArgumentException.class,
                        () -> ledger.releaseImmediate(range[0], range[1]),
                        "immediate [" + range[0] + ", +" + range[1] + ") is outside the region");
                assertEquals(1024L, ledger.pendingFreeBytes(), "a refused release parks nothing");
                assertEquals(1, ledger.pendingFreeCount());
                assertEquals(used, ledger.usedBytes());
                assertEquals(free, ledger.freeBytes());
            }

            ledger.collectCompleted(5L);
            assertEquals(0L, ledger.pendingFreeBytes(),
                    "the one valid parked entry still collects afterwards");
        }
    }

    @Test
    void seededInterleaveMatchesPendingBytesModel() {
        for (SlabAllocator ledger : ledgers(256L * 1024L)) {
            Random random = new Random(0x3484L);
            List<long[]> live = new ArrayList<>(); // [offset, size]
            List<long[]> pending = new ArrayList<>(); // [timeline, size]
            long timeline = 0L;
            for (int step = 0; step < 600; step++) {
                int op = random.nextInt(4);
                if (op == 0 || live.isEmpty()) {
                    long size = 256L * (1 + random.nextInt(8));
                    long offset = ledger.allocate(size, 16L);
                    if (offset >= 0L) {
                        live.add(new long[]{offset, size});
                    }
                } else if (op == 1) {
                    long[] range = live.remove(random.nextInt(live.size()));
                    timeline++;
                    ledger.releaseDeferred(range[0], range[1], timeline);
                    pending.add(new long[]{timeline, range[1]});
                } else if (op == 2) {
                    long[] range = live.remove(random.nextInt(live.size()));
                    ledger.releaseImmediate(range[0], range[1]);
                } else {
                    long completed = timeline == 0L ? 0L : random.nextInt((int) timeline + 1);
                    ledger.collectCompleted(completed);
                    pending.removeIf(entry -> entry[0] <= completed);
                }
                long pendingBytes = 0L;
                for (long[] entry : pending) {
                    pendingBytes += entry[1];
                }
                assertEquals(pendingBytes, ledger.pendingFreeBytes(), "step " + step);
                assertEquals(pending.size(), ledger.pendingFreeCount(), "step " + step);
                assertTrue(ledger.pendingFreeBytes() <= ledger.usedBytes(), "step " + step);
            }
            ledger.collectCompleted(Long.MAX_VALUE);
            assertEquals(0L, ledger.pendingFreeBytes());
        }
    }
}
