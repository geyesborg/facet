package org.soutalab.facet.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.ShortBuffer;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

/**
 * The typed-upload byte form's contract (R4-18). {@code bufferOf} used to copy
 * every typed upload into a fresh allocateDirect, and the receiving side copied
 * again into the buffer shadow - two native allocations and two copies per
 * upload. The contract now: a native-order buffer is handed over as a
 * zero-copy view of the caller's memory (every consumer reads it
 * synchronously), and a foreign-order buffer - whose values the old copy
 * silently re-encoded to native order - still takes a value copy, into a
 * reusable scratch. Either way the result covers exactly the source's
 * remaining elements, in native order, and the source's own position is
 * undisturbed.
 */
final class DirectGlBufferOfContractTest {

    private static final int GL_ARRAY_BUFFER = 0x8892;
    private static final int GL_STATIC_DRAW = 0x88E4;
    private static final int GL_DYNAMIC_DRAW = 0x88E8;

    @Test
    void nativeOrderDirectBufferIsAZeroCopyView() {
        IntBuffer source = ByteBuffer.allocateDirect(16).order(ByteOrder.nativeOrder())
                .asIntBuffer();
        source.put(new int[] {10, 20, 30, 40});
        source.position(1);

        ByteBuffer out = DirectGlResourceStore.bufferOf(source);
        assertEquals(1, source.position(), "the caller's position is undisturbed");
        assertEquals(12, out.remaining(), "the view covers exactly the remaining elements");
        assertEquals(20, out.getInt(0));
        assertEquals(40, out.getInt(8));

        source.put(1, 99);
        assertEquals(99, out.getInt(0),
                "the view aliases the caller's memory - no copy was made");
    }

    @Test
    void heapBufferTakesTheScratchCopy() {
        IntBuffer source = IntBuffer.wrap(new int[] {5, 6, 7});
        ByteBuffer out = DirectGlResourceStore.bufferOf(source);
        assertEquals(12, out.remaining());
        assertEquals(5, out.getInt(0));
        assertEquals(7, out.getInt(8));

        source.put(0, 55);
        assertEquals(5, out.getInt(0),
                "a heap typed buffer has no byte view - the result is a copy, not an alias");
    }

    @Test
    void foreignOrderBufferIsReEncodedByValue() {
        Assumptions.assumeTrue(ByteOrder.nativeOrder() == ByteOrder.LITTLE_ENDIAN,
                "the re-encode direction is only observable against a little-endian native");
        ShortBuffer source = ByteBuffer.allocateDirect(4).order(ByteOrder.BIG_ENDIAN)
                .asShortBuffer();
        source.put(new short[] {0x0102, 0x0304});
        source.position(0);

        ByteBuffer out = DirectGlResourceStore.bufferOf(source);
        assertEquals(4, out.remaining());
        assertEquals(0x0102, out.getShort(0), "the value survives, re-encoded to native order");
        assertEquals(0x0304, out.getShort(2));

        source.put(0, (short) 0x7FFF);
        assertEquals(0x0102, out.getShort(0),
                "the foreign-order path copies by value - the result is not a view");
    }

    @Test
    void nullBufferMapsToNull() {
        assertNull(DirectGlResourceStore.bufferOf((IntBuffer) null));
        assertNull(DirectGlResourceStore.bufferOf((ShortBuffer) null));
    }

    @Test
    void typedUploadsLandInTheSinkBuffer() {
        DirectGlExecutorTest.FakeSink sink = new DirectGlExecutorTest.FakeSink();
        DirectGlExecutor executor = new DirectGlExecutor();
        executor.setSink(sink);
        int buffer = executor.genBuffers();
        executor.bindBuffer(GL_ARRAY_BUFFER, buffer);

        FloatBuffer floats = FloatBuffer.wrap(new float[] {1.5f, -2.5f, 3.5f, -4.5f});
        executor.bufferData(GL_ARRAY_BUFFER, floats, GL_STATIC_DRAW);
        assertEquals(1, sink.bufferBytes.size(), "one guest buffer reaches the sink");
        ByteBuffer landed = sink.bufferBytes.values().iterator().next()
                .duplicate().order(ByteOrder.nativeOrder());
        assertEquals(16, landed.capacity());
        float[] expected = {1.5f, -2.5f, 3.5f, -4.5f};
        for (int i = 0; i < 4; i++) {
            assertEquals(expected[i], landed.getFloat(i * 4), 0.0f, "uploaded float " + i);
        }

        IntBuffer ints = IntBuffer.wrap(new int[] {700, 800});
        executor.bufferSubData(GL_ARRAY_BUFFER, 4L, ints);
        assertEquals(700, landed.getInt(4), "the typed sub-data lands at its offset");
        assertEquals(800, landed.getInt(8));
        assertEquals(1.5f, landed.getFloat(0), 0.0f, "the rest of the buffer is untouched");

        executor.bufferData(GL_ARRAY_BUFFER, FloatBuffer.wrap(new float[] {9f}),
                GL_DYNAMIC_DRAW);
        ByteBuffer replaced = sink.bufferBytes.values().iterator().next()
                .duplicate().order(ByteOrder.nativeOrder());
        assertEquals(9f, replaced.getFloat(0), 0.0f,
                "a typed re-upload replaces the content wholesale");
    }
}
