package org.soutalab.celtium.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.soutalab.celtium.glcompat.backend.DirectGlDropCensus.DropContext;
import org.soutalab.celtium.glcompat.backend.DirectGlDropCensus.Reason;
import org.soutalab.celtium.glcompat.backend.DirectGlExecutorTest.FakeSink;
import org.soutalab.celtium.vulkan.NativeGeometryBuffer;

/**
 * Lux Fix B §3-1, exercised at unit level: the exit draw (shutter refusal +
 * recording window) hands the converter a draw whose attribute bytes live only
 * in a {@link NativeGeometryBuffer}. The VertexBuffer upload path writes those
 * bytes straight into the native buffer, bypassing the GLSM entirely, and the
 * capture layer's buffer-data handler routes native ids to
 * {@code replaceStorage} and returns early, so the bytes enter neither the
 * resource store nor the capture mirror. The draw gate resolves attribute
 * bytes from those two residences only. This test drives the gate in the
 * caller shape where the attribute pointer names the native buffer's id -
 * the shape the capture layer's own pointer records produce, which name
 * {@code NativeGeometryBuffer.boundId()} - and pins what the gate does with
 * bytes that exist but live natively.
 */
class DirectGlNativeBufferGateTest {

    private static final int GL_TRIANGLES = 0x0004;
    private static final int GL_ARRAY_BUFFER = 0x8892;
    private static final int GL_FLOAT = 0x1406;
    private static final int GL_STREAM_DRAW = 0x88E0;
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

    private static ByteBuffer vertices(int count) {
        ByteBuffer vertices = ByteBuffer.allocateDirect(count * 2 * 4).order(ByteOrder.nativeOrder());
        float[] values = new float[count * 2];
        for (int i = 0; i < values.length; i++) {
            values[i] = (i % 2 == 0 ? -1f : 1f) * (1f + i);
        }
        vertices.asFloatBuffer().put(values);
        vertices.position(0);
        return vertices;
    }

    private static DirectGlExecutor executorWithLinkedProgram(FakeSink sink) {
        DirectGlExecutor executor = new DirectGlExecutor();
        executor.setSink(sink);
        int program = linkBloomProgram(executor);
        Assumptions.assumeTrue(executor.getProgrami(program, GL_LINK_STATUS) == 1,
                "shader compiler unavailable or translator refused in this JVM");
        executor.useProgram(program);
        return executor;
    }

    private static DropContext lastDrop() {
        List<DropContext> ring = DirectGlDropCensus.contextRing();
        return ring.get(ring.size() - 1);
    }

    @Test
    void nativeResidentAttributeBufferFallsAsUnready() {
        FakeSink sink = new FakeSink();
        DirectGlExecutor executor = executorWithLinkedProgram(sink);
        NativeGeometryBuffer nativeBuffer = new NativeGeometryBuffer();
        try {
            nativeBuffer.upload(vertices(3), 8, 0);
            int nativeId = nativeBuffer.id();

            int vao = executor.genVertexArrays();
            executor.bindVertexArray(vao);
            executor.bindBuffer(GL_ARRAY_BUFFER, nativeId);
            executor.vertexAttribPointer(0, 2, GL_FLOAT, false, 8, 0);
            executor.enableVertexAttribArray(0);

            assertFalse(executor.hasBufferRecord(nativeId),
                    "the native upload never created a store record");
            long unreadyBefore = DirectGlDropCensus.count(Reason.ATTRIB_BUFFER_UNREADY);
            int droppedBefore = executor.droppedDraws();
            executor.drawArrays(GL_TRIANGLES, 0, 3);
            assertEquals(droppedBefore + 1, executor.droppedDraws(),
                    "the exit draw falls: its bytes live natively, outside both residences the gate reads");
            assertEquals(unreadyBefore + 1, DirectGlDropCensus.count(Reason.ATTRIB_BUFFER_UNREADY));
            assertEquals(0, sink.draws.size(), "nothing reaches the sink");
            DropContext drop = lastDrop();
            assertEquals(Reason.ATTRIB_BUFFER_UNREADY, drop.reason());
            assertEquals(nativeId, drop.attribBuffer(),
                    "the failing attribute is the one naming the native buffer");
        } finally {
            nativeBuffer.close();
        }
    }

    @Test
    void pointerSetWithNoBufferBoundFallsAsUnready() {
        FakeSink sink = new FakeSink();
        DirectGlExecutor executor = executorWithLinkedProgram(sink);

        int vao = executor.genVertexArrays();
        executor.bindVertexArray(vao);
        executor.vertexAttribPointer(0, 2, GL_FLOAT, false, 8, 0);
        executor.enableVertexAttribArray(0);

        long unreadyBefore = DirectGlDropCensus.count(Reason.ATTRIB_BUFFER_UNREADY);
        int droppedBefore = executor.droppedDraws();
        executor.drawArrays(GL_TRIANGLES, 0, 3);
        assertEquals(droppedBefore + 1, executor.droppedDraws());
        assertEquals(unreadyBefore + 1, DirectGlDropCensus.count(Reason.ATTRIB_BUFFER_UNREADY));
        assertEquals(0, sink.draws.size());
        assertEquals(0, lastDrop().attribBuffer(),
                "the buffer-0 branch of the same gate");
    }

    @Test
    void storeResidentControlDrawReachesTheSink() {
        FakeSink sink = new FakeSink();
        DirectGlExecutor executor = executorWithLinkedProgram(sink);

        int buffer = executor.genBuffers();
        executor.bindBuffer(GL_ARRAY_BUFFER, buffer);
        executor.bufferData(GL_ARRAY_BUFFER, vertices(3), GL_STREAM_DRAW);
        int vao = executor.genVertexArrays();
        executor.bindVertexArray(vao);
        executor.vertexAttribPointer(0, 2, GL_FLOAT, false, 8, 0);
        executor.enableVertexAttribArray(0);

        int droppedBefore = executor.droppedDraws();
        executor.drawArrays(GL_TRIANGLES, 0, 3);
        assertEquals(droppedBefore, executor.droppedDraws(),
                "control: the same geometry through the store presents, so the harness is sound");
        assertEquals(1, sink.draws.size());
    }
}
