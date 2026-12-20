/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;
import org.soutalab.facet.core.shader.GlVertexLayout;
import org.soutalab.facet.core.shader.Lane2CaptureLedger;
import org.soutalab.facet.core.shader.PackVertexRepack;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The zero-copy read migration's equivalence contract (audit Step 4 finding
 * 4, lane ffstep4-consumers-1208): the native-span readers the pack windows
 * and the GPU repack now use must answer exactly what the heap payload form
 * answered - the fast hash, the shadow fingerprint's vertex hash, the dedup
 * key's byte equality across both representations, the retention boundary's
 * materialization, and the session view's facts against the materialized
 * payload, for ring-backed and heap-backed inputs alike.
 */
class PackZeroCopyReadMigrationContractTest {

    private static final int FORMAT_ID = 1;

    private static int stride() {
        var layout = GlVertexLayout.layout(FORMAT_ID);
        return layout == null ? 0 : layout.strideBytes();
    }

    private static byte[] randomBytes(Random random, int length) {
        byte[] bytes = new byte[length];
        random.nextBytes(bytes);
        return bytes;
    }

    private static long nativeCopy(byte[] bytes) {
        long address = MemoryUtil.nmemAlloc(Math.max(1, bytes.length));
        if (bytes.length > 0) {
            MemoryUtil.memByteBuffer(address, bytes.length).put(bytes);
        }
        return address;
    }

    private static float[] matrix(float seed) {
        float[] matrix = new float[16];
        for (int i = 0; i < 16; i++) {
            matrix[i] = seed + i;
        }
        return matrix;
    }

    // -- the GPU repack's fast hash ------------------------------------------

    private static int fastHashHeap(byte[] bytes, float[] cc, float[] ct, float[] cl)
            throws Exception {
        Method method = PackGpuVertexRepack.class.getDeclaredMethod("computeFastHash",
                byte[].class, int.class, int.class, int.class, int.class,
                float[].class, float[].class, float[].class, int.class);
        method.setAccessible(true);
        return (int) method.invoke(null, bytes, FORMAT_ID, 7, 17, -1, cc, ct, cl, 99);
    }

    private static int fastHashNative(long address, int length,
                                      float[] cc, float[] ct, float[] cl) throws Exception {
        Method method = PackGpuVertexRepack.class.getDeclaredMethod("computeFastHashNative",
                long.class, int.class, int.class, int.class, int.class, int.class,
                float[].class, float[].class, float[].class, int.class);
        method.setAccessible(true);
        return (int) method.invoke(null, address, length, FORMAT_ID, 7, 17, -1, cc, ct, cl, 99);
    }

    @Test
    void nativeFastHashMatchesTheHeapFormBitForBit() throws Exception {
        Random random = new Random(0x5EEDL);
        float[] cc = {0.25f, 0.5f, 0.75f, 1.0f};
        float[] ct = {0.0f, 0.0f};
        float[] cl = {1.0f, 1.0f};
        int[] lengths = {0, 1, 7, 8, 9, 63, 64, 65, 96, 97, 128, 1000, 4097};
        for (int length : lengths) {
            byte[] bytes = randomBytes(random, length);
            long address = nativeCopy(bytes);
            try {
                assertEquals(fastHashHeap(bytes, cc, ct, cl),
                        fastHashNative(address, length, cc, ct, cl),
                        "fast hash over " + length + " bytes");
            } finally {
                MemoryUtil.nmemFree(address);
            }
        }
        // The constants participate identically in both forms.
        byte[] bytes = randomBytes(random, 256);
        long address = nativeCopy(bytes);
        try {
            assertEquals(fastHashHeap(bytes, null, null, null),
                    fastHashNative(address, bytes.length, null, null, null));
            assertEquals(fastHashHeap(bytes, cc, null, cl),
                    fastHashNative(address, bytes.length, cc, null, cl));
        } finally {
            MemoryUtil.nmemFree(address);
        }
    }

    // -- the shadow fingerprint's vertex hash ---------------------------------

