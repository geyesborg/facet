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
 * Execution contract for the staging chunk pool's timeline lifecycle (final-form
 * Step 5, contract UO-2): a chunk whose copies were recorded returns to the pool
 * only once the completed watermark covers the submit sequence it was retired
 * under - never at record time, never at an earlier watermark - while a chunk
 * whose copies were never recorded comes back immediately, and exhaustion is a
 * {@code null} (the caller keeps the legacy path), never a block.
 */
class StagingChunkTimelineLifecycleTest {

    private static StagingChunkPool poolOver(Arena arena, int chunkCount, long chunkBytes) {
        MemorySegment mapped = arena.allocate(chunkBytes * chunkCount, 8L);
        return StagingChunkPool.overMemory(0x5EC0L, mapped, chunkBytes, chunkCount, () -> {
        });
    }

    @Test
    void retiredChunkReturnsOnlyWhenTheWatermarkCoversItsStamp() {
        try (Arena arena = Arena.ofConfined()) {
            StagingChunkPool pool = poolOver(arena, 2, 4096L);
            StagingChunk chunk = pool.acquire();
            assertNotNull(chunk);
            pool.retire(chunk, 10L);

            pool.collectCompleted(9L);
            assertEquals(1, pool.inUseCount(),
                    "a chunk retired under 10 is still out at watermark 9");

            pool.collectCompleted(10L);
            assertEquals(0, pool.inUseCount(),
                    "the watermark covering the stamp frees the chunk");

            StagingChunk again = pool.acquire();
            assertNotNull(again);
            assertEquals(chunk.index(), again.index(),
                    "the freed chunk is the one handed out again");
            pool.releaseUnused(again);
            assertEquals(0, pool.inUseCount());
        }
    }

    @Test
    void acquireReclaimsInlineAgainstTheLastWatermark() {
        try (Arena arena = Arena.ofConfined()) {
            StagingChunkPool pool = poolOver(arena, 1, 4096L);
            StagingChunk chunk = pool.acquire();
            pool.retire(chunk, 7L);
            pool.collectCompleted(7L);
            // No explicit free step exists: the next acquire sees the reclaimed chunk.
            assertNotNull(pool.acquire(), "acquire reclaims retired chunks the watermark covers");
        }
    }

    @Test
    void exhaustionReturnsNullAndCountsInsteadOfBlocking() {
        try (Arena arena = Arena.ofConfined()) {
            StagingChunkPool pool = poolOver(arena, 2, 4096L);
            StagingChunk first = pool.acquire();
            StagingChunk second = pool.acquire();
            assertNotNull(first);
            assertNotNull(second);
            assertNull(pool.acquire(), "a full pool answers null, never a wait (UO-2)");
            assertEquals(1L, pool.exhaustionCount());

            pool.retire(first, 3L);
            assertNull(pool.acquire(),
                    "a retired-but-uncompleted chunk does not relieve exhaustion");
            pool.collectCompleted(3L);
            assertNotNull(pool.acquire(), "completion of the retired stamp frees a chunk");
        }
    }

    @Test
    void releaseUnusedIsImmediateAndNeedsNoWatermark() {
        try (Arena arena = Arena.ofConfined()) {
            StagingChunkPool pool = poolOver(arena, 1, 4096L);
            StagingChunk chunk = pool.acquire();
            pool.releaseUnused(chunk);
            assertEquals(0, pool.inUseCount(),
                    "an unused chunk returns at once: nothing has read it");
            assertEquals(1L, pool.releaseUnusedCount());
            assertNotNull(pool.acquire());
        }
    }

    @Test
    void repeatedAcquireAndReturnLeavesNoChunkStranded() {
        try (Arena arena = Arena.ofConfined()) {
            StagingChunkPool pool = poolOver(arena, 3, 4096L);
            for (int i = 0; i < 64; i++) {
                StagingChunk chunk = pool.acquire();
                assertNotNull(chunk, "cycle " + i + " must find a chunk");
                if ((i & 1) == 0) {
                    pool.retire(chunk, 100L + i);
                    pool.collectCompleted(100L + i);
                } else {
                    pool.releaseUnused(chunk);
                }
            }
            assertEquals(0, pool.inUseCount(), "no chunk leaks across acquire/return cycles");
        }
    }

