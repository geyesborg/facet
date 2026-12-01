package org.soutalab.facet.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.lwjgl.vulkan.VK10;
import org.soutalab.facet.core.glcompat.DirectGlVulkanSink.AttribDesc;
import org.soutalab.facet.core.glcompat.VertexBindingSpan;
import org.soutalab.facet.core.state.RenderStateKey;
import org.soutalab.facet.glcompat.backend.DirectGlExecutorTest.FakeSink;
import org.soutalab.facet.glcompat.capture.DirectGlCaptureEntry;
import org.soutalab.facet.vulkan.lane2.Lane2StateMirror;

/**
 * The glprobe shape seats, pinned end to end through the executor and a fake sink:
 * seat 1 (the pipeline's vertex input must describe the data's real layout, which the
 * span now carries - including a {@code vec4}-declared attribute fed by {@code float3}
 * data, whose fourth component the format itself must fill), seat 2 (a raw
 * {@code glDisable(GL_CULL_FACE)} must reach the register an excursion syncs from, and
 * the sink's front-face translation must match every other lane), and seat 3 (a
 * bufferData replacement and streamed uploads must never rewrite a buffer an earlier
 * draw in the same frame still reads at execution time).
 */
class GlProbeShapeFixContractTest {

    private static final int GL_TRIANGLES = 0x0004;
    private static final int GL_ARRAY_BUFFER = 0x8892;
    private static final int GL_FLOAT = 0x1406;
    private static final int GL_UNSIGNED_BYTE = 0x1401;
    private static final int GL_STATIC_DRAW = 0x88E4;
    private static final int GL_VERTEX_SHADER = 0x8B31;
    private static final int GL_FRAGMENT_SHADER = 0x8B30;
    private static final int GL_LINK_STATUS = 0x8B82;
    private static final int GL_CULL_FACE = 0x0B44;
    private static final int GL_BLEND = 0x0BE2;
    private static final int GL_BACK = 0x0405;

    private static int link(DirectGlExecutor executor, String vertexSource, String fragmentSource) {
        int program = executor.createProgram();
        int vs = executor.createShader(GL_VERTEX_SHADER);
        executor.shaderSource(vs, vertexSource);
        executor.attachShader(program, vs);
        int fs = executor.createShader(GL_FRAGMENT_SHADER);
        executor.shaderSource(fs, fragmentSource);
        executor.attachShader(program, fs);
        executor.linkProgram(program);
        Assumptions.assumeTrue(executor.getProgrami(program, GL_LINK_STATUS) == 1,
                "shader compiler unavailable or translator refused in this JVM");
        return program;
    }

    private static int linkPosColorUv(DirectGlExecutor executor) {
        return link(executor, """
                #version 120
                attribute vec3 position;
                attribute vec4 color;
                attribute vec2 texcoord;
                varying vec4 vColor;
                varying vec2 vUv;
                void main() { vColor = color; vUv = texcoord; gl_Position = vec4(position, 1.0); }
                """, """
                #version 120
                varying vec4 vColor;
                varying vec2 vUv;
                void main() { gl_FragColor = vColor + vec4(vUv, 0.0, 0.0); }
                """);
    }

    private static int linkPosColor(DirectGlExecutor executor) {
        return link(executor, """
                #version 120
                attribute vec3 position;
                attribute vec4 color;
                varying vec4 vColor;
                void main() { vColor = color; gl_Position = vec4(position, 1.0); }
                """, """
                #version 120
                varying vec4 vColor;
                void main() { gl_FragColor = vColor; }
                """);
    }

    private static int linkPosOnly(DirectGlExecutor executor) {
        return link(executor, """
                #version 120
                attribute vec3 position;
                void main() { gl_Position = vec4(position, 1.0); }
                """, """
                #version 120
                void main() { gl_FragColor = vec4(1.0); }
                """);
    }

    private static byte[] content(ByteBuffer buffer) {
        ByteBuffer view = buffer.duplicate();
        view.position(0);
        byte[] out = new byte[view.remaining()];
        view.get(out);
        return out;
    }

