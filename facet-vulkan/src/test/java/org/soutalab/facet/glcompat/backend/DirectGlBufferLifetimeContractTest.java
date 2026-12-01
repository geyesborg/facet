package org.soutalab.facet.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.DoubleBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.ShortBuffer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;
import org.soutalab.facet.glcompat.GLSMBuffers;
import org.soutalab.facet.glcompat.backend.DirectGlExecutorTest.FakeSink;
import org.soutalab.facet.vulkan.BufferStorageRecord;
import org.soutalab.facet.vulkan.NativeGeometryBuffer;

/**
 * The buffer-lifetime bundle A contracts (RENDERING-HUNT-VERIFY-2026-12-01):
 * readbacks that neither crash nor lie (R1-2), and sink copies that are retired
 * when their shadow is replaced instead of leaking (R2-11).
 *
 * <p>R1-2 had three layers. The array forms in {@link GLSMBuffers} read their
 * scratch buffer back without rewinding it, so any executor that advanced the
 * scratch position - the store's old {@code put} form did - left them an empty
 * view and a {@code BufferUnderflowException}. The store's byte form wrote
 * through {@code put} directly, moving the caller's position (GL never does;
 * the internal feedback / quad-conversion readers consume the buffer
 * relatively) and feeding a negative offset into {@code position()} where it
 * threw. And the read bypassed the point-of-need shadow adoption entirely, so
 * a buffer whose bytes lived only in the capture mirror or a native residence
 * read back as the caller's untouched zeroes.
 *
 * <p>R2-11: two seats replaced a record's shadow under a live sink copy -
 * native re-adoption and the sub-data grow - and merely dropped the created
 * flag, leaving the old sink buffer and its map entry alive across every
 * replacement.
 */
class DirectGlBufferLifetimeContractTest {

    private static final int GL_TRIANGLES = 0x0004;
    private static final int GL_ARRAY_BUFFER = 0x8892;
    private static final int GL_FLOAT = 0x1406;
    private static final int GL_STATIC_DRAW = 0x88E4;
    private static final int GL_VERTEX_SHADER = 0x8B31;
    private static final int GL_FRAGMENT_SHADER = 0x8B30;
    private static final int GL_LINK_STATUS = 0x8B82;

    /** An id far outside every counter in play: never gen'd through the store. */
    private static final int MIRROR_ONLY_READBACK = 1_700_201;

    private DirectGlExecutor singleton;
    private FakeSink singletonSink;

    @BeforeEach
    void connectSingleton() {
        singletonSink = new FakeSink();
        singleton = DirectGlExecutor.EXECUTOR;
        singleton.setSink(singletonSink);
    }

    @AfterEach
    void disconnectSingleton() {
        // Same hand-back as the streaming contract tests: the GLSM context and
        // the executor singleton are process-wide in this JVM.
        GLSMBuffers.glBindBuffer(GL_ARRAY_BUFFER, 0);
        singleton.setSink(null);
    }

    private static DirectGlExecutor executorWith(FakeSink sink) {
        DirectGlExecutor executor = new DirectGlExecutor();
        executor.setSink(sink);
        return executor;
    }

    private static ByteBuffer floats(float... values) {
        ByteBuffer bytes = ByteBuffer.allocateDirect(values.length * 4).order(ByteOrder.nativeOrder());
        bytes.asFloatBuffer().put(values);
        bytes.position(0);
        return bytes;
    }

    private static ByteBuffer ints(int... values) {
        ByteBuffer bytes = ByteBuffer.allocateDirect(values.length * 4).order(ByteOrder.nativeOrder());
        bytes.asIntBuffer().put(values);
        bytes.position(0);
        return bytes;
    }

    private static ByteBuffer sentinel(int size) {
        ByteBuffer bytes = ByteBuffer.allocateDirect(size).order(ByteOrder.nativeOrder());
        for (int i = 0; i < size; i++) {
            bytes.put(i, (byte) 0x7F);
        }
        return bytes;
    }

    private static void assertSentinelIntact(ByteBuffer bytes) {
        for (int i = 0; i < bytes.capacity(); i++) {
            assertEquals((byte) 0x7F, bytes.get(i), "byte " + i + " must be untouched");
        }
    }

    // -- R1-2: readbacks ------------------------------------------------------

