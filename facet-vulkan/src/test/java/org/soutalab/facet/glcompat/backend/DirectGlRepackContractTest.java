package org.soutalab.facet.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.lwjgl.vulkan.VK10;
import org.soutalab.facet.core.glcompat.DirectGlVulkanSink.AttribDesc;
import org.soutalab.facet.core.glcompat.PrimitiveTopology;
import org.soutalab.facet.core.glcompat.VertexBindingSpan;

/**
 * The draw assembler's repack contract for the client-memory draw family the rewrite
 * regression audit (2026-11-30) found detector-less: pre-0.3 fixes whose descendant is
 * this repack - the boundary-checked, drop-counting re-pack of non-canonical attribute
 * arrangements into the canonical stream.
 * <p>
 * The particle case (pre02 row T2, 0.2.1): a mod particle layout is a 32-byte record
 * whose attributes sum to fewer bytes (position 12 + colour 4 + texcoord 8 = 24, the
 * rest tail padding). The 0.2.1-era failure read such a layout at the wrong stride and
 * drew garbage; the descendant contract is that the repack reads each vertex at the
 * layout's real 32-byte stride and packs the attributes compactly, byte for byte.
 * <p>
 * The split-array case (pre02 rows X3/X6, 0.1.4-rc.1/2): attributes living in separate
 * buffers, one of them at a nonzero buffer offset. The rc.2 failure read a VBO pointer
 * as a client-memory address (SIGSEGV); at this seat the structural descendant is that
 * the assembler only ever reads buffer shadows, at the recorded offset - a small offset
 * value is an offset, never an address. The bytes asserted here are the ones behind
 * offset 48, past a garbage prefix that an address-0 misread would surface instead.
 */
final class DirectGlRepackContractTest {

    private static final int GL_ARRAY_BUFFER = 0x8892;
    private static final int GL_STATIC_DRAW = 0x88E4;
    private static final int GL_FLOAT = 0x1406;
    private static final int GL_UNSIGNED_BYTE = 0x1401;
    private static final int GL_BYTE = 0x1400;
    private static final int GL_TRIANGLES = 0x0004;
    private static final int GL_VERTEX_SHADER = 0x8B31;
    private static final int GL_FRAGMENT_SHADER = 0x8B30;
    private static final int GL_LINK_STATUS = 0x8B82;

    private static DirectGlExecutor executorWith(DirectGlExecutorTest.FakeSink sink) {
        DirectGlExecutor executor = new DirectGlExecutor();
        executor.setSink(sink);
        return executor;
    }

    private static int linkProgram(DirectGlExecutor executor) {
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
        return program;
    }