    /** The bytes one span's slice of its sink buffer holds: offset + stride x count. */
    private static byte[] sliceContent(ByteBuffer buffer, VertexBindingSpan span) {
        ByteBuffer view = buffer.duplicate();
        view.position((int) span.offsetBytes());
        view.limit((int) span.offsetBytes() + span.strideBytes() * span.vertexCount());
        byte[] out = new byte[view.remaining()];
        view.get(out);
        return out;
    }

    /** POSITION_TEXTURE_COLOR in memory order (pos@0, uv@12, colour@20, stride 24), 4 vertices. */
    private static ByteBuffer posUvColorData(int colourBase) {
        ByteBuffer data = ByteBuffer.allocateDirect(4 * 24).order(ByteOrder.nativeOrder());
        for (int v = 0; v < 4; v++) {
            int base = v * 24;
            data.putFloat(base, v + 0.5f);
            data.putFloat(base + 4, v + 10.25f);
            data.putFloat(base + 8, -v);
            data.putFloat(base + 12, v * 0.25f);
            data.putFloat(base + 16, 1.0f - v * 0.25f);
            data.put(base + 20, (byte) (colourBase + v));
            data.put(base + 21, (byte) (colourBase + 10 + v));
            data.put(base + 22, (byte) (colourBase + 20 + v));
            data.put(base + 23, (byte) (colourBase + 30 + v));
        }
        data.position(0);
        return data;
    }

    private static int posUvColorVao(DirectGlExecutor executor, ByteBuffer data) {
        int buffer = executor.genBuffers();
        executor.bindBuffer(GL_ARRAY_BUFFER, buffer);
        executor.bufferData(GL_ARRAY_BUFFER, data, GL_STATIC_DRAW);
        int vao = executor.genVertexArrays();
        executor.bindVertexArray(vao);
        executor.vertexAttribPointer(0, 3, GL_FLOAT, false, 24, 0);
        executor.vertexAttribPointer(1, 4, GL_UNSIGNED_BYTE, true, 24, 20);
        executor.vertexAttribPointer(2, 2, GL_FLOAT, false, 24, 12);
        executor.enableVertexAttribArray(0);
        executor.enableVertexAttribArray(1);
        executor.enableVertexAttribArray(2);
        return buffer;
    }

    @Test
    void repackSpanCarriesTheRealLayoutAndRoundTrips() {
        DirectGlExecutor executor = new DirectGlExecutor();
        FakeSink sink = new FakeSink();
        executor.setSink(sink);
        executor.useProgram(linkPosColorUv(executor));
        posUvColorVao(executor, posUvColorData(10));

        int droppedBefore = executor.droppedDraws();
        executor.drawArrays(GL_TRIANGLES, 0, 4);
        assertEquals(droppedBefore, executor.droppedDraws(), "the draw must not fall");
        assertEquals(1, sink.draws.size(), "the draw reaches the sink");

        VertexBindingSpan span = sink.draws.get(0).vertices();
        assertEquals(24, span.strideBytes());
        assertArrayEquals(new AttribDesc[] {
                new AttribDesc(0, VK10.VK_FORMAT_R32G32B32_SFLOAT),
                new AttribDesc(1, VK10.VK_FORMAT_R8G8B8A8_UNORM),
                new AttribDesc(2, VK10.VK_FORMAT_R32G32_SFLOAT)}, span.attribs(),
                "the span's layout is the data's: packed ubyte colour, float2 texcoord - "
                        + "not the declared vec4/vec4 the program registered");

        // Round trip: reading the streamed bytes back through the span's own layout
        // returns each vertex's source position, colour and texcoord.
        ByteBuffer streamed = sink.bufferBytes.get(span.bufferHandle()).duplicate()
                .order(ByteOrder.nativeOrder());
        for (int v = 0; v < 4; v++) {
            int base = (int) span.offsetBytes() + v * 24;
            assertEquals(v + 0.5f, streamed.getFloat(base), 0.0f, "position x, vertex " + v);
            assertEquals(v + 10.25f, streamed.getFloat(base + 4), 0.0f, "position y, vertex " + v);
            assertEquals(-v, streamed.getFloat(base + 8), 0.0f, "position z, vertex " + v);
            assertEquals(10 + v, streamed.get(base + 12) & 0xFF, "colour r, vertex " + v);
            assertEquals(20 + v, streamed.get(base + 13) & 0xFF, "colour g, vertex " + v);
            assertEquals(30 + v, streamed.get(base + 14) & 0xFF, "colour b, vertex " + v);
            assertEquals(40 + v, streamed.get(base + 15) & 0xFF, "colour a, vertex " + v);
            assertEquals(v * 0.25f, streamed.getFloat(base + 16), 0.0f, "texcoord u, vertex " + v);
            assertEquals(1.0f - v * 0.25f, streamed.getFloat(base + 20), 0.0f,
                    "texcoord v, vertex " + v);
        }
    }

