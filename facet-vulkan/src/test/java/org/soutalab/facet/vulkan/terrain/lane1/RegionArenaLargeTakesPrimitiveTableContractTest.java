package org.soutalab.facet.vulkan.terrain.lane1;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Perf seat 79 under #1822: the large-take table is keyed primitively.
 * {@code reclaim} probes it with the released offset on every reclaim -
 * small in-page ranges included, since only a hit there tells a page-run
 * take from an in-page one - so a boxed {@code HashMap<Long, int[]>} paid
 * a Long box per range of every section teardown behind the
 * region-hierarchy probe. The answers must stay exact: a small reclaim
 * must not consume a large take, a large reclaim returns exactly the
 * pages it took (coalescing with neighbours), and a deferred large
 * release is not reusable until its timeline passes.
 */
class RegionArenaLargeTakesPrimitiveTableContractTest {

    private static final long PAGE = RegionArena.PAGE_BYTES;
    private static final long LARGE = PAGE + 1L;

    @Test
    void largeTakesTableIsPrimitiveKeyed() throws Exception {
        Field largeTakes = RegionArena.class.getDeclaredField("largeTakes");
        largeTakes.setAccessible(true);
        Object table = largeTakes.get(new RegionArena(PAGE));
        assertTrue(table instanceof Long2ObjectOpenHashMap,
                "largeTakes must be primitive-keyed, was " + table.getClass().getName());
    }

    @Test
    void smallReclaimDoesNotConsumeTheLargeTake() {
        RegionArena arena = new RegionArena(4L * PAGE);
        long large = arena.allocate(LARGE, 16L);
        assertEquals(0L, large);
        long small = arena.allocate(128L, 16L);
        assertEquals(2L * PAGE, small);
        assertEquals(1, arena.freePageCount());

        // The small reclaim probes the table, misses, and evicts its page;
        // the large take must still be filed afterwards.
        arena.releaseImmediate(small, 128L);
        assertEquals(2, arena.freePageCount());
        assertEquals(LARGE, arena.usedBytes());

        arena.releaseImmediate(large, LARGE);
        assertEquals(4, arena.freePageCount());
        assertEquals(0L, arena.usedBytes());
        // Coalesced whole again: a three-page take fits at the base.
        assertEquals(0L, arena.allocate(3L * PAGE, 16L));
    }

    @Test
    void largeReclaimReturnsExactlyThePagesTaken() {
        RegionArena arena = new RegionArena(4L * PAGE);
        long first = arena.allocate(LARGE, 16L);
        long second = arena.allocate(LARGE, 16L);
        assertEquals(0L, first);
        assertEquals(2L * PAGE, second);
        assertEquals(0, arena.freePageCount());
        assertEquals(-1L, arena.allocate(16L, 16L));

        arena.releaseImmediate(first, LARGE);
        assertEquals(2, arena.freePageCount());
        // The returned span is re-let whole, at the same base.
        assertEquals(0L, arena.allocate(LARGE, 16L));
        assertEquals(0, arena.freePageCount());
    }

    @Test
    void deferredLargeReleaseWaitsForItsTimeline() {
        RegionArena arena = new RegionArena(2L * PAGE);
        long large = arena.allocate(LARGE, 16L);
        assertEquals(0L, large);
        arena.releaseDeferred(large, LARGE, 7L);
        assertEquals(1, arena.pendingFreeCount());
        arena.collectCompleted(6L);
        assertEquals(-1L, arena.allocate(LARGE, 16L),
                "timeline 6 has not passed the release at 7");
        arena.collectCompleted(7L);
        assertEquals(0, arena.pendingFreeCount());
        assertEquals(0L, arena.allocate(LARGE, 16L));
    }
}