    @Test
    void particleLayoutRepacksFromItsRealStride() {
        DirectGlExecutorTest.FakeSink sink = new DirectGlExecutorTest.FakeSink();
        DirectGlExecutor executor = executorWith(sink);
        executor.useProgram(linkProgram(executor));

        int vao = executor.genVertexArrays();
        executor.bindVertexArray(vao);
        int buffer = executor.genBuffers();
        executor.bindBuffer(GL_ARRAY_BUFFER, buffer);
        // Four particle records of 32 bytes: position (3 floats) at 0, colour (4 bytes)
        // at 12, texcoord (2 floats) at 16, then 8 bytes of tail padding (0xEE) that no
        // attribute reads - the packed form must not contain them.
        ByteBuffer particles = ByteBuffer.allocateDirect(4 * 32).order(ByteOrder.nativeOrder());
        for (int v = 0; v < 4; v++) {
            int base = v * 32;
            particles.putFloat(base, v * 10f + 1f);
            particles.putFloat(base + 4, v * 10f + 2f);
            particles.putFloat(base + 8, v * 10f + 3f);
            for (int c = 0; c < 4; c++) {
                particles.put(base + 12 + c, (byte) (v * 10 + 4 + c));
            }
            particles.putFloat(base + 16, v + 0.5f);
            particles.putFloat(base + 20, v + 0.25f);
            for (int p = 24; p < 32; p++) {
                particles.put(base + p, (byte) 0xEE);
            }
        }
        executor.bufferData(GL_ARRAY_BUFFER, particles, GL_STATIC_DRAW);
        executor.vertexAttribPointer(0, 3, GL_FLOAT, false, 32, 0);
        executor.enableVertexAttribArray(0);
        executor.vertexAttribPointer(1, 4, GL_UNSIGNED_BYTE, true, 32, 12);
        executor.enableVertexAttribArray(1);
        executor.vertexAttribPointer(2, 2, GL_FLOAT, false, 32, 16);
        executor.enableVertexAttribArray(2);

        executor.drawArrays(GL_TRIANGLES, 0, 3);

        assertEquals(0, executor.droppedDraws(), "the particle draw is not dropped");
        assertEquals(1, sink.draws.size());
        DirectGlExecutorTest.FakeSink.Draw draw = sink.draws.get(0);
        assertEquals(PrimitiveTopology.TRIANGLES, draw.state().topology());
        VertexBindingSpan span = draw.vertices();
        assertEquals(24, span.strideBytes(),
                "the repack packs position + colour + texcoord compactly (12 + 4 + 8)");
        assertEquals(3, span.vertexCount());
        ByteBuffer written = sink.bufferBytes.get(span.bufferHandle());
        // The expected stream: the same three vertices read at the source's 32-byte
        // stride, packed at 24 - a stride mix-up in either direction changes these bytes.
        ByteBuffer expected = ByteBuffer.allocateDirect(3 * 24).order(ByteOrder.nativeOrder());
        for (int v = 0; v < 3; v++) {
            int src = v * 32;
            int dst = v * 24;
            for (int i = 0; i < 24; i++) {
                expected.put(dst + i, particles.get(src + i));
            }
        }
        int streamBase = (int) span.offsetBytes();
        for (int i = 0; i < 3 * 24; i++) {
            assertEquals(expected.get(i), written.get(streamBase + i),
                    "packed byte " + i + " comes from the 32-byte-strided source");
        }
    }

