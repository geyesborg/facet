package org.soutalab.facet.vulkan.hal;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The large-request pre-route in {@link SlabAllocator#allocate(long, long)}
 * (shadow-diff-sync ruling, 2026-12-01): a request at or past a quarter of a
 * slab goes directly to a dedicated slab on the first attempt, instead of
 * entering the ordinary ledger and reaching the dedicated shape only through
 * the fragmentation fallback. These tests pin the threshold predicate's truth
 * table; the wiring (the pre-route sits at allocate's entrance, ahead of the
 * ledger attempt and of the fallback, which stays for sub-threshold requests)
 * is pinned by {@code SlabFragmentationFallbackContractTest}.
 */
class SlabDedicatedPreRouteTest {

    private static final long SLAB = 64L * 1024 * 1024;
    private static final long PAGE = 4096L;

    /** The production figures: 16 MiB against 64 MiB slabs is the first routed size. */
    @Test
    void aQuarterSlabRequestRoutesDirectly() {
        assertTrue(SlabAllocator.routesDirectlyToDedicatedSlab(SLAB / 4, SLAB),
                "exactly a quarter of a slab routes to the dedicated path");
        assertTrue(SlabAllocator.routesDirectlyToDedicatedSlab(41_435_136L, SLAB),
                "the fp2 rerun #13 request (41,435,136 bytes) now routes on the first attempt");
        assertTrue(SlabAllocator.routesDirectlyToDedicatedSlab(SLAB, SLAB));
    }

    /** One page below the threshold stays on the ordinary path. */
    @Test
    void justBelowTheThresholdStaysOrdinary() {
        assertFalse(SlabAllocator.routesDirectlyToDedicatedSlab(SLAB / 4 - PAGE, SLAB));
        assertFalse(SlabAllocator.routesDirectlyToDedicatedSlab(PAGE, SLAB),
                "a small request is nowhere near the threshold");
        assertFalse(SlabAllocator.routesDirectlyToDedicatedSlab(64L * 1024, SLAB),
                "the fixed-page class (64 KiB) stays on its own path");
    }

    /** The threshold is slabSize / 4 exactly, including for slab sizes that do not divide evenly. */
    @Test
    void theThresholdIsExactlyAQuarterOfTheSlab() {
        assertTrue(SlabAllocator.routesDirectlyToDedicatedSlab(25L, 100L));
        assertFalse(SlabAllocator.routesDirectlyToDedicatedSlab(24L, 100L));
        assertTrue(SlabAllocator.routesDirectlyToDedicatedSlab(1L, 4L));
        assertFalse(SlabAllocator.routesDirectlyToDedicatedSlab(0L, 4L));
    }
}
