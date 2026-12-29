package org.soutalab.facet.vulkan.terrain.lane1;

import org.junit.jupiter.api.Test;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The staging pool's write lease is per chunk, not a bare pool-wide count: close
 * waits on that count before freeing the mapped backing buffer, so the count
 * must name exactly the chunks being written. A second {@code beginWrite} on an
 * already-leased chunk, an {@code endWrite} naming a chunk with no lease open,
 * and returning or retiring a chunk mid-write are each refused with no state
 * moved - on the original count-only lease the mismatched end drained another
 * chunk's lease (close could then free the mapping under its writer) and the
 * mid-write return handed the chunk to the next build while the first build's
 * serializer was still writing it. The one live route (acquire, begin, write,
 * end, then release or retire) stays valid throughout.
 */
class StagingChunkWriteLeaseContractTest {

    private static StagingChunkPool poolOver(Arena arena, int chunkCount) {
        MemorySegment mapped = arena.allocate(4096L * chunkCount, 8L);
        return StagingChunkPool.overMemory(0x5EC2L, mapped, 4096L, chunkCount, () -> {
        });
    }

    @Test
    void secondBeginOnALeasedChunkIsRefusedAndMovesNothing() {
        try (Arena arena = Arena.ofConfined()) {
            StagingChunkPool pool = poolOver(arena, 1);
            StagingChunk chunk = pool.acquire();
            assertNotNull(chunk);
            assertTrue(pool.beginWrite(chunk));
            assertThrows(IllegalStateException.class, () -> pool.beginWrite(chunk),
                    "a chunk already being written cannot take a second lease");
            assertTrue(pool.endWrite(chunk), "the one open lease ends normally");
            assertThrows(IllegalStateException.class, () -> pool.endWrite(chunk),
                    "the refused second begin left no second lease to end");
            pool.releaseUnused(chunk);
            assertEquals(0, pool.inUseCount());
        }
    }

    @Test
    void endWriteNamingAnUnleasedChunkDoesNotEndAnotherChunksLease() throws Exception {
        try (Arena arena = Arena.ofConfined()) {
            CountDownLatch closeRan = new CountDownLatch(1);
            MemorySegment mapped = arena.allocate(8192L, 8L);
            StagingChunkPool pool = StagingChunkPool.overMemory(0x5EC3L, mapped, 4096L, 2,
                    closeRan::countDown);
            StagingChunk writing = pool.acquire();
            StagingChunk idle = pool.acquire();
            assertNotNull(writing);
            assertNotNull(idle);
            assertTrue(pool.beginWrite(writing));
            assertThrows(IllegalStateException.class, () -> pool.endWrite(idle),
                    "ending a chunk with no lease open must not drain the writer's lease");
            Thread closer = new Thread(pool::close, "Test-StagingLease-Closer");
            closer.start();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (!pool.isClosed() && System.nanoTime() < deadline) {
                Thread.onSpinWait();
            }
            assertTrue(pool.isClosed(), "close starts closing the pool");
            assertFalse(closeRan.await(150, TimeUnit.MILLISECONDS),
                    "close still waits for the chunk actually being written");
            assertFalse(pool.endWrite(writing), "endWrite reports the pool closed");
            assertTrue(closeRan.await(30, TimeUnit.SECONDS),
                    "close frees the mapping once the real writer ends");
            closer.join(30_000L);
        }
    }

    @Test
    void releaseUnusedWhileWritingIsRefusedAndTheChunkStaysCheckedOut() {
        try (Arena arena = Arena.ofConfined()) {
            StagingChunkPool pool = poolOver(arena, 2);
            StagingChunk chunk = pool.acquire();
            assertNotNull(chunk);
            assertTrue(pool.beginWrite(chunk));
            assertThrows(IllegalStateException.class, () -> pool.releaseUnused(chunk),
                    "a chunk being written cannot come back unused");
            assertEquals(0L, pool.releaseUnusedCount(), "the refused return counted nothing");
            assertEquals(1, pool.inUseCount(), "the chunk stays checked out to its writer");
            StagingChunk other = pool.acquire();
            assertNotNull(other);
            assertTrue(other.index() != chunk.index(),
                    "the next build is handed a different chunk, never the one being written");
            assertNull(pool.acquire(), "both chunks are out; the pool answers null");
            assertTrue(pool.endWrite(chunk));
            pool.releaseUnused(chunk);
            assertEquals(1L, pool.releaseUnusedCount(), "after the lease ends the return is valid");
            pool.releaseUnused(other);
            assertEquals(0, pool.inUseCount());
        }
    }

    @Test
    void retireWhileWritingIsRefusedAndTheChunkIsNotReclaimed() {
        try (Arena arena = Arena.ofConfined()) {
            StagingChunkPool pool = poolOver(arena, 1);
            StagingChunk chunk = pool.acquire();
            assertNotNull(chunk);
            assertTrue(pool.beginWrite(chunk));
            assertThrows(IllegalStateException.class, () -> pool.retire(chunk, 5L),
                    "a chunk being written cannot retire under a submit stamp");
            assertEquals(0L, pool.retireCount(), "the refused retire counted nothing");
            pool.collectCompleted(100L);
            assertEquals(1, pool.inUseCount(),
                    "no stamp was recorded, so the watermark reclaims nothing");
            assertTrue(pool.endWrite(chunk));
            pool.retire(chunk, 5L);
            assertEquals(1L, pool.retireCount(), "after the lease ends the retire is valid");
            pool.collectCompleted(100L);
            assertEquals(0, pool.inUseCount(), "the covering watermark frees the chunk");
        }
    }

    @Test
    void theLiveLeaseCycleStaysValidAcrossReuse() {
        try (Arena arena = Arena.ofConfined()) {
            StagingChunkPool pool = poolOver(arena, 1);
            StagingChunk chunk = pool.acquire();
            assertNotNull(chunk);
            assertThrows(IllegalStateException.class, () -> pool.endWrite(chunk),
                    "no lease is open before the first begin");
            assertTrue(pool.beginWrite(chunk));
            assertTrue(pool.endWrite(chunk));
            pool.releaseUnused(chunk);
            assertThrows(IllegalStateException.class, () -> pool.beginWrite(chunk),
                    "a free chunk cannot be written");
            StagingChunk again = pool.acquire();
            assertNotNull(again);
            assertEquals(chunk.index(), again.index(), "the freed chunk is handed out again");
            assertTrue(pool.beginWrite(again), "the reused chunk takes a fresh lease");
            assertTrue(pool.endWrite(again));
            pool.retire(again, 7L);
            pool.collectCompleted(7L);
            assertEquals(0, pool.inUseCount());
        }
    }
}