    @Test
    void nativeVertexHashMatchesTheHeapFormBitForBit() {
        Random random = new Random(0xF17L);
        int[] lengths = {0, 1, 3, 4, 5, 63, 64, 65, 100, 1000, 8192};
        for (int length : lengths) {
            byte[] bytes = randomBytes(random, length);
            long address = nativeCopy(bytes);
            try {
                long heap = PackLane2Windows.hashVertexBytes(0x1234L, bytes);
                long span = PackLane2Windows.hashVertexBytesNative(0x1234L, address, length);
                assertEquals(heap, span, "vertex hash over " + length + " bytes");
            } finally {
                MemoryUtil.nmemFree(address);
            }
        }
    }

    // -- the dedup key across representations ---------------------------------

    private static PackGpuVertexRepack.DedupKey heapKey(int fastHash, byte[] bytes) {
        return new PackGpuVertexRepack.DedupKey(fastHash, bytes.length, FORMAT_ID, 7, 17, -1, 99,
                List.of(), null, null, null, bytes);
    }

    private static PackGpuVertexRepack.DedupKey spanKey(int fastHash, long address, int length) {
        return PackGpuVertexRepack.DedupKey.spanKey(fastHash, length, FORMAT_ID, 7, 17, -1, 99,
                List.of(), null, null, null, address);
    }

    @Test
    void dedupKeysAreEqualAcrossRepresentations() {
        Random random = new Random(0xDED0L);
        byte[] bytes = randomBytes(random, 1031);
        long address = nativeCopy(bytes);
        try {
            var heap = heapKey(42, bytes);
            var span = spanKey(42, address, bytes.length);
            assertEquals(heap, span);
            assertEquals(span, heap);
            assertEquals(heap.hashCode(), span.hashCode());

            // A single differing byte breaks equality in both directions.
            MemoryUtil.memPutByte(address + 500, (byte) (bytes[500] ^ 0xFF));
            assertFalse(heap.equals(span));
            assertFalse(span.equals(heap));
            MemoryUtil.memPutByte(address + 500, bytes[500]);
            assertEquals(heap, span);

            // A span key retained across frames materializes its bytes and
            // stays equal to both forms; the retained key owns its array.
            PackGpuVertexRepack.DedupKey retained = span.copyForRetention();
            assertTrue(retained.owned());
            assertArrayEquals(bytes, retained.bytes());
            assertEquals(heap, retained);
            assertEquals(span, retained);
        } finally {
            MemoryUtil.nmemFree(address);
        }
    }

    @Test
    void crossFrameCacheMatchesSpanAndHeapProbesAgainstRetainedKeys() {
        Random random = new Random(0xC4055L);
        byte[] bytes = randomBytes(random, 640);
        long address = nativeCopy(bytes);
        try {
            var cache = new PackGpuVertexRepack.CrossFrameCache();
            var draw = new PackGpuVertexRepack.PreparedDraw(777L, 0L, 16);
            // Generation 1 arrives span-backed; retention must own the bytes.
            cache.commitGeneration(Map.of(spanKey(42, address, bytes.length), draw),
                    128L, 777L, 4096L);
            assertEquals(1, cache.retainedEntries());

            // Generation 2 probes with a heap key over the same bytes: a hit.
            var hit = cache.lookupEntry(heapKey(42, bytes), 777L);
            assertTrue(hit != null && hit.draw() == draw,
                    "a heap probe must find the span-retained entry");

            // And the mirror image: retain heap, probe span.
            var cache2 = new PackGpuVertexRepack.CrossFrameCache();
            cache2.commitGeneration(Map.of(heapKey(42, bytes.clone()), draw),
                    128L, 777L, 4096L);
            var hit2 = cache2.lookupEntry(spanKey(42, address, bytes.length), 777L);
            assertTrue(hit2 != null && hit2.draw() == draw,
                    "a span probe must find the heap-retained entry");
        } finally {
            MemoryUtil.nmemFree(address);
        }
    }

    // -- the session view -------------------------------------------------------

