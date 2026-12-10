package org.soutalab.facet.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.glcompat.IndexSpan;

/**
 * The provoking-vertex contract behind R-287 S-A (design: NEON-R287-DIRECTION
 * 2026-12-02 section 5). FP2 emits {@code GL_QUADS} whose {@code flat} attributes
 * ({@code color}, {@code base_pos}, {@code state}) are written for the quad's
 * fourth vertex under GL's default {@code GL_LAST_VERTEX_CONVENTION}: in GL the
 * fourth vertex provides the flat values for the whole quad. The converter used
 * to expand a quad {@code (a, b, c, d)} as {@code (a, b, c), (a, c, d)}; the sink
 * sets no provoking-vertex state, so Vulkan's default FIRST convention made
 * {@code a} - the wrong vertex, one cell off - the provoking vertex of both
 * triangles.
 * <p>
 * The pinned shape: the expansion is {@code (d, a, b), (d, b, c)}, so the first
 * index of each emitted triangle is {@code d} and both triangles take their flat
 * attributes from the same vertex GL would use. The rotation keeps the original
 * CCW winding (asserted below from the actual vertex positions, against the
 * signed areas of the GL reference triangles {@code (a, b, c)} and
 * {@code (a, c, d)}).
 * <p>
 * This pin holds only while the sink stays on FIRST: switching the sink to
 * LAST via {@code VK_EXT_provoking_vertex} requires unwinding this rotation
 * together with {@code QuadConverter}'s (see the {@code quadIndices} javadoc
 * in {@code DirectGlDrawAssembler}).
 */
final class DirectGlQuadProvokingVertexContractTest {

    private static final int GL_ARRAY_BUFFER = 0x8892;
    private static final int GL_ELEMENT_ARRAY_BUFFER = 0x8893;
    private static final int GL_STATIC_DRAW = 0x88E4;
    private static final int GL_FLOAT = 0x1406;
    private static final int GL_UNSIGNED_INT = 0x1405;
    private static final int GL_QUADS = 0x0007;
    private static final int GL_VERTEX_SHADER = 0x8B31;
    private static final int GL_FRAGMENT_SHADER = 0x8B30;
    private static final int GL_LINK_STATUS = 0x8B82;

    /** Two CCW quads side by side: quad 0 = vertices 0..3, quad 1 = vertices 4..7. */
    private static final float[] POSITIONS = {
            0f, 0f, 1f, 0f, 1f, 1f, 0f, 1f,
            2f, 0f, 3f, 0f, 3f, 1f, 2f, 1f,
    };

    private static final int[] TWO_QUAD_ROTATION = {3, 0, 1, 3, 1, 2, 7, 4, 5, 7, 5, 6};

    @Test
    void elementBufferQuadExpansionLeadsBothTrianglesWithTheFourthVertex() {
        DirectGlExecutorTest.FakeSink sink = new DirectGlExecutorTest.FakeSink();
        DirectGlExecutor executor = executorWithProgram(sink);
        bindQuadVertices(executor, 8);
        int elements = executor.genBuffers();
        executor.bindBuffer(GL_ELEMENT_ARRAY_BUFFER, elements);
        ByteBuffer indices = ByteBuffer.allocateDirect(8 * 4).order(ByteOrder.nativeOrder());
        indices.asIntBuffer().put(new int[] {0, 1, 2, 3, 4, 5, 6, 7});
        executor.bufferData(GL_ELEMENT_ARRAY_BUFFER, indices, GL_STATIC_DRAW);

        executor.drawElements(GL_QUADS, 8, GL_UNSIGNED_INT, 0L);

        assertEquals(0, executor.droppedDraws(), "the quad draw must not drop");
        assertEquals(1, sink.draws.size());
        DirectGlExecutorTest.FakeSink.Draw draw = sink.draws.get(0);
        assertTrue(draw.command().indexed());
        assertEquals(12, draw.command().indexCount());
        int[] streamed = readStreamedUintIndices(sink, draw.indices());
        assertEquals(TWO_QUAD_ROTATION.length, streamed.length);
        for (int i = 0; i < TWO_QUAD_ROTATION.length; i++) {
            assertEquals(TWO_QUAD_ROTATION[i], streamed[i], "streamed index " + i);
        }
        assertProvokingAndWinding(streamed);
    }

