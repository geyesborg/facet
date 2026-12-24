package org.soutalab.facet.forge.lod;

import it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Perf seat 109 (#1822): the ungenerated-territory supply queue held packed
 * chunkKeys in a boxed {@code ArrayDeque<Long>} beside its already-primitive
 * dedup set, so every enqueued chunk allocated a {@code Long} (a packed
 * chunkKey is never in the Long cache) and unboxed it again on drain. The
 * queue is now a {@link LongArrayFIFOQueue}; FIFO order, the dedup pairing
 * and the bounded drain must stay exactly as they were.
 */
class FacetLodSupplyQueuePrimitiveContractTest {

    private static long chunkKey(int cx, int cz) {
        return (((long) cx) << 32) | (cz & 0xFFFFFFFFL);
    }

    private static Set<Long> tileChunkKeys(int baseCx, int baseCz) {
        Set<Long> keys = new HashSet<>();
        for (int dz = 0; dz < 4; dz++) {
            for (int dx = 0; dx < 4; dx++) {
                keys.add(chunkKey(baseCx + dx, baseCz + dz));
            }
        }
        return keys;
    }

    @Test
    void supplyQueueIsDeclaredPrimitive() throws Exception {
        assertEquals(LongArrayFIFOQueue.class,
                FacetLodDriver.class.getDeclaredField("supplyChunkQueue").getType(),
                "the supply queue must stay unboxed; a boxed deque re-allocates a Long per chunk");
    }

    @Test
    void fifoOrderDedupAndReenqueueAreExact(@TempDir Path tmp) throws Exception {
        try (FacetLodDriver driver = new FacetLodDriver(tmp)) {
            assertEquals(0, driver.drainSupplyChunks(4).length, "draining an empty queue yields nothing");

            // L1 tile (5,-3): chunks (20..23, -12..-9), enqueued center-out.
            assertEquals(16, driver.enqueueTileSupplyChunks(1, 5, -3));
            assertEquals(0, driver.enqueueTileSupplyChunks(1, 5, -3),
                    "already-queued chunks are not enqueued twice");
            assertEquals(16, driver.supplyQueueSize());

            long[] drained = driver.drainSupplyChunks(Integer.MAX_VALUE);
            assertEquals(16, drained.length);
            // Center 2x2 first, in dz-then-dx order, then the border ring.
            assertEquals(chunkKey(21, -11), drained[0]);
            assertEquals(chunkKey(22, -11), drained[1]);
            assertEquals(chunkKey(21, -10), drained[2]);
            assertEquals(chunkKey(22, -10), drained[3]);
            Set<Long> drainedSet = new HashSet<>();
            for (long key : drained) {
                assertTrue(drainedSet.add(key), "no chunk drains twice");
            }
            assertEquals(tileChunkKeys(20, -12), drainedSet);
            assertEquals(0, driver.supplyQueueSize());

            // Drained chunks leave the dedup set with the queue, so a retry
            // re-enqueues the whole tile; a second tile appends behind the
            // first tile's remainder in request order.
            assertEquals(16, driver.enqueueTileSupplyChunks(1, 5, -3));
            assertEquals(4, driver.drainSupplyChunks(4).length);
            assertEquals(16, driver.enqueueTileSupplyChunks(1, 6, -3));
            assertEquals(28, driver.supplyQueueSize());
            long[] rest = driver.drainSupplyChunks(Integer.MAX_VALUE);
            assertEquals(28, rest.length);
            Set<Long> firstRemainder = new HashSet<>();
            for (int i = 0; i < 12; i++) {
                firstRemainder.add(rest[i]);
            }
            Set<Long> expectedRemainder = tileChunkKeys(20, -12);
            expectedRemainder.remove(chunkKey(21, -11));
            expectedRemainder.remove(chunkKey(22, -11));
            expectedRemainder.remove(chunkKey(21, -10));
            expectedRemainder.remove(chunkKey(22, -10));
            assertEquals(expectedRemainder, firstRemainder,
                    "the first tile's border drains before the second tile is touched");
            assertEquals(chunkKey(25, -11), rest[12], "the second tile then drains center-out");
            Set<Long> secondTile = new HashSet<>();
            for (int i = 12; i < 28; i++) {
                secondTile.add(rest[i]);
            }
            assertEquals(tileChunkKeys(24, -12), secondTile);
            assertEquals(0, driver.supplyQueueSize());
        }
    }
}
