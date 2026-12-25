package org.soutalab.facet.vulkan.terrain.lane1;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.reflect.Field;
import org.junit.jupiter.api.Test;

/**
 * Perf seat 78 under #1822: the logical-region slot ledger's tables are
 * primitive/direct. While the {@code facet.terrain.logicalRegions} probe is
 * on, every section upload probes {@code blocksByRegion} twice
 * ({@code canAccommodate} then {@code acquire}) and every section free
 * probes {@code blocksByIndex} once ({@code release}); both were boxed
 * {@code HashMap}s, and pooled block indices sat in an
 * {@code ArrayDeque<Integer>}. Block indices are bounded by
 * {@code MAX_BLOCKS}, so the by-index table is a direct array - but
 * {@code release} must keep answering false for a slot past the table
 * instead of indexing past it. Pooled reuse stays FIFO in release order,
 * and releasing the frontier top still drains pooled blocks that become
 * the top, wherever they sit in the pool.
 */
final class RegionSlotAllocatorPrimitiveTablesContractTest {

    @Test
    void ledgerTablesArePrimitiveOrDirect() throws Exception {
        Field byRegion = RegionSlotAllocator.class.getDeclaredField("blocksByRegion");
        assertEquals(Long2ObjectOpenHashMap.class, byRegion.getType(),
                "blocksByRegion must be primitive keyed");
        Field byIndex = RegionSlotAllocator.class.getDeclaredField("blocksByIndex");
        assertTrue(byIndex.getType().isArray(),
                "blocksByIndex is bounded by MAX_BLOCKS and must be a direct array");
        Field pooled = RegionSlotAllocator.class.getDeclaredField("pooledBlocks");
        assertEquals(IntArrayList.class, pooled.getType(),
                "pooledBlocks must hold primitive indices");
    }

    @Test
    void releasePastTheTableAnswersFalseInsteadOfIndexingPastIt() {
        RegionSlotAllocator alloc = new RegionSlotAllocator();
        int slot = alloc.acquire(0, 0, 0);
        // First slot past the descriptor table, and a far foreign slot:
        // the boxed map answered null for both; the array must not throw.
        assertFalse(alloc.release(RegionSlotAllocator.MAX_BLOCKS
                << RegionSlotAllocator.BLOCK_SHIFT));
        assertFalse(alloc.release(Integer.MAX_VALUE));
        assertTrue(alloc.release(slot));
        assertFalse(alloc.release(slot));
    }

    @Test
    void pooledBlocksAreReusedInReleaseOrder() {
        RegionSlotAllocator alloc = new RegionSlotAllocator();
        alloc.acquire(0, 0, 0);              // block 0
        int b = alloc.acquire(8, 0, 0);      // block 1
        int c = alloc.acquire(16, 0, 0);     // block 2
        alloc.acquire(24, 0, 0);             // block 3
        assertTrue(alloc.release(c));        // pooled first: 2
        assertTrue(alloc.release(b));        // pooled second: 1
        assertEquals(2, alloc.pooledBlockCount());
        // FIFO: the earlier-released block is reused first, as the deque did.
        assertEquals(2, alloc.acquire(32, 0, 0) >>> RegionSlotAllocator.BLOCK_SHIFT);
        assertEquals(1, alloc.acquire(40, 0, 0) >>> RegionSlotAllocator.BLOCK_SHIFT);
        assertEquals(0, alloc.pooledBlockCount());
        assertEquals(4 * RegionSlotAllocator.BLOCK_SLOTS, alloc.span());
    }

    @Test
    void frontierShrinkDrainsPooledTopWhereverItSitsInThePool() {
        RegionSlotAllocator alloc = new RegionSlotAllocator();
        alloc.acquire(0, 0, 0);              // block 0
        int b = alloc.acquire(8, 0, 0);      // block 1
        int c = alloc.acquire(16, 0, 0);     // block 2
        int d = alloc.acquire(24, 0, 0);     // block 3 (frontier top)
        assertTrue(alloc.release(b));        // pool: [1]
        assertTrue(alloc.release(c));        // pool: [1, 2]
        // Releasing the top shrinks the frontier, then the pooled blocks
        // under it drain in the same pass - 2 first (not the pool head),
        // then 1 once it becomes the top - so the span compacts to the
        // one live block and the pool empties, exactly as the deque did.
        assertTrue(alloc.release(d));
        assertEquals(RegionSlotAllocator.BLOCK_SLOTS, alloc.span());
        assertEquals(0, alloc.pooledBlockCount());
        assertEquals(1, alloc.acquire(32, 0, 0) >>> RegionSlotAllocator.BLOCK_SHIFT);
        assertEquals(2 * RegionSlotAllocator.BLOCK_SLOTS, alloc.span());
    }

    @Test
    void clearEmptiesEveryTableAndRecordsWriteInert() {
        RegionSlotAllocator alloc = new RegionSlotAllocator();
        alloc.acquire(9, 5, 10);
        int b = alloc.acquire(24, 0, 0);
        alloc.acquire(40, 0, 0);
        assertTrue(alloc.release(b));
        assertEquals(1, alloc.pooledBlockCount());
        alloc.clear();
        assertEquals(0, alloc.span());
        assertEquals(0, alloc.liveBlockCount());
        assertEquals(0, alloc.pooledBlockCount());
        MemorySegment table = Arena.global().allocate(RegionSlotAllocator.TABLE_BYTES,
                RegionSlotAllocator.RECORD_BYTES);
        alloc.writeRecords(table);
        for (int index = 0; index < RegionSlotAllocator.MAX_BLOCKS; index++) {
            long offset = (long) index * RegionSlotAllocator.RECORD_BYTES;
            assertEquals(0L, table.get(ValueLayout.JAVA_LONG, offset));
            assertEquals(0L, table.get(ValueLayout.JAVA_LONG, offset + 8L));
        }
        // The frontier restarts at block 0 after a clear.
        assertEquals(0, alloc.acquire(0, 0, 0) >>> RegionSlotAllocator.BLOCK_SHIFT);
        assertTrue(alloc.canAccommodate(1, 0, 0));
    }
}
