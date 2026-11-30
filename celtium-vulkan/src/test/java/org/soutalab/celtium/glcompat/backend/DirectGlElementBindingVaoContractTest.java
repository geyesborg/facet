package org.soutalab.celtium.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.soutalab.celtium.core.glcompat.IndexSpan;

/**
 * glprobe S1 (green family): the presented draw carried the probe VAO's own vertex
 * span and uniforms, but its IndexSpan pointed at the display list's element buffer
 * (uint32 data read as uint16 - fully degenerate triangles, zero rasterised pixels,
 * no refusal anywhere). The seat was {@code bindVertexArray} importing the
 * context-global {@code GL_ELEMENT_ARRAY_BUFFER} binding into the incoming array's
 * record: attributes live in the record and stayed the array's own, while the
 * element binding was overwritten by whatever a previous array had left bound.
 * The element binding is VAO state and the array record is its single ledger, so
 * this test pins the contract: with array A's element buffer = A and the current
 * binding (under array B) = B, an indexed draw assembled under A takes its
 * IndexSpan from A.
 */
final class DirectGlElementBindingVaoContractTest {

    private static final int GL_ARRAY_BUFFER = 0x8892;
    private static final int GL_ELEMENT_ARRAY_BUFFER = 0x8893;
    private static final int GL_STATIC_DRAW = 0x88E4;
    private static final int GL_FLOAT = 0x1406;
    private static final int GL_UNSIGNED_SHORT = 0x1403;
    private static final int GL_UNSIGNED_INT = 0x1405;
    private static final int GL_TRIANGLES = 0x0004;
    private static final int GL_VERTEX_SHADER = 0x8B31;
    private static final int GL_FRAGMENT_SHADER = 0x8B30;
    private static final int GL_LINK_STATUS = 0x8B82;

    @Test
    void indexSpanComesFromTheDrawsOwnVertexArrayAfterRebind() {
        DirectGlExecutorTest.FakeSink sink = new DirectGlExecutorTest.FakeSink();
        DirectGlExecutor executor = executorWithProgram(sink);

        // Array A: the probe's shape - one canonical vec3 attribute (stride 12,
        // four vertices) and its own uint16 element buffer.
        int vaoA = bindCanonicalVec3Quad(executor);
        int elementsA = executor.genBuffers();
        executor.bindBuffer(GL_ELEMENT_ARRAY_BUFFER, elementsA);
        ByteBuffer indicesA = ByteBuffer.allocateDirect(6 * 2).order(ByteOrder.nativeOrder());
        indicesA.asShortBuffer().put(new short[] {0, 1, 2, 2, 3, 0});
        executor.bufferData(GL_ELEMENT_ARRAY_BUFFER, indicesA, GL_STATIC_DRAW);

        executor.drawElements(GL_TRIANGLES, 6, GL_UNSIGNED_SHORT, 0L);
        assertEquals(0, executor.droppedDraws(), "the array-A draw must not drop");
        assertEquals(1, sink.draws.size());
        long sinkA = sink.draws.get(0).indices().bufferHandle();

        // Array B: its own vertices and a uint32 element buffer - the display
        // list's EBO in the real run. Binding it moves the context-level element
        // binding to B, which is exactly the state the old import poisoned A with.
        int vaoB = bindCanonicalVec3Quad(executor);
        int elementsB = executor.genBuffers();
        executor.bindBuffer(GL_ELEMENT_ARRAY_BUFFER, elementsB);
        ByteBuffer indicesB = ByteBuffer.allocateDirect(6 * 4).order(ByteOrder.nativeOrder());
        indicesB.asIntBuffer().put(new int[] {0, 1, 2, 2, 3, 0});
        executor.bufferData(GL_ELEMENT_ARRAY_BUFFER, indicesB, GL_STATIC_DRAW);

        executor.drawElements(GL_TRIANGLES, 6, GL_UNSIGNED_INT, 0L);
        assertEquals(0, executor.droppedDraws(), "the array-B draw must not drop");
        assertEquals(2, sink.draws.size());
        long sinkB = sink.draws.get(1).indices().bufferHandle();
        assertNotEquals(sinkA, sinkB, "the two arrays' element buffers are distinct sink buffers");

        // Back under A with no element rebind (in GL the VAO carries it): the
        // IndexSpan must still name A's element buffer, as uint16.
        executor.bindVertexArray(vaoA);
        executor.drawElements(GL_TRIANGLES, 6, GL_UNSIGNED_SHORT, 0L);

        assertEquals(0, executor.droppedDraws(), "the rebound array-A draw must not drop");
        assertEquals(3, sink.draws.size());
        IndexSpan span = sink.draws.get(2).indices();
        assertEquals(sinkA, span.bufferHandle(),
                "the IndexSpan must come from the draw's own vertex array, not the binding B left current");
        assertEquals(IndexSpan.IndexType.UINT16, span.indexType());
        assertEquals(6, span.indexCount());
        ByteBuffer bytesA = sink.bufferBytes.get(sinkA);
        short[] expected = {0, 1, 2, 2, 3, 0};
        for (int i = 0; i < expected.length; i++) {
            assertEquals(expected[i], bytesA.getShort(i * 2), "A's element data at index " + i);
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
                attribute vec3 position;
                void main() { gl_Position = vec4(position, 1.0); }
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

    /** A fresh VAO holding one canonical vec3 attribute over four vertices. */
    private static int bindCanonicalVec3Quad(DirectGlExecutor executor) {
        int vao = executor.genVertexArrays();
        executor.bindVertexArray(vao);
        int buffer = executor.genBuffers();
        executor.bindBuffer(GL_ARRAY_BUFFER, buffer);
        ByteBuffer vertices = ByteBuffer.allocateDirect(4 * 3 * 4).order(ByteOrder.nativeOrder());
        vertices.asFloatBuffer().put(new float[] {
                -0.5f, -0.5f, 0f, 0.5f, -0.5f, 0f, 0.5f, 0.5f, 0f, -0.5f, 0.5f, 0f});
        executor.bufferData(GL_ARRAY_BUFFER, vertices, GL_STATIC_DRAW);
        executor.vertexAttribPointer(0, 3, GL_FLOAT, false, 12, 0);
        executor.enableVertexAttribArray(0);
        return vao;
    }
}
