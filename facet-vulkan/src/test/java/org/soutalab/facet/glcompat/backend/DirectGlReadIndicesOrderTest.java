package org.soutalab.facet.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.glcompat.IndexSpan;

/**
 * glprobe seat B: every {@code repack_failed} drop in the discriminator leg carried the
 * span {@code range=0+50331649} - {@code 0x3000001}, the byte-swap of the true max index
 * 3. The index bytes in the element shadow are native-order (the shared quad EBO is
 * written with {@code Unsafe.putInt}), but {@code readIndices} read them through a
 * {@code duplicate()} view, and {@code duplicate()} resets the byte order to
 * BIG_ENDIAN on current JDKs - the same quirk {@code DirectGlResourceStore.mapBuffer}
 * already guards against. These tests pin that both read paths (element shadow and
 * client buffer) interpret multi-byte indices in the source buffer's order, through
 * both span consumers: the quad expansion (which streams the values themselves) and
 * the repack (which sizes itself from the span's min/max).
 */
final class DirectGlReadIndicesOrderTest {

    private static final int GL_ARRAY_BUFFER = 0x8892;
    private static final int GL_ELEMENT_ARRAY_BUFFER = 0x8893;
    private static final int GL_STATIC_DRAW = 0x88E4;
    private static final int GL_FLOAT = 0x1406;
    private static final int GL_UNSIGNED_SHORT = 0x1403;
    private static final int GL_UNSIGNED_INT = 0x1405;
    private static final int GL_TRIANGLES = 0x0004;
    private static final int GL_QUADS = 0x0007;
    private static final int GL_VERTEX_SHADER = 0x8B31;
    private static final int GL_FRAGMENT_SHADER = 0x8B30;
    private static final int GL_LINK_STATUS = 0x8B82;

    @Test
    void elementBufferUintQuadIndicesKeepTheirValues() {
        DirectGlExecutorTest.FakeSink sink = new DirectGlExecutorTest.FakeSink();
        DirectGlExecutor executor = executorWithProgram(sink);
        bindSingleAttribQuad(executor);
        int elements = executor.genBuffers();
        executor.bindBuffer(GL_ELEMENT_ARRAY_BUFFER, elements);
        ByteBuffer indices = ByteBuffer.allocateDirect(4 * 4).order(ByteOrder.nativeOrder());
        indices.asIntBuffer().put(new int[] {0, 1, 2, 3});
        executor.bufferData(GL_ELEMENT_ARRAY_BUFFER, indices, GL_STATIC_DRAW);

        executor.drawElements(GL_QUADS, 4, GL_UNSIGNED_INT, 0L);

        assertEquals(0, executor.droppedDraws(), "the quad draw must not drop");
        assertEquals(1, sink.draws.size());
        DirectGlExecutorTest.FakeSink.Draw draw = sink.draws.get(0);
        assertTrue(draw.command().indexed());
        assertEquals(6, draw.command().indexCount());
        // The S-A provoking-vertex rotation (d, a, b), (d, b, c): the values
        // themselves still stream verbatim, in the rotated positions.
        assertStreamedUintIndices(sink, draw.indices(), new int[] {3, 0, 1, 3, 1, 2});
    }

    @Test
    void clientBufferUintQuadIndicesKeepTheirValues() {
        DirectGlExecutorTest.FakeSink sink = new DirectGlExecutorTest.FakeSink();
        DirectGlExecutor executor = executorWithProgram(sink);
        bindSingleAttribQuad(executor);
        ByteBuffer indices = ByteBuffer.allocateDirect(4 * 4).order(ByteOrder.nativeOrder());
        indices.asIntBuffer().put(new int[] {0, 1, 2, 3});

        executor.drawElements(GL_QUADS, 4, GL_UNSIGNED_INT, indices);

        assertEquals(0, executor.droppedDraws(), "the client-index quad draw must not drop");
        assertEquals(1, sink.draws.size());
        DirectGlExecutorTest.FakeSink.Draw draw = sink.draws.get(0);
        assertTrue(draw.command().indexed());
        assertEquals(6, draw.command().indexCount());
        assertStreamedUintIndices(sink, draw.indices(), new int[] {3, 0, 1, 3, 1, 2});
    }

