package org.soutalab.facet.vulkan.terrain.lane1;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import org.junit.jupiter.api.Test;

/**
 * Contract tests for the redesign PR-4 region slot ledger (verdict item 1): one
 * 256-slot block per 8x4x8 logical region, whole-block release with top compaction
 * (the verdict's block-ID compaction prerequisite, in span form), pooled whole-block
 * reuse, and the reserved overflow block whose record is always written inert.
 * The span discipline pinned here is what keeps the fixed 256-slot blocks from
 * inflating the store's slot high-water - and with it the cull dispatch count -
 * beyond whole dead blocks and live blocks' unfilled tails.
 */
final class RegionSlotAllocatorContractTest {

    /**
     * An aligned native table segment, like the frontend's mapped host buffer (a heap
     * byte-array segment would refuse the aligned record layouts writeRecords uses).
     * Leaked to the global arena on purpose: 2 KiB per call, test-lifetime only.
     */
    private static MemorySegment tableSegment() {
        return Arena.global().allocate(RegionSlotAllocator.TABLE_BYTES,
                RegionSlotAllocator.RECORD_BYTES);
    }

    @Test
    void regionGeometryFloorsNegativeCoordinates() {
        assertEquals(-8, RegionSlotAllocator.regionOriginX(-1));
        assertEquals(-4, RegionSlotAllocator.regionOriginY(-1));
        assertEquals(-8, RegionSlotAllocator.regionOriginZ(-8));
        assertEquals(0, RegionSlotAllocator.regionOriginX(7));
        assertEquals(8, RegionSlotAllocator.regionOriginX(8));
        // Every section of one region shares the region key; the neighbour region differs.
        long key = RegionSlotAllocator.regionKey(0, 0, 0);
        assertEquals(key, RegionSlotAllocator.regionKey(7, 3, 7));
        assertTrue(key != RegionSlotAllocator.regionKey(8, 0, 0));
        assertTrue(key != RegionSlotAllocator.regionKey(-1, 0, 0));
    }

    @Test
    void sectionsOfOneRegionShareOneBlockAndSpanCountsWholeBlocks() {
        RegionSlotAllocator alloc = new RegionSlotAllocator();
        int first = alloc.acquire(0, 0, 0);
        int second = alloc.acquire(7, 3, 7);
        assertEquals(0, first >>> RegionSlotAllocator.BLOCK_SHIFT);
        assertEquals(0, second >>> RegionSlotAllocator.BLOCK_SHIFT);
        assertTrue(first != second);
        assertEquals(RegionSlotAllocator.BLOCK_SLOTS, alloc.span());
        assertEquals(1, alloc.liveBlockCount());

        int other = alloc.acquire(8, 0, 0);
        assertEquals(1, other >>> RegionSlotAllocator.BLOCK_SHIFT);
        assertEquals(2 * RegionSlotAllocator.BLOCK_SLOTS, alloc.span());
        assertEquals(2, alloc.liveBlockCount());
    }

    @Test
    void freedSeatInsideALiveBlockIsReusedFirstFit() {
        RegionSlotAllocator alloc = new RegionSlotAllocator();
        int first = alloc.acquire(0, 0, 0);
        alloc.acquire(1, 0, 0);
        assertTrue(alloc.release(first));
        assertEquals(first, alloc.acquire(2, 0, 0));
        assertEquals(RegionSlotAllocator.BLOCK_SLOTS, alloc.span());
    }

    @Test
    void releasingTheTopBlockShrinksTheSpanAndDrainsPooledTops() {
        RegionSlotAllocator alloc = new RegionSlotAllocator();
        int a = alloc.acquire(0, 0, 0);      // block 0
        int b = alloc.acquire(8, 0, 0);      // block 1
        int c = alloc.acquire(16, 0, 0);     // block 2
        assertEquals(3 * RegionSlotAllocator.BLOCK_SLOTS, alloc.span());

        assertTrue(alloc.release(b));        // interior: pooled whole
        assertEquals(3 * RegionSlotAllocator.BLOCK_SLOTS, alloc.span());
        assertEquals(1, alloc.pooledBlockCount());

        assertTrue(alloc.release(c));        // top: shrink, and the pooled block under it drains too
        assertEquals(RegionSlotAllocator.BLOCK_SLOTS, alloc.span());
        assertEquals(0, alloc.pooledBlockCount());

        assertTrue(alloc.release(a));
        assertEquals(0, alloc.span());
        assertEquals(0, alloc.liveBlockCount());
    }

    @Test
    void pooledInteriorBlockIsReusedWholeByTheNextRegion() {
        RegionSlotAllocator alloc = new RegionSlotAllocator();
        alloc.acquire(0, 0, 0);              // block 0
        int b = alloc.acquire(8, 0, 0);      // block 1
        alloc.acquire(16, 0, 0);             // block 2
        assertTrue(alloc.release(b));
        int reused = alloc.acquire(24, 0, 0);
        assertEquals(1, reused >>> RegionSlotAllocator.BLOCK_SHIFT);
        assertEquals(3 * RegionSlotAllocator.BLOCK_SLOTS, alloc.span());
        assertEquals(0, alloc.pooledBlockCount());
    }