    @Test
    void permutedQuadIndicesRotateAroundTheirOwnFourthVertex() {
        DirectGlExecutorTest.FakeSink sink = new DirectGlExecutorTest.FakeSink();
        DirectGlExecutor executor = executorWithProgram(sink);
        bindQuadVertices(executor, 4);
        int elements = executor.genBuffers();
        executor.bindBuffer(GL_ELEMENT_ARRAY_BUFFER, elements);
        ByteBuffer indices = ByteBuffer.allocateDirect(4 * 4).order(ByteOrder.nativeOrder());
        indices.asIntBuffer().put(new int[] {2, 3, 0, 1});
        executor.bufferData(GL_ELEMENT_ARRAY_BUFFER, indices, GL_STATIC_DRAW);

        executor.drawElements(GL_QUADS, 4, GL_UNSIGNED_INT, 0L);

        assertEquals(0, executor.droppedDraws(), "the quad draw must not drop");
        assertEquals(1, sink.draws.size());
        int[] streamed = readStreamedUintIndices(sink, sink.draws.get(0).indices());
        // (a, b, c, d) = (2, 3, 0, 1) expands to (d, a, b), (d, b, c) = (1, 2, 3), (1, 3, 0):
        // the lead follows the quad's own fourth index value, not a fixed position.
        int[] expected = {1, 2, 3, 1, 3, 0};
        assertEquals(expected.length, streamed.length);
        for (int i = 0; i < expected.length; i++) {
            assertEquals(expected[i], streamed[i], "streamed index " + i);
        }
    }

    @Test
    void sequentialQuadExpansionLeadsBothTrianglesWithTheFourthVertex() {
        DirectGlExecutorTest.FakeSink sink = new DirectGlExecutorTest.FakeSink();
        DirectGlExecutor executor = executorWithProgram(sink);
        bindQuadVertices(executor, 8);

        executor.drawArrays(GL_QUADS, 0, 8);

        assertEquals(0, executor.droppedDraws(), "the quad draw must not drop");
        assertEquals(1, sink.draws.size());
        DirectGlExecutorTest.FakeSink.Draw draw = sink.draws.get(0);
        assertTrue(draw.command().indexed());
        assertEquals(12, draw.command().indexCount());
        int[] streamed = readStreamedUintIndices(sink, draw.indices());
        assertEquals(TWO_QUAD_ROTATION.length, streamed.length);
        for (int i = 0; i < TWO_QUAD_ROTATION.length; i++) {
            assertEquals(TWO_QUAD_ROTATION[i], streamed[i], "streamed index " + i);
        }
        assertProvokingAndWinding(streamed);
    }

    /**
     * q-1193 consumption: glProvokingVertex(GL_FIRST_VERTEX_CONVENTION) must
     * move the quad flat supply to the first vertex - the expansion becomes
     * the natural (a, b, c), (a, c, d) - and returning to LAST restores the
     * d-lead rotation. An invalid mode changes nothing.
     */
    @Test
    void firstConventionLeadsBothTrianglesWithTheFirstVertex() {
        DirectGlExecutorTest.FakeSink sink = new DirectGlExecutorTest.FakeSink();
        DirectGlExecutor executor = executorWithProgram(sink);
        bindQuadVertices(executor, 8);

        executor.provokingVertex(0x8E4D); // GL_FIRST_VERTEX_CONVENTION
        executor.drawArrays(GL_QUADS, 0, 8);
        int[] first = readStreamedUintIndices(sink, sink.draws.get(0).indices());
        int[] expectedFirst = {0, 1, 2, 0, 2, 3, 4, 5, 6, 4, 6, 7};
        assertEquals(expectedFirst.length, first.length);
        for (int i = 0; i < expectedFirst.length; i++) {
            assertEquals(expectedFirst[i], first[i], "FIRST streamed index " + i);
        }

        executor.provokingVertex(0x1234); // invalid: convention unchanged
        executor.drawArrays(GL_QUADS, 0, 8);
        int[] stillFirst = readStreamedUintIndices(sink, sink.draws.get(1).indices());
        assertEquals(0, stillFirst[0], "invalid mode must not move the lead vertex");

        executor.provokingVertex(0x8E4E); // GL_LAST_VERTEX_CONVENTION
        executor.drawArrays(GL_QUADS, 0, 8);
        int[] last = readStreamedUintIndices(sink, sink.draws.get(2).indices());
        for (int i = 0; i < TWO_QUAD_ROTATION.length; i++) {
            assertEquals(TWO_QUAD_ROTATION[i], last[i], "LAST streamed index " + i);
        }
    }

