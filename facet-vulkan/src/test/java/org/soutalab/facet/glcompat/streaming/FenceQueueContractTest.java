package org.soutalab.facet.glcompat.streaming;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A fence entry pairs a sync object with the bytes reclaim returns when it signals, so
 * {@code enqueue} must refuse entries reclaim cannot honour - a zero id (no sync object),
 * a non-positive byte count, and a second live entry for one sync - with no state moved.
 */
class FenceQueueContractTest {

    @Test
    void refusesZeroIdAndNonPositiveByteCountsWithNoStateMoved() {
        FenceQueue queue = new FenceQueue();
        queue.enqueue(11L, 100);

        assertThrows(IllegalArgumentException.class, () -> queue.enqueue(0L, 100));
        assertThrows(IllegalArgumentException.class, () -> queue.enqueue(12L, 0));
        assertThrows(IllegalArgumentException.class, () -> queue.enqueue(12L, -1));
        assertThrows(IllegalArgumentException.class,
                () -> queue.enqueue(12L, Integer.MIN_VALUE));

        assertEquals(1, queue.size());
        assertEquals(11L, queue.firstId());
        assertEquals(100, queue.firstBytes());

        // The refused shapes consumed no slot: the next valid entry queues behind 11.
        queue.enqueue(12L, 1);
        assertEquals(2, queue.size());
        queue.dequeue();
        assertEquals(12L, queue.firstId());
        assertEquals(1, queue.firstBytes());
    }

    @Test
    void refusesASecondLiveEntryForOneSyncButAllowsReuseAfterDequeue() {
        FenceQueue queue = new FenceQueue();
        for (long id = 1L; id <= 8L; id++) {
            queue.enqueue(id, (int) id * 10);
        }
        // Full queue: a refused duplicate must not grow or move anything either.
        assertThrows(IllegalStateException.class, () -> queue.enqueue(8L, 80));
        assertThrows(IllegalStateException.class, () -> queue.enqueue(1L, 10));
        assertEquals(8, queue.size());
        assertEquals(1L, queue.firstId());

        // Once dequeued the sync was deleted, so its id is free to be queued again,
        // even while the stale copy still sits in the ring behind the head.
        queue.dequeue();
        queue.enqueue(1L, 15);
        assertThrows(IllegalStateException.class, () -> queue.enqueue(1L, 15));

        // Order survives the wrap and the grow the ninth live entry forces.
        queue.enqueue(9L, 90);
        long[] expectedIds = {2L, 3L, 4L, 5L, 6L, 7L, 8L, 1L, 9L};
        int[] expectedBytes = {20, 30, 40, 50, 60, 70, 80, 15, 90};
        for (int i = 0; i < expectedIds.length; i++) {
            assertEquals(expectedIds[i], queue.firstId());
            assertEquals(expectedBytes[i], queue.firstBytes());
            queue.dequeue();
        }
        assertTrue(queue.isEmpty());
    }

    @Test
    void boundaryShapesStayValid() {
        FenceQueue queue = new FenceQueue();
        // Smallest and largest byte counts, and opaque ids whose sign means nothing.
        queue.enqueue(-1L, 1);
        queue.enqueue(Long.MAX_VALUE, Integer.MAX_VALUE);
        assertEquals(2, queue.size());
        assertEquals(-1L, queue.firstId());
        assertEquals(1, queue.firstBytes());
        queue.dequeue();
        assertEquals(Long.MAX_VALUE, queue.firstId());
        assertEquals(Integer.MAX_VALUE, queue.firstBytes());
    }
}