    @Test
    void doubleRetireAndForeignChunksAreRefused() {
        try (Arena arena = Arena.ofConfined()) {
            StagingChunkPool pool = poolOver(arena, 1, 4096L);
            StagingChunkPool other = poolOver(arena, 1, 4096L);
            StagingChunk chunk = pool.acquire();
            pool.retire(chunk, 5L);
            assertThrows(IllegalStateException.class, () -> pool.retire(chunk, 6L),
                    "a retired chunk cannot retire twice");
            assertThrows(IllegalStateException.class, () -> pool.releaseUnused(chunk),
                    "a retired chunk cannot come back as unused");
            StagingChunk foreign = other.acquire();
            assertThrows(IllegalArgumentException.class, () -> pool.retire(foreign, 1L),
                    "a chunk of another pool is refused");
            assertTrue(pool.summary().contains("retired=1"));
        }
    }

    @Test
    void watermarkNeverMovesBackwards() {
        try (Arena arena = Arena.ofConfined()) {
            StagingChunkPool pool = poolOver(arena, 1, 4096L);
            StagingChunk chunk = pool.acquire();
            pool.retire(chunk, 20L);
            pool.collectCompleted(25L);
            assertEquals(0, pool.inUseCount(), "watermark 25 covers the stamp 20");
            StagingChunk again = pool.acquire();
            pool.retire(again, 30L);
            pool.collectCompleted(21L);
            assertEquals(1, pool.inUseCount(),
                    "a lower collect must not move the watermark (25) - and 25 < 30 keeps the chunk out");
            pool.collectCompleted(29L);
            assertEquals(1, pool.inUseCount(), "29 still does not cover the stamp 30");
            pool.collectCompleted(30L);
            assertEquals(0, pool.inUseCount());
        }
    }

    @Test
    void closeWaitsForActiveWriterBeforeFreeingTheMapping() throws Exception {
        try (Arena arena = Arena.ofConfined()) {
            CountDownLatch closeRan = new CountDownLatch(1);
            MemorySegment mapped = arena.allocate(4096L, 8L);
            StagingChunkPool pool = StagingChunkPool.overMemory(0x5EC1L, mapped, 4096L, 1,
                    closeRan::countDown);
            StagingChunk chunk = pool.acquire();
            assertNotNull(chunk);
            assertTrue(pool.beginWrite(chunk), "the producer starts a write lease");
            Thread closer = new Thread(pool::close, "Test-StagingPool-Closer");
            closer.start();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (!pool.isClosed() && System.nanoTime() < deadline) {
                Thread.onSpinWait();
            }
            assertTrue(pool.isClosed(), "close starts closing the pool");
            assertFalse(closeRan.await(150, TimeUnit.MILLISECONDS),
                    "close must not free the mapping while a writer is active");
            assertFalse(pool.endWrite(chunk), "endWrite reports the pool closed");
            assertTrue(closeRan.await(30, TimeUnit.SECONDS),
                    "close frees the mapping once the writer ends");
            closer.join(30_000L);
            pool.releaseUnused(chunk);
            assertNull(pool.acquire(), "a closed pool refuses new acquisitions");
        }
    }

    @Test
    void chunkSegmentsAreDisjointSlicesOfTheMapping() {
        try (Arena arena = Arena.ofConfined()) {
            StagingChunkPool pool = poolOver(arena, 2, 1024L);
            StagingChunk first = pool.acquire();
            StagingChunk second = pool.acquire();
            assertEquals(0L, first.offset());
            assertEquals(1024L, second.offset());
            assertEquals(1024L, first.segment().byteSize());
            first.segment().set(java.lang.foreign.ValueLayout.JAVA_INT, 0L, 0x11223344);
            assertEquals(0, second.segment().get(java.lang.foreign.ValueLayout.JAVA_INT, 0L),
                    "one chunk's writes never land in another chunk");
        }
    }
}