    /**
     * The fixed-function layout whose bytes sum to 27 (position 12 + colour 4 +
     * texcoord 8 + a 3-byte normal at 24): packed tight, the stride is 27, and every
     * float attribute of every vertex after the first reads at an address that is
     * not a multiple of four - VUID-10390, the repack half of the DrawIndexed family
     * (PACK-DRAWINDEXED-FAMILY-DIAGNOSIS-2026-11-30). The guest arrangement packs
     * exactly, so before the fix it was handed over as-is; the contract now is that
     * it repacks into padded slots: stride 28, the normal's format widened to fill
     * its 4-byte slot, the pad byte zero, every real byte unmoved.
     */
    @Test
    void fixedFunctionStride27RepacksToAligned28() {
        DirectGlExecutorTest.FakeSink sink = new DirectGlExecutorTest.FakeSink();
        DirectGlExecutor executor = executorWith(sink);
        executor.useProgram(linkProgram(executor));

        int vao = executor.genVertexArrays();
        executor.bindVertexArray(vao);
        int buffer = executor.genBuffers();
        executor.bindBuffer(GL_ARRAY_BUFFER, buffer);
        ByteBuffer vertices = ByteBuffer.allocateDirect(3 * 27).order(ByteOrder.nativeOrder());
        for (int v = 0; v < 3; v++) {
            int base = v * 27;
            vertices.putFloat(base, v * 10f + 1f);
            vertices.putFloat(base + 4, v * 10f + 2f);
            vertices.putFloat(base + 8, v * 10f + 3f);
            for (int c = 0; c < 4; c++) {
                vertices.put(base + 12 + c, (byte) (v * 10 + 4 + c));
            }
            vertices.putFloat(base + 16, v + 0.5f);
            vertices.putFloat(base + 20, v + 0.25f);
            vertices.put(base + 24, (byte) (100 + v));
            vertices.put(base + 25, (byte) (50 + v));
            vertices.put(base + 26, (byte) (-60 - v));
        }
        executor.bufferData(GL_ARRAY_BUFFER, vertices, GL_STATIC_DRAW);
        executor.vertexAttribPointer(0, 3, GL_FLOAT, false, 27, 0);
        executor.enableVertexAttribArray(0);
        executor.vertexAttribPointer(1, 4, GL_UNSIGNED_BYTE, true, 27, 12);
        executor.enableVertexAttribArray(1);
        executor.vertexAttribPointer(2, 2, GL_FLOAT, false, 27, 16);
        executor.enableVertexAttribArray(2);
        executor.vertexAttribPointer(3, 3, GL_BYTE, true, 27, 24);
        executor.enableVertexAttribArray(3);

        executor.drawArrays(GL_TRIANGLES, 0, 3);

        assertEquals(0, executor.droppedDraws(), "the fixed-function draw is not dropped");
        assertEquals(1, sink.draws.size());
        VertexBindingSpan span = sink.draws.get(0).vertices();
        assertEquals(28, span.strideBytes(),
                "the repack pads the 27-byte vertex to a 4-byte-aligned stride");
        AttribDesc[] layout = span.attribs();
        assertEquals(4, layout.length);
        assertEquals(VK10.VK_FORMAT_R32G32B32_SFLOAT, layout[0].vkFormat(), "position stays float3");
        assertEquals(VK10.VK_FORMAT_R8G8B8A8_UNORM, layout[1].vkFormat(), "colour stays 4 bytes");
        assertEquals(VK10.VK_FORMAT_R32G32_SFLOAT, layout[2].vkFormat(), "texcoord stays float2");
        assertEquals(VK10.VK_FORMAT_R8G8B8A8_SNORM, layout[3].vkFormat(),
                "the 3-byte normal's format widens to fill its padded 4-byte slot");
        ByteBuffer written = sink.bufferBytes.get(span.bufferHandle());
        int streamBase = (int) span.offsetBytes();
        for (int v = 0; v < 3; v++) {
            for (int i = 0; i < 27; i++) {
                assertEquals(vertices.get(v * 27 + i), written.get(streamBase + v * 28 + i),
                        "vertex " + v + " byte " + i + " is unmoved by the padding");
            }
            assertEquals(0, written.get(streamBase + v * 28 + 27),
                    "vertex " + v + " pad byte is zero");
        }
    }

    /**
     * The other side of the legality gate: a tight arrangement that already
     * satisfies the alignment rule (stride 24, every float offset a multiple of
     * four) keeps the canonical fast path - the span names the guest's own buffer
     * at its own stride, no stream buffer is written.
     */
    @Test
    void alignedTightLayoutStaysCanonical() {
        DirectGlExecutorTest.FakeSink sink = new DirectGlExecutorTest.FakeSink();
        DirectGlExecutor executor = executorWith(sink);
        executor.useProgram(linkProgram(executor));

        int vao = executor.genVertexArrays();
        executor.bindVertexArray(vao);
        int buffer = executor.genBuffers();
        executor.bindBuffer(GL_ARRAY_BUFFER, buffer);
        ByteBuffer vertices = ByteBuffer.allocateDirect(3 * 24).order(ByteOrder.nativeOrder());
        for (int v = 0; v < 3; v++) {
            int base = v * 24;
            vertices.putFloat(base, v * 10f + 1f);
            vertices.putFloat(base + 4, v * 10f + 2f);
            vertices.putFloat(base + 8, v * 10f + 3f);
            for (int c = 0; c < 4; c++) {
                vertices.put(base + 12 + c, (byte) (v * 10 + 4 + c));
            }
            vertices.putFloat(base + 16, v + 0.5f);
            vertices.putFloat(base + 20, v + 0.25f);
        }
        executor.bufferData(GL_ARRAY_BUFFER, vertices, GL_STATIC_DRAW);
        assertEquals(1, sink.bufferBytes.size(), "one guest buffer exists before the draw");
        long guestHandle = sink.bufferBytes.keySet().iterator().next();
        executor.vertexAttribPointer(0, 3, GL_FLOAT, false, 24, 0);
        executor.enableVertexAttribArray(0);
        executor.vertexAttribPointer(1, 4, GL_UNSIGNED_BYTE, true, 24, 12);
        executor.enableVertexAttribArray(1);
        executor.vertexAttribPointer(2, 2, GL_FLOAT, false, 24, 16);
        executor.enableVertexAttribArray(2);

        executor.drawArrays(GL_TRIANGLES, 0, 3);

        assertEquals(0, executor.droppedDraws(), "the aligned draw is not dropped");
        assertEquals(1, sink.draws.size());
        VertexBindingSpan span = sink.draws.get(0).vertices();
        assertEquals(guestHandle, span.bufferHandle(),
                "the canonical span names the guest buffer itself, not a stream copy");
        assertEquals(24, span.strideBytes(), "the canonical stride is the guest's own");
        assertEquals(1, sink.bufferBytes.size(), "no stream buffer was created");
    }