    // -- assertions -------------------------------------------------------------

    /**
     * For each quad in the two-quad stream: both emitted triangles lead with the
     * quad's fourth vertex, and each emitted triangle's signed area (from the
     * actual positions) has the same sign as the GL reference triangles
     * {@code (a, b, c)} and {@code (a, c, d)} - the rotation preserves winding.
     */
    private static void assertProvokingAndWinding(int[] streamed) {
        for (int q = 0; q < 2; q++) {
            int a = q * 4, b = q * 4 + 1, c = q * 4 + 2, d = q * 4 + 3;
            assertEquals(d, streamed[q * 6], "quad " + q + " first triangle leads with d");
            assertEquals(d, streamed[q * 6 + 3], "quad " + q + " second triangle leads with d");
            double reference1 = signedArea(a, b, c);
            double reference2 = signedArea(a, c, d);
            double emitted1 = signedArea(streamed[q * 6], streamed[q * 6 + 1], streamed[q * 6 + 2]);
            double emitted2 = signedArea(streamed[q * 6 + 3], streamed[q * 6 + 4], streamed[q * 6 + 5]);
            assertTrue(reference1 > 0 && reference2 > 0, "the fixture quads are CCW");
            assertTrue(emitted1 > 0, "quad " + q + " first triangle keeps the CCW winding");
            assertTrue(emitted2 > 0, "quad " + q + " second triangle keeps the CCW winding");
        }
    }

    private static double signedArea(int i, int j, int k) {
        double xi = POSITIONS[i * 2], yi = POSITIONS[i * 2 + 1];
        double xj = POSITIONS[j * 2], yj = POSITIONS[j * 2 + 1];
        double xk = POSITIONS[k * 2], yk = POSITIONS[k * 2 + 1];
        return (xj - xi) * (yk - yi) - (yj - yi) * (xk - xi);
    }

    // -- helpers ----------------------------------------------------------------

    private static int[] readStreamedUintIndices(DirectGlExecutorTest.FakeSink sink, IndexSpan span) {
        assertEquals(IndexSpan.IndexType.UINT32, span.indexType());
        ByteBuffer streamed = sink.bufferBytes.get(span.bufferHandle());
        int[] values = new int[span.indexCount()];
        for (int i = 0; i < values.length; i++) {
            // The stream ring advances per draw: read at the span's own offset,
            // not offset 0 (multi-draw tests otherwise re-read the first slice).
            values[i] = streamed.getInt((int) span.offsetBytes() + i * 4);
        }
        return values;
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

    /** The first {@code vertices} entries of {@link #POSITIONS} as one canonical vec2 attribute. */
    private static void bindQuadVertices(DirectGlExecutor executor, int vertices) {
        int vao = executor.genVertexArrays();
        executor.bindVertexArray(vao);
        int buffer = executor.genBuffers();
        executor.bindBuffer(GL_ARRAY_BUFFER, buffer);
        ByteBuffer data = ByteBuffer.allocateDirect(vertices * 2 * 4).order(ByteOrder.nativeOrder());
        for (int v = 0; v < vertices; v++) {
            data.putFloat(v * 8, POSITIONS[v * 2]);
            data.putFloat(v * 8 + 4, POSITIONS[v * 2 + 1]);
        }
        executor.bufferData(GL_ARRAY_BUFFER, data, GL_STATIC_DRAW);
        executor.vertexAttribPointer(0, 2, GL_FLOAT, false, 8, 0);
        executor.enableVertexAttribArray(0);
    }
}
