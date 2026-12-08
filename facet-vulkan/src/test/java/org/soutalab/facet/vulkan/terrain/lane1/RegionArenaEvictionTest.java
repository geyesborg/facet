package org.soutalab.facet.vulkan.terrain.lane1;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/**
 * Page eviction and the TP-4 refusal shape at the region arena (final-form Step 6): a page
 * whose allocations have all been collected returns to the free-page pool whole and can be
 * re-let to any size class or to a multi-page run, and a full ledger refuses honestly until
 * a release's timeline is collected - the collect-then-retry the store's refusal counters
 * (refusedAxis / refusedGeneral / refusedAux) are built on.
 */
class RegionArenaEvictionTest {

    @Test
    void evictedPagesReletAcrossClassesAndRuns() {
        RegionArena arena = new RegionArena(3 * RegionArena.PAGE_BYTES);
        // Fill page 0 with four 16 KiB blocks, then spill into page 1.
        for (int i = 0; i < 4; i++) {
            assertEquals(i * 16384L, arena.allocate(16384, 16));
        }
        assertEquals(RegionArena.PAGE_BYTES, arena.allocate(16384, 16));
        assertEquals(2, arena.activePageCount());
        assertEquals(1, arena.freePageCount());
        // A two-page run cannot be served: page 2 alone is free, pages 0 and 1 are let.
        // Fragmentation is localised to the pages that produced it - nothing is stranded
        // invisibly, the refusal is exact.
        assertEquals(-1L, arena.allocate(100_000, 16));
        // Collect page 0's blocks: the page is evicted whole.
        for (int i = 0; i < 4; i++) {
            arena.releaseDeferred(i * 16384L, 16384, 1L);
        }
        arena.collectCompleted(1L);
        assertEquals(1, arena.activePageCount());
        assertEquals(2, arena.freePageCount());
        // Still no two consecutive pages (0 and 2 are free, 1 is let).
        assertEquals(-1L, arena.allocate(100_000, 16));
        // Collect page 1's block too: the whole arena is free-page pool again.
        arena.releaseDeferred(RegionArena.PAGE_BYTES, 16384, 2L);
        arena.collectCompleted(2L);
        assertEquals(0, arena.activePageCount());
        assertEquals(3, arena.freePageCount());
        assertEquals(0L, arena.allocate(100_000, 16), "the run takes the evicted pages");
        assertEquals(100_000L, arena.usedBytes());
    }

    @Test
    void fullLedgerRefusesUntilTheTimelineCollectsThenRetries() {
        RegionArena arena = new RegionArena(RegionArena.PAGE_BYTES);
        long whole = arena.allocate(RegionArena.PAGE_BYTES, 16);
        assertEquals(0L, whole);
        assertEquals(-1L, arena.allocate(16, 16), "a full page refuses");
        arena.releaseDeferred(whole, RegionArena.PAGE_BYTES, 7L);
        assertEquals(-1L, arena.allocate(16, 16),
                "a deferred release does not unblock the retry by itself (TP-4)");
        arena.collectCompleted(6L);
        assertEquals(-1L, arena.allocate(16, 16), "timeline 6 has not passed the release at 7");
        arena.collectCompleted(7L);
        assertEquals(0L, arena.allocate(16, 16), "after the collect the retry succeeds");
    }

    @Test
    void largeAllocationSurvivesAlongsideSmallPages() {
        RegionArena arena = new RegionArena(4 * RegionArena.PAGE_BYTES);
        long large = arena.allocate(100_000, 16);
        assertEquals(0L, large);
        // The large take holds pages 0 and 1; small allocations take page 2.
        long small = arena.allocate(128, 16);
        assertEquals(2 * RegionArena.PAGE_BYTES, small);
        assertEquals(1, arena.activePageCount());
        assertEquals(1, arena.freePageCount());
        // Releasing the large take returns both of its pages to the pool at the collect.
        arena.releaseDeferred(large, 100_000, 1L);
        arena.collectCompleted(1L);
        assertEquals(3, arena.freePageCount());
        assertEquals(128L, arena.usedBytes());
    }
}
