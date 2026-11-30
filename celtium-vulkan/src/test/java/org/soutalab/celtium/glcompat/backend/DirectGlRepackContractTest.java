package org.soutalab.celtium.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.soutalab.celtium.core.glcompat.PrimitiveTopology;
import org.soutalab.celtium.core.glcompat.VertexBindingSpan;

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
        for (int i = 0; i < 3 * 24; i++) {
            assertEquals(expected.get(i), written.get(i),
                    "packed byte " + i + " comes from the 32-byte-strided source");
        }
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
        for (int v = 0; v < 3; v++) {
            for (int i = 0; i < 12; i++) {
                assertEquals(positionData.get(v * 12 + i), written.get(v * 20 + i),
                        "vertex " + v + " position byte " + i);
            }
            for (int i = 0; i < 8; i++) {
                assertEquals(texcoordData.get(48 + v * 8 + i), written.get(v * 20 + 12 + i),
                        "vertex " + v + " texcoord byte " + i + " comes from offset 48, not 0");
            }
        }
    }
}