    @Test
    void readbackPreservesTheCallerBufferPosition() {
        DirectGlExecutor executor = executorWith(new FakeSink());
        int buffer = executor.genBuffers();
        executor.bindBuffer(GL_ARRAY_BUFFER, buffer);
        executor.bufferData(GL_ARRAY_BUFFER, floats(1f, 2f, 3f, 4f), GL_STATIC_DRAW);

        ByteBuffer out = ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder());
        out.position(4);
        executor.getBufferSubData(GL_ARRAY_BUFFER, 0, out);
        assertEquals(4, out.position(),
                "glGetBufferSubData fills from the caller's position without moving it");
        assertEquals(1f, out.getFloat(4), "the bytes land at the caller's position");
        assertEquals(4f, out.getFloat(16));
        assertEquals(0, out.get(0), "nothing lands before the caller's position");
    }

    @Test
    void readbackWithNegativeOffsetWritesNothingAndDoesNotThrow() {
        DirectGlExecutor executor = executorWith(new FakeSink());
        int buffer = executor.genBuffers();
        executor.bindBuffer(GL_ARRAY_BUFFER, buffer);
        executor.bufferData(GL_ARRAY_BUFFER, floats(1f, 2f, 3f, 4f), GL_STATIC_DRAW);

        ByteBuffer out = sentinel(16);
        assertDoesNotThrow(() -> executor.getBufferSubData(GL_ARRAY_BUFFER, -4, out),
                "a negative offset is a GL error, not an exception");
        assertSentinelIntact(out);
        assertEquals(0, out.position());
    }

    @Test
    void readbackAtOrPastTheEndWritesNothing() {
        DirectGlExecutor executor = executorWith(new FakeSink());
        int buffer = executor.genBuffers();
        executor.bindBuffer(GL_ARRAY_BUFFER, buffer);
        executor.bufferData(GL_ARRAY_BUFFER, floats(1f, 2f, 3f, 4f), GL_STATIC_DRAW);

        ByteBuffer atEnd = sentinel(16);
        assertDoesNotThrow(() -> executor.getBufferSubData(GL_ARRAY_BUFFER, 16, atEnd));
        assertSentinelIntact(atEnd);
        ByteBuffer pastEnd = sentinel(16);
        assertDoesNotThrow(() -> executor.getBufferSubData(GL_ARRAY_BUFFER, 64, pastEnd));
        assertSentinelIntact(pastEnd);
    }

    @Test
    void typedReadbacksReturnTheUploadedValues() {
        DirectGlExecutor executor = executorWith(new FakeSink());

        int intBuffer = executor.genBuffers();
        executor.bindBuffer(GL_ARRAY_BUFFER, intBuffer);
        executor.bufferData(GL_ARRAY_BUFFER, ints(10, 20, 30, 40), GL_STATIC_DRAW);
        IntBuffer intsOut = ByteBuffer.allocateDirect(12).order(ByteOrder.nativeOrder()).asIntBuffer();
        executor.getBufferSubData(GL_ARRAY_BUFFER, 4, intsOut);
        assertEquals(20, intsOut.get(0));
        assertEquals(40, intsOut.get(2));

        int floatBuffer = executor.genBuffers();
        executor.bindBuffer(GL_ARRAY_BUFFER, floatBuffer);
        executor.bufferData(GL_ARRAY_BUFFER, floats(1.5f, 2.5f), GL_STATIC_DRAW);
        FloatBuffer floatsOut = ByteBuffer.allocateDirect(8).order(ByteOrder.nativeOrder()).asFloatBuffer();
        executor.getBufferSubData(GL_ARRAY_BUFFER, 0, floatsOut);
        assertEquals(1.5f, floatsOut.get(0));
        assertEquals(2.5f, floatsOut.get(1));

        int shortBuffer = executor.genBuffers();
        executor.bindBuffer(GL_ARRAY_BUFFER, shortBuffer);
        ByteBuffer shortBytes = ByteBuffer.allocateDirect(6).order(ByteOrder.nativeOrder());
        shortBytes.asShortBuffer().put(new short[] {7, 8, 9});
        shortBytes.position(0);
        executor.bufferData(GL_ARRAY_BUFFER, shortBytes, GL_STATIC_DRAW);
        ShortBuffer shortsOut = ByteBuffer.allocateDirect(6).order(ByteOrder.nativeOrder()).asShortBuffer();
        executor.getBufferSubData(GL_ARRAY_BUFFER, 0, shortsOut);
        assertEquals(7, shortsOut.get(0));
        assertEquals(9, shortsOut.get(2));

        int doubleBuffer = executor.genBuffers();
        executor.bindBuffer(GL_ARRAY_BUFFER, doubleBuffer);
        ByteBuffer doubleBytes = ByteBuffer.allocateDirect(8).order(ByteOrder.nativeOrder());
        doubleBytes.asDoubleBuffer().put(3.25);
        doubleBytes.position(0);
        executor.bufferData(GL_ARRAY_BUFFER, doubleBytes, GL_STATIC_DRAW);
        DoubleBuffer doublesOut = ByteBuffer.allocateDirect(8).order(ByteOrder.nativeOrder()).asDoubleBuffer();
        executor.getBufferSubData(GL_ARRAY_BUFFER, 0, doublesOut);
        assertEquals(3.25, doublesOut.get(0));
    }

    @Test
    void mirrorOnlyBufferReadsBackItsBytes() {
        DirectGlExecutor executor = new DirectGlExecutor();
        ByteBuffer bytes = floats(5f, 6f, 7f, 8f);
        BufferStorageRecord.current().bufferDataFor(MIRROR_ONLY_READBACK, bytes.remaining(),
                MemoryUtil.memAddress(bytes));
        executor.bindBuffer(GL_ARRAY_BUFFER, MIRROR_ONLY_READBACK);

        ByteBuffer out = ByteBuffer.allocateDirect(16).order(ByteOrder.nativeOrder());
        executor.getBufferSubData(GL_ARRAY_BUFFER, 4, out);
        assertEquals(6f, out.getFloat(0),
                "a buffer whose bytes live only in the capture mirror reads back adopted, not zeroed");
        assertEquals(8f, out.getFloat(8));
    }

    @Test
    void nativeOnlyBufferReadsBackItsBytes() {
        DirectGlExecutor executor = new DirectGlExecutor();
        NativeGeometryBuffer nativeBuffer = new NativeGeometryBuffer();
        try {
            nativeBuffer.upload(floats(5f, 6f, 7f, 8f), 8, 0);
            executor.bindBuffer(GL_ARRAY_BUFFER, nativeBuffer.id());

            ByteBuffer out = ByteBuffer.allocateDirect(16).order(ByteOrder.nativeOrder());
            executor.getBufferSubData(GL_ARRAY_BUFFER, 4, out);
            assertEquals(6f, out.getFloat(0),
                    "a buffer whose bytes live only in a native residence reads back adopted, not zeroed");
            assertEquals(8f, out.getFloat(8));
        } finally {
            nativeBuffer.close();
        }
    }

    @Test
    void arrayReadbacksReturnTheUploadedValues() {
        int buffer = singleton.genBuffers();
        singleton.bindBuffer(GL_ARRAY_BUFFER, buffer);
        singleton.bufferData(GL_ARRAY_BUFFER, ints(10, 20, 30, 40), GL_STATIC_DRAW);
        int[] intsOut = new int[4];
        GLSMBuffers.glGetBufferSubData(GL_ARRAY_BUFFER, 0, intsOut);
        assertArrayEquals(new int[] {10, 20, 30, 40}, intsOut,
                "the int[] form reads the uploaded values instead of throwing BufferUnderflowException");

        int floatBuffer = singleton.genBuffers();
        singleton.bindBuffer(GL_ARRAY_BUFFER, floatBuffer);
        singleton.bufferData(GL_ARRAY_BUFFER, floats(1.5f, 2.5f, 3.5f), GL_STATIC_DRAW);
        float[] floatsOut = new float[3];
        GLSMBuffers.glGetBufferSubData(GL_ARRAY_BUFFER, 0, floatsOut);
        assertArrayEquals(new float[] {1.5f, 2.5f, 3.5f}, floatsOut);

        int shortBuffer = singleton.genBuffers();
        singleton.bindBuffer(GL_ARRAY_BUFFER, shortBuffer);
        ByteBuffer shortBytes = ByteBuffer.allocateDirect(6).order(ByteOrder.nativeOrder());
        shortBytes.asShortBuffer().put(new short[] {7, 8, 9});
        shortBytes.position(0);
        singleton.bufferData(GL_ARRAY_BUFFER, shortBytes, GL_STATIC_DRAW);
        short[] shortsOut = new short[3];
        GLSMBuffers.glGetBufferSubData(GL_ARRAY_BUFFER, 0, shortsOut);
        assertArrayEquals(new short[] {7, 8, 9}, shortsOut);
    }

    // -- R2-11: sink copies are retired on shadow replacement ------------------

    @Test
    void subDataGrowRetiresThePreviousSinkBuffer() {
        FakeSink sink = new FakeSink();
        DirectGlExecutor executor = executorWith(sink);
        int buffer = executor.genBuffers();
        executor.bindBuffer(GL_ARRAY_BUFFER, buffer);
        executor.bufferData(GL_ARRAY_BUFFER, floats(1f, 2f, 3f, 4f), GL_STATIC_DRAW);
        assertEquals(1, sink.bufferBytes.size());
        long firstSinkId = sink.bufferBytes.keySet().iterator().next();

        executor.bufferSubData(GL_ARRAY_BUFFER, 16, floats(5f, 6f, 7f, 8f));
        assertEquals(1, sink.bufferBytes.size(),
                "the grow retires the previous sink buffer instead of leaking it beside the new one");
        long grownId = sink.bufferBytes.keySet().iterator().next();
        assertNotEquals(firstSinkId, grownId);
        ByteBuffer grown = sink.bufferBytes.get(grownId);
        assertEquals(32, grown.capacity());
        assertEquals(1f, grown.getFloat(0), "the grown buffer keeps the original bytes");
        assertEquals(8f, grown.getFloat(28), "and the appended ones");
    }

    /** Links the GTCEu-bloom-shaped program the executor tests use. */
    private static int linkBloomProgram(DirectGlExecutor executor) {
        int program = executor.createProgram();
        int vs = executor.createShader(GL_VERTEX_SHADER);
        executor.shaderSource(vs, """
                #version 120
                attribute vec2 position;
                void main() { gl_Position = vec4(position, 0.0, 1.0); }
                """);
        executor.attachShader(program, vs);
        int fs = executor.createShader(GL_FRAGMENT_SHADER);
        executor.shaderSource(fs, """
                #version 120
                uniform sampler2D tex;
                void main() { gl_FragColor = texture2D(tex, vec2(0.5)); }
                """);
        executor.attachShader(program, fs);
        executor.linkProgram(program);
        return program;
    }

    private static ByteBuffer vertices(int count, float base) {
        ByteBuffer vertices = ByteBuffer.allocateDirect(count * 2 * 4).order(ByteOrder.nativeOrder());
        float[] values = new float[count * 2];
        for (int i = 0; i < values.length; i++) {
            values[i] = (i % 2 == 0 ? -1f : 1f) * (base + 1f + i);
        }
        vertices.asFloatBuffer().put(values);
        vertices.position(0);
        return vertices;
    }

    @Test
    void nativeReAdoptionRetiresThePreviousSinkBuffer() {
        FakeSink sink = new FakeSink();
        DirectGlExecutor executor = executorWith(sink);
        int program = linkBloomProgram(executor);
        Assumptions.assumeTrue(executor.getProgrami(program, GL_LINK_STATUS) == 1,
                "shader compiler unavailable or translator refused in this JVM");
        executor.useProgram(program);

        NativeGeometryBuffer nativeBuffer = new NativeGeometryBuffer();
        try {
            nativeBuffer.upload(vertices(3, 0f), 8, 0);
            int vao = executor.genVertexArrays();
            executor.bindVertexArray(vao);
            executor.bindBuffer(GL_ARRAY_BUFFER, nativeBuffer.id());
            executor.vertexAttribPointer(0, 2, GL_FLOAT, false, 8, 0);
            executor.enableVertexAttribArray(0);

            executor.drawArrays(GL_TRIANGLES, 0, 3);
            assertEquals(1, sink.draws.size(), "the first generation presents");
            long firstSpan = sink.draws.get(0).vertices().bufferHandle();
            assertTrue(sink.bufferBytes.containsKey(firstSpan),
                    "the gate synced the adopted shadow into a sink buffer");

            nativeBuffer.upload(vertices(3, 40f), 8, 0);
            executor.drawArrays(GL_TRIANGLES, 0, 3);
            assertEquals(2, sink.draws.size(), "the replacement generation presents");
            long secondSpan = sink.draws.get(1).vertices().bufferHandle();
            assertNotEquals(firstSpan, secondSpan, "re-adoption synced a fresh sink buffer");
            assertFalse(sink.bufferBytes.containsKey(firstSpan),
                    "re-adoption retired the previous generation's sink buffer instead of leaking it");
            assertTrue(sink.bufferBytes.containsKey(secondSpan));
        } finally {
            nativeBuffer.close();
        }
    }
}