    @Test
    void canonicalSpanCarriesTheRealLayout() {
        DirectGlExecutor executor = new DirectGlExecutor();
        FakeSink sink = new FakeSink();
        executor.setSink(sink);
        executor.useProgram(linkPosColor(executor));

        ByteBuffer data = ByteBuffer.allocateDirect(3 * 16).order(ByteOrder.nativeOrder());
        for (int v = 0; v < 3; v++) {
            int base = v * 16;
            data.putFloat(base, v + 1.5f);
            data.putFloat(base + 4, v + 2.5f);
            data.putFloat(base + 8, v + 3.5f);
            data.put(base + 12, (byte) 0xFF);
            data.put(base + 13, (byte) (0x10 + v));
            data.put(base + 14, (byte) (0x20 + v));
            data.put(base + 15, (byte) 0xFF);
        }
        data.position(0);
        byte[] uploaded = content(data);
        int buffer = executor.genBuffers();
        executor.bindBuffer(GL_ARRAY_BUFFER, buffer);
        executor.bufferData(GL_ARRAY_BUFFER, data, GL_STATIC_DRAW);
        int vao = executor.genVertexArrays();
        executor.bindVertexArray(vao);
        executor.vertexAttribPointer(0, 3, GL_FLOAT, false, 16, 0);
        executor.vertexAttribPointer(1, 4, GL_UNSIGNED_BYTE, true, 16, 12);
        executor.enableVertexAttribArray(0);
        executor.enableVertexAttribArray(1);

        int droppedBefore = executor.droppedDraws();
        executor.drawArrays(GL_TRIANGLES, 0, 3);
        assertEquals(droppedBefore, executor.droppedDraws(), "the draw must not fall");
        assertEquals(1, sink.draws.size());

        VertexBindingSpan span = sink.draws.get(0).vertices();
        assertEquals(16, span.strideBytes());
        assertEquals(0L, span.offsetBytes());
        assertArrayEquals(new AttribDesc[] {
                new AttribDesc(0, VK10.VK_FORMAT_R32G32B32_SFLOAT),
                new AttribDesc(1, VK10.VK_FORMAT_R8G8B8A8_UNORM)}, span.attribs(),
                "the canonical span also carries the real layout, not the declared vec4 colour");
        assertArrayEquals(uploaded, content(sink.bufferBytes.get(span.bufferHandle())),
                "the canonical span reads the buffer's own bytes, uncopied");
    }

