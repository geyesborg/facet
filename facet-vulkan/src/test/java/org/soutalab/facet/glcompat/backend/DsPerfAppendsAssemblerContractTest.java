package org.soutalab.facet.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.glcompat.IndexSpan;

/**
 * DS-perf appends P-11 / P-12: the resolved-attribute resolution is cached per VAO
 * state version, and the decoded-index array is a reused scratch whose consumers
 * take an explicit length. The pins are behavioral: a state mutation between draws
 * must be visible to the next draw (the cache invalidates), and a shorter indexed
 * draw after a longer one must stream exactly its own indices (no stale scratch
 * slots leak into the stream or the span).
 */
final class DsPerfAppendsAssemblerContractTest {

    private static final int GL_ARRAY_BUFFER = 0x8892;
    private static final int GL_ELEMENT_ARRAY_BUFFER = 0x8893;
    private static final int GL_STATIC_DRAW = 0x88E4;
    private static final int GL_FLOAT = 0x1406;
    private static final int GL_UNSIGNED_INT = 0x1405;
    private static final int GL_TRIANGLES = 0x0004;
    private static final int GL_QUADS = 0x0007;
    private static final int GL_VERTEX_SHADER = 0x8B31;
    private static final int GL_FRAGMENT_SHADER = 0x8B30;
    private static final int GL_LINK_STATUS = 0x8B82;

    @Test
    void shorterIndexedDrawAfterLongerStreamsOnlyItsOwnIndices() {
        DirectGlExecutorTest.FakeSink sink = new DirectGlExecutorTest.FakeSink();
        DirectGlExecutor executor = executorWithProgram(sink);
        bindSingleAttribQuad(executor);

        ByteBuffer first = ByteBuffer.allocateDirect(4 * 4).order(ByteOrder.nativeOrder());
        first.asIntBuffer().put(new int[] {0, 1, 2, 3});
        executor.drawElements(GL_QUADS, 4, GL_UNSIGNED_INT, first);
        assertEquals(1, sink.draws.size());
        // The S-A provoking-vertex rotation (d, a, b), (d, b, c) of the quad (0, 1, 2, 3).
        assertStreamedUintIndices(sink, sink.draws.get(0).indices(), new int[] {3, 0, 1, 3, 1, 2});

        ByteBuffer second = ByteBuffer.allocateDirect(3 * 4).order(ByteOrder.nativeOrder());
        second.asIntBuffer().put(new int[] {3, 2, 1});
        executor.drawElements(GL_TRIANGLES, 3, GL_UNSIGNED_INT, second);
        assertEquals(0, executor.droppedDraws(), "the shorter draw must not drop");
        assertEquals(2, sink.draws.size());
        assertStreamedUintIndices(sink, sink.draws.get(1).indices(), new int[] {3, 2, 1});
    }

    @Test
    void attribRepointBetweenDrawsIsVisibleToTheNextDraw() {
        DirectGlExecutorTest.FakeSink sink = new DirectGlExecutorTest.FakeSink();
        DirectGlExecutor executor = executorWithProgram(sink);
        int vao = executor.genVertexArrays();
        executor.bindVertexArray(vao);
        int bufferA = executor.genBuffers();
        executor.bindBuffer(GL_ARRAY_BUFFER, bufferA);
        executor.bufferData(GL_ARRAY_BUFFER, quadVertices(0f), GL_STATIC_DRAW);
        executor.vertexAttribPointer(0, 2, GL_FLOAT, false, 8, 0);
        executor.enableVertexAttribArray(0);
        int elements = executor.genBuffers();
        executor.bindBuffer(GL_ELEMENT_ARRAY_BUFFER, elements);
        ByteBuffer indices = ByteBuffer.allocateDirect(4 * 4).order(ByteOrder.nativeOrder());
        indices.asIntBuffer().put(new int[] {0, 1, 2, 3});
        executor.bufferData(GL_ELEMENT_ARRAY_BUFFER, indices, GL_STATIC_DRAW);

        executor.drawElements(GL_QUADS, 4, GL_UNSIGNED_INT, 0L);
        assertEquals(1, sink.draws.size());
        long firstHandle = sink.draws.get(0).vertices().bufferHandle();

        // Repoint the same attribute at a second buffer: the next draw must read
        // from it, not from the cached resolution of the first draw.
        int bufferB = executor.genBuffers();
        executor.bindBuffer(GL_ARRAY_BUFFER, bufferB);
        executor.bufferData(GL_ARRAY_BUFFER, quadVertices(10f), GL_STATIC_DRAW);
        executor.vertexAttribPointer(0, 2, GL_FLOAT, false, 8, 0);

        executor.drawElements(GL_QUADS, 4, GL_UNSIGNED_INT, 0L);
        assertEquals(0, executor.droppedDraws());
        assertEquals(2, sink.draws.size());
        long secondHandle = sink.draws.get(1).vertices().bufferHandle();
        org.junit.jupiter.api.Assertions.assertNotEquals(firstHandle, secondHandle,
                "the repointed attribute must resolve against the new buffer");
        ByteBuffer packed = sink.bufferBytes.get(secondHandle);
        assertEquals(10f, packed.getFloat(0), "the second draw's vertices come from buffer B");
    }

    // -- helpers ----------------------------------------------------------------

    private static ByteBuffer quadVertices(float base) {
        ByteBuffer vertices = ByteBuffer.allocateDirect(4 * 2 * 4).order(ByteOrder.nativeOrder());
        vertices.asFloatBuffer().put(new float[] {base, base, base + 1f, base, base + 1f, base + 1f, base, base + 1f});
        return vertices;
    }

    private static DirectGlExecutor executorWithProgram(DirectGlExecutorTest.FakeSink sink) {
        DirectGlExecutor executor = new DirectGlExecutor();
        executor.setSink(sink);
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
        Assumptions.assumeTrue(executor.getProgrami(program, GL_LINK_STATUS) == 1,
                "shader compiler unavailable or translator refused in this JVM");
        executor.useProgram(program);
        return executor;
    }

    /** One canonical quad: a single vec2 attribute, four vertices, stride 8. */
    private static void bindSingleAttribQuad(DirectGlExecutor executor) {
        int vao = executor.genVertexArrays();
        executor.bindVertexArray(vao);
        int buffer = executor.genBuffers();
        executor.bindBuffer(GL_ARRAY_BUFFER, buffer);
        executor.bufferData(GL_ARRAY_BUFFER, quadVertices(0f), GL_STATIC_DRAW);
        executor.vertexAttribPointer(0, 2, GL_FLOAT, false, 8, 0);
        executor.enableVertexAttribArray(0);
    }

    private static void assertStreamedUintIndices(DirectGlExecutorTest.FakeSink sink,
                                                  IndexSpan span, int[] expected) {
        assertEquals(IndexSpan.IndexType.UINT32, span.indexType());
        assertEquals(expected.length, span.indexCount());
        ByteBuffer streamed = sink.bufferBytes.get(span.bufferHandle());
        // The span rides the stream ring (main's sink-swap contract), so the read
        // starts at the span's own offset; the pin is that the span carries exactly
        // this draw's indices - no stale scratch slots inside it.
        for (int i = 0; i < expected.length; i++) {
            assertEquals(expected[i], streamed.getInt((int) span.offsetBytes() + i * 4),
                    "streamed index " + i);
        }
    }
}
