package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract for the arena-free DedupKey equality path (#1822, alloc5).
 *
 * The behavioural tests execute the production {@code DedupKey.equals} code
 * path over heap-backed and span-backed keys. The final test is a
 * source-shape pin: the banned identifier itself is the contract here,
 * because an {@code Arena.ofAuto()} allocation on the equality path is
 * invisible to behavioural tests — the shape of the code (no arena, no
 * segment materialization on this path) is what guarantees the per-draw
 * allocation is gone.
 */
class DedupKeyArenaFreeEqualityContractTest {

    private static final int FORMAT_ID = 3;

    private static PackGpuVertexRepack.DedupKey heapKey(int fastHash, byte[] bytes) {
        return new PackGpuVertexRepack.DedupKey(fastHash, bytes.length, FORMAT_ID, 7, 17, -1, 99,
                List.of(), null, null, null, bytes);
    }

    private static PackGpuVertexRepack.DedupKey spanKey(int fastHash, long address, int length) {
        return PackGpuVertexRepack.DedupKey.spanKey(fastHash, length, FORMAT_ID, 7, 17, -1, 99,
                List.of(), null, null, null, address);
    }

    private static long nativeCopy(byte[] bytes) {
        long address = MemoryUtil.nmemAlloc(Math.max(1, bytes.length));
        MemoryUtil.memByteBuffer(address, bytes.length).put(bytes);
        return address;
    }

    @Test
    void spanSpanAndSpanHeapEqualityIsByteExactAtTheEdges() {
        Random random = new Random(0xA110C5L);
        byte[] bytes = new byte[517];
        random.nextBytes(bytes);
        long a = nativeCopy(bytes);
        long b = nativeCopy(bytes);
        try {
            var spanA = spanKey(9, a, bytes.length);
            var spanB = spanKey(9, b, bytes.length);
            var heap = heapKey(9, bytes);
            assertEquals(spanA, spanB);
            assertEquals(spanB, spanA);
            assertEquals(spanA, heap);
            assertEquals(heap, spanA);

            // First and last bytes both participate in the comparison.
            MemoryUtil.memPutByte(b, (byte) (bytes[0] ^ 0xFF));
            assertFalse(spanA.equals(spanB));
            MemoryUtil.memPutByte(b, bytes[0]);
            MemoryUtil.memPutByte(b + bytes.length - 1, (byte) (bytes[bytes.length - 1] ^ 0xFF));
            assertFalse(spanA.equals(spanB));
            assertFalse(heap.equals(spanB));
            MemoryUtil.memPutByte(b + bytes.length - 1, bytes[bytes.length - 1]);
            assertEquals(spanA, spanB);
        } finally {
            MemoryUtil.nmemFree(a);
            MemoryUtil.nmemFree(b);
        }
    }

    @Test
    void wordWiseSpanEqualityIsByteExactAtEveryLengthAndAlignment() {
        // The word loop plus sub-word tail must agree with byte equality at
        // every length around the 8-byte boundary, from an unaligned span
        // address (capture ring entries start at any offset), and a flipped
        // byte in the first word, a middle word and the tail must each break
        // equality in both directions.
        Random random = new Random(0x1822_46L);
        int[] lengths = {1, 7, 8, 9, 15, 16, 17, 31, 32, 33, 63, 64, 65, 127, 128, 129, 1024};
        for (int length : lengths) {
            byte[] bytes = new byte[length];
            random.nextBytes(bytes);
            long base = MemoryUtil.nmemAlloc(length + 7L);
            long address = base + 3;
            try {
                MemoryUtil.memByteBuffer(address, length).put(bytes);
                var span = spanKey(11, address, length);
                var heap = heapKey(11, bytes);
                assertEquals(span, heap, "length " + length);
                assertEquals(heap, span, "length " + length);
                int[] flips = {0, length / 2, length - 1};
                for (int flip : flips) {
                    MemoryUtil.memPutByte(address + flip, (byte) (bytes[flip] ^ 0xFF));
                    assertFalse(span.equals(heap), "length " + length + " flip " + flip);
                    assertFalse(heap.equals(span), "length " + length + " flip " + flip);
                    MemoryUtil.memPutByte(address + flip, bytes[flip]);
                }
                assertEquals(span, heap, "length " + length + " restored");
            } finally {
                MemoryUtil.nmemFree(base);
            }
        }
    }

    @Test
    void zeroLengthAndUnbackedKeysKeepTheirPreviousSemantics() {
        var emptyHeap = heapKey(5, new byte[0]);
        var emptySpan = spanKey(5, 0L, 0);
        assertEquals(emptyHeap, emptySpan);
        assertEquals(emptySpan, emptyHeap);

        // A positive-length key with no backing store was unequal to
        // everything before (its segment view was null) and stays unequal.
        var unbacked = spanKey(5, 0L, 4);
        var backed = heapKey(5, new byte[4]);
        assertFalse(unbacked.equals(backed));
        assertFalse(backed.equals(unbacked));
        assertTrue(unbacked.equals(unbacked));
    }

    @Test
    void equalityPathAllocatesNoArena() throws IOException {
        String source = readRepoFile(
                "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackGpuVertexRepack.java");
        assertFalse(source.contains("Arena.ofAuto"),
                "DedupKey equality must not allocate an Arena per comparison");
        assertFalse(source.contains("byteSegment()"),
                "DedupKey equality must not materialize MemorySegments per comparison");
    }

    private static String readRepoFile(String repoRelative) throws IOException {
        Path cwd = Paths.get("").toAbsolutePath();
        for (Path base = cwd; base != null; base = base.getParent()) {
            Path candidate = base.resolve(repoRelative);
            if (Files.exists(candidate)) {
                return Files.readString(candidate);
            }
        }
        throw new IllegalStateException("cannot locate " + repoRelative + " from " + cwd);
    }
}
