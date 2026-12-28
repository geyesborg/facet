package org.soutalab.facet.vulkan.terrain.lane1;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import org.junit.jupiter.api.Test;

/**
 * {@code writeRecords} validates its destination whole before writing any
 * record: a segment shorter than the 2048-byte table, or one not 8-byte
 * aligned for the record layouts, is refused and left byte-for-byte
 * untouched instead of taking the records that fit (or the live records'
 * int writes) and throwing part-way. Exact-size, longer, and
 * 8-but-not-16-byte-aligned segments stay valid.
 */
final class RegionSlotAllocatorWriteRecordsGuardContractTest {

    private static final byte SENTINEL = (byte) 0x5A;

    private static RegionSlotAllocator allocatorWithLiveBlock() {
        RegionSlotAllocator alloc = new RegionSlotAllocator();
        alloc.acquire(9, 5, 10);   // region origin (8, 4, 8), block 0
        alloc.acquire(15, 7, 15);  // same region
        return alloc;
    }

    private static MemorySegment sentinelSegment(long bytes) {
        MemorySegment segment = Arena.global().allocate(bytes, 16L);
        segment.fill(SENTINEL);
        return segment;
    }

    private static void assertAllSentinel(MemorySegment segment, long from, long to) {
        for (long offset = from; offset < to; offset++) {
            assertEquals(SENTINEL, segment.get(ValueLayout.JAVA_BYTE, offset),
                    "byte " + offset + " must be untouched");
        }
    }

    @Test
    void shortSegmentIsRefusedBeforeAnyRecordIsWritten() {
        RegionSlotAllocator alloc = allocatorWithLiveBlock();
        for (long size : new long[] {0L, 8L, 16L, 2032L, 2047L}) {
            MemorySegment table = sentinelSegment(2048L).asSlice(0L, size);
            assertThrows(IllegalArgumentException.class, () -> alloc.writeRecords(table),
                    "size " + size);
            assertAllSentinel(table, 0L, size);
        }
        // The refusals moved no allocator state.
        assertEquals(1, alloc.liveBlockCount());
        assertEquals(256, alloc.span());
    }

    @Test
    void unalignedSegmentIsRefusedBeforeAnyRecordIsWritten() {
        RegionSlotAllocator alloc = allocatorWithLiveBlock();
        for (long sliceOffset : new long[] {1L, 2L, 4L}) {
            MemorySegment table = sentinelSegment(2064L).asSlice(sliceOffset, 2048L);
            assertThrows(IllegalArgumentException.class, () -> alloc.writeRecords(table),
                    "slice offset " + sliceOffset);
            assertAllSentinel(table, 0L, 2048L);
        }
        assertEquals(1, alloc.liveBlockCount());
        assertEquals(256, alloc.span());
    }

    @Test
    void nullSegmentIsRefusedAndMovesNoState() {
        RegionSlotAllocator alloc = allocatorWithLiveBlock();
        assertThrows(NullPointerException.class, () -> alloc.writeRecords(null));
        assertEquals(1, alloc.liveBlockCount());
        assertEquals(256, alloc.span());
    }

    @Test
    void exactLongerAndEightByteAlignedSegmentsStayValid() {
        RegionSlotAllocator alloc = allocatorWithLiveBlock();

        MemorySegment exact = sentinelSegment(2048L);
        alloc.writeRecords(exact);
        assertEquals(8, exact.get(ValueLayout.JAVA_INT, 0L));
        assertEquals(4, exact.get(ValueLayout.JAVA_INT, 4L));
        assertEquals(8, exact.get(ValueLayout.JAVA_INT, 8L));
        assertEquals(2, exact.get(ValueLayout.JAVA_INT, 12L));
        assertEquals(0L, exact.get(ValueLayout.JAVA_LONG, 16L));
        assertEquals(0L, exact.get(ValueLayout.JAVA_LONG, 2040L));

        // Longer than the table: the table is written, the tail is untouched.
        MemorySegment longer = sentinelSegment(4096L);
        alloc.writeRecords(longer);
        assertEquals(2, longer.get(ValueLayout.JAVA_INT, 12L));
        assertEquals(0L, longer.get(ValueLayout.JAVA_LONG, 2040L));
        assertAllSentinel(longer, 2048L, 4096L);

        // 8-byte aligned but not 16-byte aligned is still a valid destination.
        MemorySegment eightAligned = sentinelSegment(2064L).asSlice(8L, 2048L);
        alloc.writeRecords(eightAligned);
        assertEquals(8, eightAligned.get(ValueLayout.JAVA_INT, 0L));
        assertEquals(2, eightAligned.get(ValueLayout.JAVA_INT, 12L));
        assertEquals(0L, eightAligned.get(ValueLayout.JAVA_LONG, 2040L));
    }
}
