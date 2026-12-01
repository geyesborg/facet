package org.soutalab.facet.vulkan.hal;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The fragmentation gate behind the dedicated-slab fallback in {@link SlabAllocator#allocate(long, long)}
 * (fp2 rerun #13 seat, 2026-12-01): a grown shadow's sink sync asked the host-visible pool for a single
 * 41,435,136-byte allocation and the pool - at its 8-slab cap with 270,401,536 bytes free but a largest
 * free run of 39,170,048 - refused, crashing the client over memory it provably held. These tests pin the
 * gate's truth table directly and reproduce the refusal's shape on the pure ledger: free bytes covering
 * the request while no single run does is fragmentation and is served by a dedicated slab; free bytes
 * below the request is exhaustion and keeps the loud refusal. The allocator's wiring of the gate into
 * its refusal path is pinned by {@code SlabFragmentationFallbackContractTest}.
 */
class SlabFragmentationFallbackTest {

    private static final long PAGE = 4096L;

    /** The measured crash figures: fragmentation, so the dedicated shape serves. */
    @Test
    void theMeasuredCrashFiguresAreFragmentation() {
        assertTrue(SlabAllocator.servesViaDedicatedSlab(270_401_536L, 39_170_048L, 41_435_136L),
                "270,401,536 free with a largest run of 39,170,048 covers a 41,435,136 request in total "
                        + "but not contiguously: the fp2 rerun #13 refusal was fragmentation");
    }

    /** Free bytes one byte below the request: exhaustion, however the runs are shaped. */
    @Test
    void freeBytesBelowTheRequestStayExhaustion() {
        assertFalse(SlabAllocator.servesViaDedicatedSlab(41_435_135L, 39_170_048L, 41_435_136L));
        assertFalse(SlabAllocator.servesViaDedicatedSlab(0L, 0L, 41_435_136L));
    }

    /** A free run that could hold the request exists: the refusal is not fragmentation (alignment's edge). */
    @Test
    void aRunThatFitsKeepsTheRefusalLoud() {
        assertFalse(SlabAllocator.servesViaDedicatedSlab(270_401_536L, 41_435_136L, 41_435_136L),
                "a run of exactly the request size exists, so a refusal here is not the fragmentation "
                        + "shape and must not be guessed around");
        assertFalse(SlabAllocator.servesViaDedicatedSlab(270_401_536L, 100_000_000L, 41_435_136L));
    }

    /** Boundary: free bytes exactly covering the request, largest run one byte short - fragmentation. */
    @Test
    void freeBytesExactlyCoveringAreFragmentation() {
        assertTrue(SlabAllocator.servesViaDedicatedSlab(41_435_136L, 41_435_135L, 41_435_136L));
    }

    /**
     * The crash's shape reproduced on the pure ledger: two slabs at the cap, every other page freed, so
     * the pool holds 1 MiB free in single-page runs. A 128 KiB request is refused by the ledger, and the
     * figures the allocator reads classify the refusal as fragmentation.
     */
    @Test
    void aFragmentedPoolAtItsCapClassifiesAsFragmentation() {
        SlabPool pool = new SlabPool(256 * PAGE, (int) PAGE, 2);
        List<SlabPool.Allocation> blocks = new ArrayList<>();
        SlabPool.Allocation block;
        while ((block = pool.allocate(PAGE, 1L)) != null) {
            blocks.add(block);
        }
        assertEquals(2, pool.slabCount(), "both slabs are appended before the cap refuses");
        assertEquals(512, blocks.size(), "the two 1 MiB slabs hold 512 single-page allocations");
        for (int i = 0; i < blocks.size(); i += 2) {
            pool.free(blocks.get(i));
        }
        long request = 32 * PAGE;
        assertNull(pool.allocate(request, 16L),
                "no single free run holds 128 KiB, and at the cap no slab can be appended");
        assertEquals(256 * PAGE, pool.freeBytes(), "half the pool is free, in single-page runs");
        assertEquals(PAGE, pool.largestFreeRun());
        assertTrue(SlabAllocator.servesViaDedicatedSlab(pool.freeBytes(), pool.largestFreeRun(), request),
                "the allocator serves this refusal from a dedicated slab instead of crashing the caller");
        assertNotNull(pool.allocate(PAGE, 1L),
                "a request a fragment can hold is still served by the pool itself");
    }

    /**
     * The same pool shape with almost nothing free: the ledger refuses a 128 KiB request with only
     * 16 KiB free in total, and the gate classifies it as exhaustion - the refusal stays loud, so a
     * request larger than any backing the pool could offer is never silently absorbed or truncated.
     */
    @Test
    void anExhaustedPoolAtItsCapClassifiesAsExhaustion() {
        SlabPool pool = new SlabPool(256 * PAGE, (int) PAGE, 2);
        List<SlabPool.Allocation> blocks = new ArrayList<>();
        SlabPool.Allocation block;
        while ((block = pool.allocate(PAGE, 1L)) != null) {
            blocks.add(block);
        }
        for (int i = 0; i < 4; i++) {
            pool.free(blocks.get(i * 128));
        }
        long request = 32 * PAGE;
        assertNull(pool.allocate(request, 16L), "the request fits nowhere and the cap is reached");
        assertEquals(4 * PAGE, pool.freeBytes());
        assertFalse(SlabAllocator.servesViaDedicatedSlab(pool.freeBytes(), pool.largestFreeRun(), request),
                "free bytes below the request are genuine exhaustion: the out-of-memory throw stands");
    }
}
