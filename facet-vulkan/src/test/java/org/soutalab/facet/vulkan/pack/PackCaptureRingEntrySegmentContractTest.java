package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract for {@link PackCaptureRing#entrySegment(int)}: one cached native
 * view per entry so repeated reads of the same entry state return the same
 * instance, while growth and reset rebuild the views over the ring's current
 * address and empty entries share one zero-length segment.
 */
class PackCaptureRingEntrySegmentContractTest {

    private static final int FORMAT_ID = 1;
    private static final int DRAW_MODE = 7;

    private static int append(PackCaptureRing ring, long sourceAddress, int byteLength) {
        return ring.appendEntry(sourceAddress, byteLength, FORMAT_ID, DRAW_MODE,
                new float[16], new float[16], 0L, 0L, 0, -1, null, false, -1);
    }

    private static MemorySegment source(Arena arena, byte[] bytes) {
        MemorySegment source = arena.allocate(bytes.length);
        source.copyFrom(MemorySegment.ofArray(bytes));
        return source;
    }

    private static byte[] read(MemorySegment segment) {
        return segment.toArray(ValueLayout.JAVA_BYTE);
    }

    @Test
    void repeatedReadsOfOneEntryReturnTheSameSegmentWithItsBytes() {
        try (Arena arena = Arena.ofShared()) {
            PackCaptureRing ring = new PackCaptureRing();
            try {
                byte[] bytes = {2, 4, 6, 8, 10, 12};
                MemorySegment src = source(arena, bytes);
                assertEquals(0, append(ring, src.address(), bytes.length));
                MemorySegment first = ring.entrySegment(0);
                MemorySegment second = ring.entrySegment(0);
                assertSame(first, second);
                assertEquals(ring.entryAddress(0), first.address());
                assertEquals(bytes.length, first.byteSize());
                assertArrayEquals(bytes, read(first));
                assertArrayEquals(bytes, ring.copyEntryBytes(0));
            } finally {
                ring.close();
            }
        }
    }

    @Test
    void twoEntriesHaveDistinctCachedSegmentsAtTheirOwnOffsets() {
        try (Arena arena = Arena.ofShared()) {
            PackCaptureRing ring = new PackCaptureRing();
            try {
                byte[] firstBytes = {1, 2, 3, 4};
                byte[] secondBytes = {5, 6, 7, 8, 9, 10};
                MemorySegment firstSrc = source(arena, firstBytes);
                MemorySegment secondSrc = source(arena, secondBytes);
                assertEquals(0, append(ring, firstSrc.address(), firstBytes.length));
                assertEquals(1, append(ring, secondSrc.address(), secondBytes.length));
                MemorySegment first = ring.entrySegment(0);
                MemorySegment second = ring.entrySegment(1);
                assertNotSame(first, second);
                assertEquals(ring.entryAddress(0), first.address());
                assertEquals(ring.entryAddress(1), second.address());
                assertEquals(firstBytes.length, second.address() - first.address());
                assertEquals(firstBytes.length, ring.entryByteLength(0));
                assertEquals(secondBytes.length, ring.entryByteLength(1));
                assertArrayEquals(firstBytes, read(first));
                assertArrayEquals(secondBytes, read(second));
                assertSame(first, ring.entrySegment(0));
                assertSame(second, ring.entrySegment(1));
            } finally {
                ring.close();
            }
        }
    }

    @Test
    void emptyEntriesAndOutOfRangeIndicesShareOneZeroLengthSegment() {
        try (Arena arena = Arena.ofShared()) {
            PackCaptureRing ring = new PackCaptureRing();
            try {
                MemorySegment beforeAnyAppend = ring.entrySegment(0);
                assertEquals(0L, beforeAnyAppend.byteSize());
                MemorySegment oneByte = source(arena, new byte[] {1});
                // A zero length is recorded as empty even with a source address;
                // a null source with a positive length is recorded empty too.
                assertEquals(0, append(ring, oneByte.address(), 0));
                assertEquals(1, append(ring, 0L, 5));
                MemorySegment empty = ring.entrySegment(0);
                assertEquals(0L, empty.byteSize());
                assertSame(empty, beforeAnyAppend);
                assertSame(empty, ring.entrySegment(1));
                assertSame(empty, ring.entrySegment(-1));
                assertSame(empty, ring.entrySegment(2));
                assertEquals(0L, ring.entryAddress(0));
                assertEquals(0, ring.entryByteLength(0));
            } finally {
                ring.close();
            }
        }
    }

    @Test
    void byteCapacityGrowthRebuildsCachedSegmentsOverTheNewAddress() {
        try (Arena arena = Arena.ofShared()) {
            PackCaptureRing ring = new PackCaptureRing();
            try {
                byte[] first = new byte[64];
                for (int i = 0; i < first.length; i++) {
                    first[i] = (byte) (i + 1);
                }
                MemorySegment firstSrc = source(arena, first);
                assertEquals(0, append(ring, firstSrc.address(), first.length));
                MemorySegment beforeGrowth = ring.entrySegment(0);

                byte[] large = new byte[(1 << 20) + 128];
                for (int i = 0; i < large.length; i++) {
                    large[i] = (byte) (i * 3 + 5);
                }
                MemorySegment largeSrc = source(arena, large);
                assertEquals(1, append(ring, largeSrc.address(), large.length));
                assertTrue(ring.byteSize() > (1 << 20));
                assertEquals(first.length + large.length, ring.byteSize());

                MemorySegment firstAfter = ring.entrySegment(0);
                assertNotSame(beforeGrowth, firstAfter);
                assertEquals(ring.entryAddress(0), firstAfter.address());
                assertArrayEquals(first, read(firstAfter));
                MemorySegment grown = ring.entrySegment(1);
                assertNotSame(firstAfter, grown);
                assertEquals(ring.entryAddress(1), grown.address());
                assertArrayEquals(large, read(grown));
                assertSame(grown, ring.entrySegment(1));
            } finally {
                ring.close();
            }
        }
    }

    @Test
    void entryCapacityGrowthPreservesCachedSegmentsAndResetClearsThem() {
        try (Arena arena = Arena.ofShared()) {
            PackCaptureRing ring = new PackCaptureRing();
            try {
                MemorySegment oneByte = source(arena, new byte[] {42});
                int firstIndex = append(ring, oneByte.address(), 1);
                MemorySegment first = ring.entrySegment(firstIndex);
                for (int i = 1; i <= 300; i++) {
                    assertEquals(i, append(ring, oneByte.address(), 1));
                }
                assertSame(first, ring.entrySegment(firstIndex),
                        "entry array growth must keep a still-valid cached segment");
                assertEquals(ring.entryAddress(firstIndex), first.address());
                assertEquals(301, ring.entryCount());

                byte[] rewrittenBytes = {9, 8, 7, 6};
                MemorySegment rewrittenSrc = source(arena, rewrittenBytes);
                ring.reset();
                assertEquals(0, ring.entryCount());
                assertEquals(0, ring.byteSize());
                MemorySegment cleared = ring.entrySegment(firstIndex);
                assertEquals(0L, cleared.byteSize());
                assertNotSame(first, cleared);
                assertSame(cleared, ring.entrySegment(300));

                assertEquals(0, append(ring, rewrittenSrc.address(), rewrittenBytes.length));
                MemorySegment rewritten = ring.entrySegment(0);
                assertNotSame(first, rewritten);
                assertEquals(ring.entryAddress(0), rewritten.address());
                assertEquals(rewrittenBytes.length, rewritten.byteSize());
                assertArrayEquals(rewrittenBytes, read(rewritten));
                assertSame(rewritten, ring.entrySegment(0));
            } finally {
                ring.close();
            }
        }
    }
}