    @Test
    void vec4DeclaredAttributeFedByFloat3DataGetsTheFloat3Format() {
        // The own-program shape (glprobe scene 5): the shader transformer rewrites
        // gl_Vertex into a declared `in vec4`, while the emitter still supplies three
        // floats per vertex. GL fills the fourth component with 1; the pipeline format
        // must do the same, which only happens if the format comes from the data.
        DirectGlExecutor executor = new DirectGlExecutor();
        FakeSink sink = new FakeSink();
        executor.setSink(sink);
        int program = link(executor, """
                #version 120
                attribute vec4 vertex;
                void main() { gl_Position = vertex; }
                """, """
                #version 120
                void main() { gl_FragColor = vec4(1.0, 0.0, 1.0, 1.0); }
                """);
        executor.useProgram(program);

        ByteBuffer data = ByteBuffer.allocateDirect(3 * 12).order(ByteOrder.nativeOrder());
        data.asFloatBuffer().put(new float[] {-0.5f, -0.5f, 0f, 0.5f, -0.5f, 0f, 0f, 0.5f, 0f});
        data.position(0);
        int buffer = executor.genBuffers();
        executor.bindBuffer(GL_ARRAY_BUFFER, buffer);
        executor.bufferData(GL_ARRAY_BUFFER, data, GL_STATIC_DRAW);
        int vao = executor.genVertexArrays();
        executor.bindVertexArray(vao);
        executor.vertexAttribPointer(0, 3, GL_FLOAT, false, 12, 0);
        executor.enableVertexAttribArray(0);

        int droppedBefore = executor.droppedDraws();
        executor.drawArrays(GL_TRIANGLES, 0, 3);
        assertEquals(droppedBefore, executor.droppedDraws(), "the draw must not fall");
        assertEquals(1, sink.draws.size());
        assertArrayEquals(new AttribDesc[] {
                new AttribDesc(0, VK10.VK_FORMAT_R32G32B32_SFLOAT)},
                sink.draws.get(0).vertices().attribs(),
                "a vec4 declaration over float3 data yields the float3 format, so the "
                        + "format's own fill supplies w = 1 instead of the next vertex's x");
    }

    @Test
    void rawCullDisableReachesTheRegisterAndTheDrawState() {
        Lane2StateMirror mirror = Lane2StateMirror.current();
        mirror.setCullFace(GL_BACK);
        mirror.setCullEnabled(true);
        assertEquals(RenderStateKey.CULL_BACK, mirror.register().key().cullMode(),
                "the register starts at the world render's CULL_BACK");
        try {
            DirectGlCaptureEntry.setCapability(GL_CULL_FACE, false);
            assertEquals(RenderStateKey.CULL_OFF, mirror.register().key().cullMode(),
                    "a raw glDisable(GL_CULL_FACE) must reach the register an excursion "
                            + "syncs from, not only the native raster record");
            DirectGlCaptureEntry.setCapability(GL_BLEND, true);
            assertTrue(mirror.register().key().blendEnabled(),
                    "a raw glEnable(GL_BLEND) reaches the register the same way");

            // End to end: an excursion that starts now draws with culling off.
            DirectGlExecutor executor = new DirectGlExecutor();
            FakeSink sink = new FakeSink();
            executor.setSink(sink);
            int program = linkPosOnly(executor);
            executor.syncFromRegister(mirror.register());
            executor.useProgram(program);
            ByteBuffer data = ByteBuffer.allocateDirect(3 * 12).order(ByteOrder.nativeOrder());
            data.asFloatBuffer().put(new float[] {-0.5f, -0.5f, 0f, 0.5f, -0.5f, 0f, 0f, 0.5f, 0f});
            data.position(0);
            int buffer = executor.genBuffers();
            executor.bindBuffer(GL_ARRAY_BUFFER, buffer);
            executor.bufferData(GL_ARRAY_BUFFER, data, GL_STATIC_DRAW);
            int vao = executor.genVertexArrays();
            executor.bindVertexArray(vao);
            executor.vertexAttribPointer(0, 3, GL_FLOAT, false, 12, 0);
            executor.enableVertexAttribArray(0);
            executor.drawArrays(GL_TRIANGLES, 0, 3);
            assertEquals(1, sink.draws.size(), "the draw reaches the sink");
            assertEquals(RenderStateKey.CULL_OFF,
                    sink.draws.get(0).state().renderState().cullMode(),
                    "the excursion's draw state carries the raw call's cull disable");
        } finally {
            DirectGlCaptureEntry.setCapability(GL_BLEND, false);
            mirror.setCullFace(GL_BACK);
            mirror.setCullEnabled(true);
        }
    }