    @Test
    void releaseRejectsForeignAndDoubleFrees() {
        RegionSlotAllocator alloc = new RegionSlotAllocator();
        int slot = alloc.acquire(0, 0, 0);
        assertFalse(alloc.release(slot + 1));
        assertFalse(alloc.release(-1));
        assertFalse(alloc.release(300));
        assertTrue(alloc.release(slot));
        assertFalse(alloc.release(slot));
    }

    @Test
    void overflowBlockSeatsPastTheRegularCapAndWritesInert() {
        RegionSlotAllocator alloc = new RegionSlotAllocator();
        // One section in each of the 127 regular regions.
        for (int region = 0; region < RegionSlotAllocator.MAX_REGULAR_BLOCKS; region++) {
            int slot = alloc.acquire(region * 8, 0, 0);
            assertEquals(region, slot >>> RegionSlotAllocator.BLOCK_SHIFT);
        }
        assertEquals(RegionSlotAllocator.MAX_REGULAR_BLOCKS * RegionSlotAllocator.BLOCK_SLOTS,
                alloc.span());
        assertTrue(alloc.canAccommodate(2000, 0, 0));

        int overflow = alloc.acquire(2000, 0, 0);
        assertEquals(RegionSlotAllocator.OVERFLOW_BLOCK_INDEX,
                overflow >>> RegionSlotAllocator.BLOCK_SHIFT);
        assertEquals(1, alloc.overflowCount());
        // Seating the overflow block extends the span to the full table, and only there.
        assertEquals(RegionSlotAllocator.MAX_BLOCKS * RegionSlotAllocator.BLOCK_SLOTS, alloc.span());

        MemorySegment table = tableSegment();
        alloc.writeRecords(table);
        long overflowOffset = (long) RegionSlotAllocator.OVERFLOW_BLOCK_INDEX
                * RegionSlotAllocator.RECORD_BYTES;
        assertEquals(0L, table.get(ValueLayout.JAVA_LONG, overflowOffset));
        assertEquals(0L, table.get(ValueLayout.JAVA_LONG, overflowOffset + 8L));

        // Releasing the overflow seat shrinks the span back to the frontier.
        assertTrue(alloc.release(overflow));
        assertEquals(0, alloc.overflowCount());
        assertEquals(RegionSlotAllocator.MAX_REGULAR_BLOCKS * RegionSlotAllocator.BLOCK_SLOTS,
                alloc.span());
    }

    @Test
    void fullTableRefusesNewSections() {
        RegionSlotAllocator alloc = new RegionSlotAllocator();
        for (int region = 0; region < RegionSlotAllocator.MAX_REGULAR_BLOCKS; region++) {
            alloc.acquire(region * 8, 0, 0);
        }
        // Fill the overflow block completely (its seats are first-fit, coordinates arbitrary).
        for (int seat = 0; seat < RegionSlotAllocator.BLOCK_SLOTS; seat++) {
            assertTrue(alloc.acquire(2000 + seat, 64, 0) >= 0);
        }
        assertEquals(RegionSlotAllocator.BLOCK_SLOTS, alloc.overflowCount());
        assertFalse(alloc.canAccommodate(9999, 0, 0));
        assertEquals(-1, alloc.acquire(9999, 0, 0));
        // A section of a live region with a free seat is still accommodated.
        assertTrue(alloc.canAccommodate(1, 0, 0));
    }

    @Test
    void writeRecordsCarriesLiveOriginsAndCountsOnly() {
        RegionSlotAllocator alloc = new RegionSlotAllocator();
        alloc.acquire(9, 5, 10);   // region origin (8, 4, 8), block 0
        alloc.acquire(15, 7, 15);  // same region
        MemorySegment table = tableSegment();
        alloc.writeRecords(table);
        assertEquals(8, table.get(ValueLayout.JAVA_INT, 0L));
        assertEquals(4, table.get(ValueLayout.JAVA_INT, 4L));
        assertEquals(8, table.get(ValueLayout.JAVA_INT, 8L));
        assertEquals(2, table.get(ValueLayout.JAVA_INT, 12L));
        // Untouched blocks are inert zeros.
        assertEquals(0L, table.get(ValueLayout.JAVA_LONG, RegionSlotAllocator.RECORD_BYTES));
        assertEquals(0L, table.get(ValueLayout.JAVA_LONG, RegionSlotAllocator.RECORD_BYTES + 8L));
    }

    @Test
    void clearResetsTheWholeLedger() {
        RegionSlotAllocator alloc = new RegionSlotAllocator();
        alloc.acquire(0, 0, 0);
        alloc.acquire(8, 0, 0);
        alloc.clear();
        assertEquals(0, alloc.span());
        assertEquals(0, alloc.liveBlockCount());
        assertEquals(0, alloc.pooledBlockCount());
        assertEquals(0, alloc.overflowCount());
        // The frontier restarts at block 0.
        assertEquals(0, alloc.acquire(0, 0, 0) >>> RegionSlotAllocator.BLOCK_SHIFT);
    }
}
