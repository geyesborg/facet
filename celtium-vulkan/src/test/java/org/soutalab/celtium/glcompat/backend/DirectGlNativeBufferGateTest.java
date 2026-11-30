package org.soutalab.celtium.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
 * Lux Fix B §3-1: the exit draw (shutter refusal + recording window) hands the converter a
 * draw whose attribute bytes live only in a {@link NativeGeometryBuffer}. The VertexBuffer
 * upload path writes those bytes straight into the native buffer, bypassing the GLSM
 * entirely, and the capture layer's buffer-data producer routes native ids to
 * {@code replaceStorage} and returns early, so the bytes enter neither the resource store
 * nor the capture mirror. This file began as the reproduction: the first test pinned the
 * gate dropping that draw as {@code ATTRIB_BUFFER_UNREADY}. It now pins the bridge instead:
 * the gate adopts the native residence at the point of need (the store's third residence,
 * beside its own records and the capture mirror), the adopted copy tracks the source's
 * storage replacements, and a closed native buffer is not resurrected from the copy. The
 * buffer-0 shape stays a drop: with nothing bound there is no residence to adopt from. The
 * VertexBuffer route reaches the gate naming the native id because the mixin forwards the
 * bind into the converter's binding mirrors; that half is pinned by the forge122 wiring
 * test ({@code DrawPathLossWiringTest.vertexBufferBindReachesTheConverterBindingMirrors}).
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
        return vertices(count, 0f);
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

    private static byte[] bytes(ByteBuffer buffer, int length) {
        ByteBuffer view = buffer.duplicate();
        view.position(0);
        byte[] out = new byte[Math.min(length, view.remaining())];
        view.get(out);
        return out;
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

    /** Binds the native buffer's id as the array buffer and points attribute 0 into it. */
    private static void pointAttributeAtNativeBuffer(DirectGlExecutor executor, int nativeId) {
        int vao = executor.genVertexArrays();
        executor.bindVertexArray(vao);
        executor.bindBuffer(GL_ARRAY_BUFFER, nativeId);
        executor.vertexAttribPointer(0, 2, GL_FLOAT, false, 8, 0);
        executor.enableVertexAttribArray(0);
    }

    @Test
    void nativeResidentAttributeBufferPresentsThroughTheGate() {
        FakeSink sink = new FakeSink();
        DirectGlExecutor executor = executorWithLinkedProgram(sink);
        NativeGeometryBuffer nativeBuffer = new NativeGeometryBuffer();
        try {
            ByteBuffer data = vertices(3);
            nativeBuffer.upload(data, 8, 0);
            int nativeId = nativeBuffer.id();
            pointAttributeAtNativeBuffer(executor, nativeId);

            assertFalse(executor.hasBufferRecord(nativeId),
                    "the native upload never created a store record");
            long unreadyBefore = DirectGlDropCensus.count(Reason.ATTRIB_BUFFER_UNREADY);
            int droppedBefore = executor.droppedDraws();
            executor.drawArrays(GL_TRIANGLES, 0, 3);
            assertEquals(droppedBefore, executor.droppedDraws(),
                    "the exit draw presents: the gate adopts the native residence");
            assertEquals(unreadyBefore, DirectGlDropCensus.count(Reason.ATTRIB_BUFFER_UNREADY));
            assertEquals(1, sink.draws.size(), "the draw reaches the sink");
            assertTrue(executor.hasBufferRecord(nativeId),
                    "the adoption left a record for the native buffer");
            long spanBuffer = sink.draws.get(0).vertices().bufferHandle();
            assertArrayEquals(bytes(data, 24), bytes(sink.bufferBytes.get(spanBuffer), 24),
                    "the sink received the native buffer's own bytes");
        } finally {
            nativeBuffer.close();
        }
    }

    @Test
    void adoptedShadowTracksNativeReplacement() {
        FakeSink sink = new FakeSink();
        DirectGlExecutor executor = executorWithLinkedProgram(sink);
        NativeGeometryBuffer nativeBuffer = new NativeGeometryBuffer();
        try {
            nativeBuffer.upload(vertices(3), 8, 0);
            pointAttributeAtNativeBuffer(executor, nativeBuffer.id());

            int droppedBefore = executor.droppedDraws();
            executor.drawArrays(GL_TRIANGLES, 0, 3);
            assertEquals(1, sink.draws.size());

            ByteBuffer replacement = vertices(3, 40f);
            nativeBuffer.upload(replacement, 8, 0);
            executor.drawArrays(GL_TRIANGLES, 0, 3);
            assertEquals(droppedBefore, executor.droppedDraws(),
                    "the replacement generation presents too");
            assertEquals(2, sink.draws.size());
            long spanBuffer = sink.draws.get(1).vertices().bufferHandle();
            assertArrayEquals(bytes(replacement, 24), bytes(sink.bufferBytes.get(spanBuffer), 24),
                    "the second draw reads the replacement bytes, not the adopted generation");

            // The native buffer's invalidation registration is one-shot (firing clears
            // it), so the re-adoption above must have registered again: a second
            // replacement still marks the copy stale and is adopted in turn.
            ByteBuffer third = vertices(3, 80f);
            nativeBuffer.upload(third, 8, 0);
            executor.drawArrays(GL_TRIANGLES, 0, 3);
            assertEquals(droppedBefore, executor.droppedDraws(),
                    "the third generation presents too");
            assertEquals(3, sink.draws.size());
            long thirdSpanBuffer = sink.draws.get(2).vertices().bufferHandle();
            assertArrayEquals(bytes(third, 24), bytes(sink.bufferBytes.get(thirdSpanBuffer), 24),
                    "the third draw reads the third generation, not the re-adopted copy");
        } finally {
            nativeBuffer.close();
        }
    }

    @Test
    void closedNativeBufferFallsAsUnreadyAgain() {
        FakeSink sink = new FakeSink();
        DirectGlExecutor executor = executorWithLinkedProgram(sink);
        NativeGeometryBuffer nativeBuffer = new NativeGeometryBuffer();
        nativeBuffer.upload(vertices(3), 8, 0);
        int nativeId = nativeBuffer.id();
        pointAttributeAtNativeBuffer(executor, nativeId);
        executor.drawArrays(GL_TRIANGLES, 0, 3);
        assertEquals(1, sink.draws.size(), "the live buffer presents");

        nativeBuffer.close();
        long unreadyBefore = DirectGlDropCensus.count(Reason.ATTRIB_BUFFER_UNREADY);
        int droppedBefore = executor.droppedDraws();
        executor.drawArrays(GL_TRIANGLES, 0, 3);
        assertEquals(droppedBefore + 1, executor.droppedDraws(),
                "a closed native buffer is not resurrected from the adopted copy");
        assertEquals(unreadyBefore + 1, DirectGlDropCensus.count(Reason.ATTRIB_BUFFER_UNREADY));
        assertEquals(1, sink.draws.size(), "nothing new reaches the sink");
        assertEquals(nativeId, lastDrop().attribBuffer());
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
                "the buffer-0 branch of the same gate: no residence exists to adopt from");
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