    @Test
    void bufferDataReplacementKeepsTheEarlierDrawsBuffer() {
        DirectGlExecutor executor = new DirectGlExecutor();
        FakeSink sink = new FakeSink();
        executor.setSink(sink);
        executor.useProgram(linkPosOnly(executor));

        int buffer = executor.genBuffers();
        executor.bindBuffer(GL_ARRAY_BUFFER, buffer);
        ByteBuffer dataA = ByteBuffer.allocateDirect(3 * 12).order(ByteOrder.nativeOrder());
        dataA.asFloatBuffer().put(new float[] {1f, 2f, 3f, 4f, 5f, 6f, 7f, 8f, 9f});
        dataA.position(0);
        executor.bufferData(GL_ARRAY_BUFFER, dataA, GL_STATIC_DRAW);
        int vao = executor.genVertexArrays();
        executor.bindVertexArray(vao);
        executor.vertexAttribPointer(0, 3, GL_FLOAT, false, 12, 0);
        executor.enableVertexAttribArray(0);

        executor.drawArrays(GL_TRIANGLES, 0, 3);
        assertEquals(1, sink.draws.size());
        VertexBindingSpan first = sink.draws.get(0).vertices();
        ByteBuffer firstBuffer = sink.bufferBytes.get(first.bufferHandle());
        byte[] firstContent = content(firstBuffer);
        assertTrue(Arrays.equals(content(dataA), firstContent),
                "the first draw's buffer holds the first upload");

        // Orphaning: the same GL buffer receives a whole new content, then draws again.
        ByteBuffer dataB = ByteBuffer.allocateDirect(3 * 12).order(ByteOrder.nativeOrder());
        dataB.asFloatBuffer().put(new float[] {9f, 8f, 7f, 6f, 5f, 4f, 3f, 2f, 1f});
        dataB.position(0);
        executor.bindBuffer(GL_ARRAY_BUFFER, buffer);
        executor.bufferData(GL_ARRAY_BUFFER, dataB, GL_STATIC_DRAW);
        executor.drawArrays(GL_TRIANGLES, 0, 3);
        assertEquals(2, sink.draws.size());

        VertexBindingSpan second = sink.draws.get(1).vertices();
        assertNotEquals(first.bufferHandle(), second.bufferHandle(),
                "a content replacement allocates a fresh sink buffer instead of "
                        + "rewriting the one the earlier draw still reads");
        assertArrayEquals(content(dataB), content(sink.bufferBytes.get(second.bufferHandle())),
                "the second draw reads the second upload");
        assertArrayEquals(firstContent, content(firstBuffer),
                "the first draw's buffer still holds the first upload at frame end");
    }

    @Test
    void consecutiveRepackDrawsDoNotOverwriteEachOther() {
        DirectGlExecutor executor = new DirectGlExecutor();
        FakeSink sink = new FakeSink();
        executor.setSink(sink);
        executor.useProgram(linkPosColorUv(executor));
        int buffer = posUvColorVao(executor, posUvColorData(10));

        executor.drawArrays(GL_TRIANGLES, 0, 4);
        assertEquals(1, sink.draws.size());
        VertexBindingSpan first = sink.draws.get(0).vertices();
        ByteBuffer firstBuffer = sink.bufferBytes.get(first.bufferHandle());
        byte[] firstContent = sliceContent(firstBuffer, first);

        executor.bindBuffer(GL_ARRAY_BUFFER, buffer);
        executor.bufferData(GL_ARRAY_BUFFER, posUvColorData(100), GL_STATIC_DRAW);
        executor.drawArrays(GL_TRIANGLES, 0, 4);
        assertEquals(2, sink.draws.size());

        // The seat-3 invariant in its stream-ring form (R4-17): both repacks land
        // in the one ring buffer, and what keeps the second from rewriting the
        // first draw's vertices is the offset separation, not a buffer each.
        VertexBindingSpan second = sink.draws.get(1).vertices();
        assertEquals(first.bufferHandle(), second.bufferHandle(),
                "both repacks land in the one stream ring buffer");
        assertNotEquals(first.offsetBytes(), second.offsetBytes(),
                "the ring separates the two draws by offset; a shared slice "
                        + "would let the second draw rewrite the first draw's vertices");
        assertArrayEquals(firstContent, sliceContent(firstBuffer, first),
                "the first repack's bytes survive the second repack");
        ByteBuffer streamed = sink.bufferBytes.get(second.bufferHandle()).duplicate()
                .order(ByteOrder.nativeOrder());
        assertEquals(100, streamed.get((int) second.offsetBytes() + 12) & 0xFF,
                "the second repack carries the second upload's colour");
    }
}
