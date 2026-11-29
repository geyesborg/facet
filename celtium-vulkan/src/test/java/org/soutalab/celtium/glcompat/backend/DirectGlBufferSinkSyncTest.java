package org.soutalab.celtium.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.soutalab.celtium.glcompat.backend.DirectGlExecutorTest.FakeSink;

/**
 * The draw gate's lazy sink sync for buffers (glprobe (b) seat A): a buffer whose data
 * arrived while no sink was connected holds a shadow but no sink buffer - its creation
 * only happened inside the data path's sync, and the grow path of a later sub-data write
 * was the only second chance. Such a buffer's draws fell as attrib-buffer-unready even
 * though every byte was present (measured: a display-list scene's own VBO, 26 drops).
 * The gate now owes the sync: {@code ensureBufferInSink} creates the sink buffer from
 * the shadow at the point of need, for attribute buffers and the element buffer alike.
 */
class DirectGlBufferSinkSyncTest {

    private static final int GL_TRIANGLES = 0x0004;
    private static final int GL_ARRAY_BUFFER = 0x8892;
    private static final int GL_ELEMENT_ARRAY_BUFFER = 0x8893;
    private static final int GL_FLOAT = 0x1406;
    private static final int GL_UNSIGNED_SHORT = 0x1403;
    private static final int GL_STATIC_DRAW = 0x88E4;
    private static final int GL_VERTEX_SHADER = 0x8B31;
    private static final int GL_FRAGMENT_SHADER = 0x8B30;
    private static final int GL_LINK_STATUS = 0x8B82;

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

    private static ByteBuffer vertices() {
        ByteBuffer vertices = ByteBuffer.allocateDirect(3 * 2 * 4).order(ByteOrder.nativeOrder());
        vertices.asFloatBuffer().put(new float[] {-1f, -1f, 1f, -1f, 0f, 1f});
        return vertices;
    }

    @Test
    void attributeBufferUploadedBeforeTheSinkArrivesDrawsAfterIt() {
        DirectGlExecutor executor = new DirectGlExecutor();
        int buffer = executor.genBuffers();
        executor.bindBuffer(GL_ARRAY_BUFFER, buffer);
        executor.bufferData(GL_ARRAY_BUFFER, vertices(), GL_STATIC_DRAW);
        int vao = executor.genVertexArrays();
        executor.bindVertexArray(vao);
        executor.vertexAttribPointer(0, 2, GL_FLOAT, false, 8, 0);
        executor.enableVertexAttribArray(0);

        FakeSink sink = new FakeSink();
        executor.setSink(sink);
        int program = linkBloomProgram(executor);
        Assumptions.assumeTrue(executor.getProgrami(program, GL_LINK_STATUS) == 1,
                "shader compiler unavailable or translator refused in this JVM");
        executor.useProgram(program);

        int droppedBefore = executor.droppedDraws();
        executor.drawArrays(GL_TRIANGLES, 0, 3);
        assertEquals(droppedBefore, executor.droppedDraws(),
                "a shadowed buffer must not fall as attrib-buffer-unready once a sink exists");
        assertEquals(1, sink.draws.size(), "the draw reaches the sink");
        assertTrue(sink.bufferBytes.values().stream().anyMatch(bytes -> bytes.capacity() == 24),
                "the gate sync created the sink buffer from the shadow and wrote its bytes");
    }

    @Test
    void elementBufferUploadedBeforeTheSinkArrivesDrawsAfterIt() {
        DirectGlExecutor executor = new DirectGlExecutor();
        int buffer = executor.genBuffers();
        executor.bindBuffer(GL_ARRAY_BUFFER, buffer);
        executor.bufferData(GL_ARRAY_BUFFER, vertices(), GL_STATIC_DRAW);
        int vao = executor.genVertexArrays();
        executor.bindVertexArray(vao);
        executor.vertexAttribPointer(0, 2, GL_FLOAT, false, 8, 0);
        executor.enableVertexAttribArray(0);
        int indices = executor.genBuffers();
        executor.bindBuffer(GL_ELEMENT_ARRAY_BUFFER, indices);
        ByteBuffer indexBytes = ByteBuffer.allocateDirect(3 * 2).order(ByteOrder.nativeOrder());
        indexBytes.asShortBuffer().put(new short[] {0, 1, 2});
        executor.bufferData(GL_ELEMENT_ARRAY_BUFFER, indexBytes, GL_STATIC_DRAW);

        FakeSink sink = new FakeSink();
        executor.setSink(sink);
        int program = linkBloomProgram(executor);
        Assumptions.assumeTrue(executor.getProgrami(program, GL_LINK_STATUS) == 1,
                "shader compiler unavailable or translator refused in this JVM");
        executor.useProgram(program);

        int droppedBefore = executor.droppedDraws();
        executor.drawElements(GL_TRIANGLES, 3, GL_UNSIGNED_SHORT, 0L);
        assertEquals(droppedBefore, executor.droppedDraws(),
                "a shadowed element buffer must not fall as element-buffer-unready");
        assertEquals(1, sink.draws.size(), "the indexed draw reaches the sink");
    }

    @Test
    void bufferThatNeverReceivedDataStillFallsAtTheGate() {
        DirectGlExecutor executor = new DirectGlExecutor();
        FakeSink sink = new FakeSink();
        executor.setSink(sink);
        int program = linkBloomProgram(executor);
        Assumptions.assumeTrue(executor.getProgrami(program, GL_LINK_STATUS) == 1,
                "shader compiler unavailable or translator refused in this JVM");
        executor.useProgram(program);

        int vao = executor.genVertexArrays();
        executor.bindVertexArray(vao);
        int buffer = executor.genBuffers();
        executor.bindBuffer(GL_ARRAY_BUFFER, buffer);
        executor.vertexAttribPointer(0, 2, GL_FLOAT, false, 8, 0);
        executor.enableVertexAttribArray(0);

        int droppedBefore = executor.droppedDraws();
        executor.drawArrays(GL_TRIANGLES, 0, 3);
        assertEquals(droppedBefore + 1, executor.droppedDraws(),
                "the lazy sync creates nothing from nothing: a data-less buffer still falls");
        assertEquals(0, sink.draws.size());
    }
}