    @Test
    void splitArrayRepackReadsTheRecordedBufferOffset() {
        DirectGlExecutorTest.FakeSink sink = new DirectGlExecutorTest.FakeSink();
        DirectGlExecutor executor = executorWith(sink);
        executor.useProgram(linkProgram(executor));

        int vao = executor.genVertexArrays();
        executor.bindVertexArray(vao);
        int positions = executor.genBuffers();
        executor.bindBuffer(GL_ARRAY_BUFFER, positions);
        ByteBuffer positionData = ByteBuffer.allocateDirect(3 * 12).order(ByteOrder.nativeOrder());
        positionData.asFloatBuffer().put(new float[] {1f, 2f, 3f, 4f, 5f, 6f, 7f, 8f, 9f});
        executor.bufferData(GL_ARRAY_BUFFER, positionData, GL_STATIC_DRAW);
        executor.vertexAttribPointer(0, 3, GL_FLOAT, false, 12, 0);
        executor.enableVertexAttribArray(0);

        int texcoords = executor.genBuffers();
        executor.bindBuffer(GL_ARRAY_BUFFER, texcoords);
        // The texcoord attribute lives at offset 48 of its own buffer, behind a garbage
        // prefix: the offset is a byte offset into this buffer, and only the bytes from
        // 48 on may be read as texcoords.
        ByteBuffer texcoordData = ByteBuffer.allocateDirect(48 + 3 * 8).order(ByteOrder.nativeOrder());
        for (int i = 0; i < 48; i++) {
            texcoordData.put(i, (byte) 0x77);
        }
        texcoordData.putFloat(48, 0.5f);
        texcoordData.putFloat(52, 0.25f);
        texcoordData.putFloat(56, 0.75f);
        texcoordData.putFloat(60, 0.5f);
        texcoordData.putFloat(64, 1.0f);
        texcoordData.putFloat(68, 0.75f);
        executor.bufferData(GL_ARRAY_BUFFER, texcoordData, GL_STATIC_DRAW);
        executor.vertexAttribPointer(1, 2, GL_FLOAT, false, 8, 48);
        executor.enableVertexAttribArray(1);

        executor.drawArrays(GL_TRIANGLES, 0, 3);

        assertEquals(0, executor.droppedDraws(), "the split-array draw is not dropped");
        assertEquals(1, sink.draws.size());
        VertexBindingSpan span = sink.draws.get(0).vertices();
        assertEquals(20, span.strideBytes(), "position (12) + texcoord (8) packed");
        assertEquals(3, span.vertexCount());
        ByteBuffer written = sink.bufferBytes.get(span.bufferHandle());
        int streamBase = (int) span.offsetBytes();
        for (int v = 0; v < 3; v++) {
            for (int i = 0; i < 12; i++) {
                assertEquals(positionData.get(v * 12 + i), written.get(streamBase + v * 20 + i),
                        "vertex " + v + " position byte " + i);
            }
            for (int i = 0; i < 8; i++) {
                assertEquals(texcoordData.get(48 + v * 8 + i),
                        written.get(streamBase + v * 20 + 12 + i),
                        "vertex " + v + " texcoord byte " + i + " comes from offset 48, not 0");
            }
        }
    }
}