    @Test
    void sessionViewAnswersTheMaterializedPayloadsFactsForRingInputs() {
        PackCaptureRing ring = new PackCaptureRing();
        Lane2CaptureSession session = new Lane2CaptureSession(42L);
        session.armExclusive(ring);
        int vertices = 4;
        int byteLength = vertices * stride();
        long source = MemoryUtil.nmemAlloc(byteLength);
        for (int i = 0; i < byteLength; i++) {
            MemoryUtil.memPutByte(source + i, (byte) (i * 7 + 3));
        }
        try {
            var constants = new PackVertexRepack.DrawConstants(
                    new float[]{0.25f, 0.5f, 0.75f, 1.0f}, new float[]{0.0f, 0.0f},
                    new float[]{1.0f, 1.0f});
            long id = session.captureExclusive(Lane2CaptureLedger.InputKind.ENTITY, false, true,
                    0, false, Lane2CaptureLedger.SkySubStage.NONE,
                    source, byteLength, FORMAT_ID, 7, matrix(100.0f), matrix(200.0f),
                    111L, 222L, 17, -1, constants, true, 1234);
            assertTrue(session.inputRingBacked(id));
            assertTrue(session.inputPresent(id));
            assertEquals(ring.entryAddress(0), session.inputVertexAddress(id),
                    "the view addresses the input's span inside the ring");
            assertEquals(byteLength, session.inputByteLength(id));
            assertEquals(vertices, session.inputVertexCount(id));
            assertEquals(FORMAT_ID, session.inputFormatId(id));
            assertEquals(7, session.inputDrawMode(id));
            assertEquals(17, session.inputEntityId(id));
            assertEquals(1234, session.inputRenderedItemId(id));
            assertEquals(111L, session.inputTextureView(id));
            assertEquals(222L, session.inputTextureSampler(id));
            assertTrue(session.inputPlayer(id));
            assertSame(constants, session.inputConstants(id));
            assertTrue(session.inputModelViewPresent(id));
            assertEquals(112.0f, session.inputModelViewElement(id, 12));
            float[] into = new float[16];
            session.inputModelViewInto(id, into);
            assertArrayEquals(matrix(100.0f), into);
            session.inputProjectionInto(id, into);
            assertArrayEquals(matrix(200.0f), into);

            // The materialized payload the legacy consumers still take agrees.
            Lane2CaptureSession.Payload payload = session.payload(id);
            assertEquals(payload.vertexCount(), session.inputVertexCount(id));
            assertEquals(payload.vertices().length, session.inputByteLength(id));
            byte[] expected = new byte[byteLength];
            for (int i = 0; i < byteLength; i++) {
                expected[i] = (byte) (i * 7 + 3);
            }
            assertArrayEquals(expected, payload.vertices());
            assertTrue(session.inputRingBacked(id),
                    "memoization does not change the input's backing store");
        } finally {
            MemoryUtil.nmemFree(source);
            ring.close();
        }
    }

    @Test
    void sessionViewAnswersThePayloadsFactsForHeapInputs() {
        Lane2CaptureSession session = new Lane2CaptureSession(7L);
        byte[] vertices = new byte[4 * stride()];
        Arrays.fill(vertices, (byte) 9);
        var constants = new PackVertexRepack.DrawConstants(
                new float[]{1.0f, 1.0f, 1.0f, 1.0f}, new float[]{0.0f, 0.0f},
                new float[]{0.0f, 0.0f});
        var payload = new Lane2CaptureSession.Payload(vertices, FORMAT_ID, 7,
                matrix(3.0f), matrix(19.0f), 55L, 66L, 23, -1, constants, true, 77);
        long id = session.capture(Lane2CaptureLedger.InputKind.ENTITY, false, true,
                0, false, Lane2CaptureLedger.SkySubStage.NONE, payload);
        assertFalse(session.inputRingBacked(id));
        assertTrue(session.inputPresent(id));
        assertEquals(0L, session.inputVertexAddress(id),
                "a heap-backed input has no native span");
        assertEquals(vertices.length, session.inputByteLength(id));
        assertEquals(4, session.inputVertexCount(id));
        assertEquals(23, session.inputEntityId(id));
        assertEquals(77, session.inputRenderedItemId(id));
        assertEquals(55L, session.inputTextureView(id));
        assertEquals(66L, session.inputTextureSampler(id));
        assertTrue(session.inputPlayer(id));
        assertSame(constants, session.inputConstants(id));
        assertEquals(15.0f, session.inputModelViewElement(id, 12));
        float[] into = new float[16];
        session.inputModelViewInto(id, into);
        assertArrayEquals(matrix(3.0f), into);

        assertFalse(session.inputPresent(999L));
        assertFalse(session.inputRingBacked(999L));
        assertEquals(0, session.inputByteLength(999L));
    }
}