    @Test
    void elementBufferUshortSpanRepacksInsteadOfDropping() {
        DirectGlExecutorTest.FakeSink sink = new DirectGlExecutorTest.FakeSink();
        DirectGlExecutor executor = executorWithProgram(sink);
        int vao = executor.genVertexArrays();
        executor.bindVertexArray(vao);
        int buffer = executor.genBuffers();
        executor.bindBuffer(GL_ARRAY_BUFFER, buffer);
        // Two float attributes in a padded 12-byte stride: the layout is not canonical
        // (effective stride 12 != canonical stride 8), so the draw goes through repack
        // and the repack sizes itself from the index span.
        ByteBuffer vertices = ByteBuffer.allocateDirect(4 * 12).order(ByteOrder.nativeOrder());
        for (int v = 0; v < 4; v++) {
            vertices.putFloat(v * 12, 100f + v);
            vertices.putFloat(v * 12 + 4, 200f + v);
        }
        executor.bufferData(GL_ARRAY_BUFFER, vertices, GL_STATIC_DRAW);
        executor.vertexAttribPointer(0, 1, GL_FLOAT, false, 12, 0);
        executor.enableVertexAttribArray(0);
        executor.vertexAttribPointer(1, 1, GL_FLOAT, false, 12, 4);
        executor.enableVertexAttribArray(1);
        int elements = executor.genBuffers();
        executor.bindBuffer(GL_ELEMENT_ARRAY_BUFFER, elements);
        ByteBuffer indices = ByteBuffer.allocateDirect(6 * 2).order(ByteOrder.nativeOrder());
        indices.asShortBuffer().put(new short[] {0, 1, 3, 1, 2, 3});
        executor.bufferData(GL_ELEMENT_ARRAY_BUFFER, indices, GL_STATIC_DRAW);

        executor.drawElements(GL_TRIANGLES, 6, GL_UNSIGNED_SHORT, 0L);

        assertEquals(0, executor.droppedDraws(),
                "a span read byte-swapped (max 768) makes the repack fail and drops the draw");
        assertEquals(1, sink.draws.size());
        DirectGlExecutorTest.FakeSink.Draw draw = sink.draws.get(0);
        assertEquals(4, draw.vertices().vertexCount(), "the repack covers exactly vertices 0..3");
        assertEquals(8, draw.vertices().strideBytes());
        ByteBuffer packed = sink.bufferBytes.get(draw.vertices().bufferHandle());
        assertEquals(100f, packed.getFloat(0));
        assertEquals(200f, packed.getFloat(4));
        assertEquals(101f, packed.getFloat(8));
        assertEquals(203f, packed.getFloat(28));
        assertEquals(IndexSpan.IndexType.UINT16, draw.indices().indexType());
        ByteBuffer streamed = sink.bufferBytes.get(draw.indices().bufferHandle());
        for (int i = 0; i < 6; i++) {
            assertEquals(new short[] {0, 1, 3, 1, 2, 3}[i], streamed.getShort(i * 2),
                    "streamed index " + i + " keeps its value");
        }
    }

    // -- helpers ----------------------------------------------------------------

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
        ByteBuffer vertices = ByteBuffer.allocateDirect(4 * 2 * 4).order(ByteOrder.nativeOrder());
        vertices.asFloatBuffer().put(new float[] {0f, 0f, 1f, 0f, 1f, 1f, 0f, 1f});
        executor.bufferData(GL_ARRAY_BUFFER, vertices, GL_STATIC_DRAW);
        executor.vertexAttribPointer(0, 2, GL_FLOAT, false, 8, 0);
        executor.enableVertexAttribArray(0);
    }

    private static void assertStreamedUintIndices(DirectGlExecutorTest.FakeSink sink,
                                                  IndexSpan span, int[] expected) {
        assertEquals(IndexSpan.IndexType.UINT32, span.indexType());
        assertEquals(expected.length, span.indexCount());
        ByteBuffer streamed = sink.bufferBytes.get(span.bufferHandle());
        for (int i = 0; i < expected.length; i++) {
            assertEquals(expected[i], streamed.getInt(i * 4), "streamed index " + i);
        }
    }
}
