package org.soutalab.facet.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.glcompat.VertexBindingSpan;

/**
 * The stream ring's allocation contract (R4-17). The shape this replaces created
 * one sink buffer per streamed upload - a vkCreateBuffer plus a fresh slab
 * allocation (64KiB minimum) on every repacked draw - and retired it on the next
 * upload. The ring keeps the invariant that shape existed for (glprobe seat 3:
 * two streamed draws in one frame must never share bytes, because a draw reads
 * its bytes at frame execution time) while removing the per-draw churn: slices
 * are bump-allocated at disjoint offsets in one ring buffer per stream kind, a
 * slice is never reused for the ring's whole life, and a ring that fills up is
 * retired whole and replaced by a larger one.
 */
final class DirectGlStreamRingContractTest {

    private static final int GL_ARRAY_BUFFER = 0x8892;
    private static final int GL_STATIC_DRAW = 0x88E4;
    private static final int GL_FLOAT = 0x1406;
    private static final int GL_UNSIGNED_BYTE = 0x1401;
    private static final int GL_TRIANGLES = 0x0004;
    private static final int GL_VERTEX_SHADER = 0x8B31;
    private static final int GL_FRAGMENT_SHADER = 0x8B30;
    private static final int GL_LINK_STATUS = 0x8B82;

    @Test
    void manyStreamedDrawsShareOneRingBuffer() {
        DirectGlExecutorTest.FakeSink sink = new DirectGlExecutorTest.FakeSink();
        DirectGlExecutor executor = executorWith(sink);
        executor.useProgram(linkProgram(executor));
        bindParticles(executor, 4);

        long createsBefore = sink.nextBuffer;
        int draws = 6;
        for (int i = 0; i < draws; i++) {
            executor.drawArrays(GL_TRIANGLES, 0, 3);
        }
        assertEquals(0, executor.droppedDraws(), "no streamed draw is dropped");
        assertEquals(draws, sink.draws.size());
        assertEquals(createsBefore + 1, sink.nextBuffer,
                "six streamed draws create exactly one sink buffer: the vertex ring");

        VertexBindingSpan first = sink.draws.get(0).vertices();
        for (int i = 0; i < draws; i++) {
            VertexBindingSpan span = sink.draws.get(i).vertices();
            assertEquals(first.bufferHandle(), span.bufferHandle(),
                    "draw " + i + " streams into the one ring buffer");
            assertEquals(i * 256L, span.offsetBytes(),
                    "draw " + i + "'s slice sits at the next aligned bump offset");
        }
        // The first draw's slice still holds its own bytes after five more
        // uploads landed past it - the seat-3 invariant in ring form.
        ByteBuffer ring = sink.bufferBytes.get(first.bufferHandle());
        for (int v = 0; v < 3; v++) {
            for (int i = 0; i < 24; i++) {
                assertEquals(particleByte(v, i), ring.get((int) first.offsetBytes() + v * 24 + i),
                        "first draw vertex " + v + " packed byte " + i + " survives");
            }
        }
    }

    @Test
    void oversizedUploadRotatesTheRing() {
        DirectGlExecutorTest.FakeSink sink = new DirectGlExecutorTest.FakeSink();
        DirectGlExecutor executor = executorWith(sink);
        executor.useProgram(linkProgram(executor));
        bindParticles(executor, 4);
        executor.drawArrays(GL_TRIANGLES, 0, 3);
        VertexBindingSpan small = sink.draws.get(0).vertices();

        // A 3000-vertex repack needs 72,000 bytes - more than the first ring's
        // 64KiB - so the claim retires the ring whole and starts a larger one.
        bindParticles(executor, 3000);
        executor.drawArrays(GL_TRIANGLES, 0, 3000);
        assertEquals(0, executor.droppedDraws(), "the oversized draw is not dropped");
        VertexBindingSpan big = sink.draws.get(1).vertices();
        assertNotEquals(small.bufferHandle(), big.bufferHandle(),
                "the oversized upload rotates to a fresh ring buffer");
        assertEquals(0L, big.offsetBytes(), "the fresh ring starts at offset zero");
        assertTrue(!sink.bufferBytes.containsKey(small.bufferHandle()),
                "the retired ring is destroyed, not kept alongside");

        // The next small draw continues in the rotated ring, past the big slice.
        executor.drawArrays(GL_TRIANGLES, 0, 3);
        VertexBindingSpan after = sink.draws.get(2).vertices();
        assertEquals(big.bufferHandle(), after.bufferHandle(),
                "the next draw continues in the rotated ring");
        assertTrue(after.offsetBytes() > big.offsetBytes(),
                "the next draw's slice sits past the oversized slice");
    }

    // -- helpers ----------------------------------------------------------------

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

    /**
     * One VAO carrying the particle layout of {@link DirectGlRepackContractTest}
     * (32-byte records: position at 0, colour at 12, texcoord at 16, tail
     * padding) - the non-canonical layout forces the repack on every draw.
     */
    private static void bindParticles(DirectGlExecutor executor, int vertices) {
        int vao = executor.genVertexArrays();
        executor.bindVertexArray(vao);
        int buffer = executor.genBuffers();
        executor.bindBuffer(GL_ARRAY_BUFFER, buffer);
        ByteBuffer particles = ByteBuffer.allocateDirect(vertices * 32)
                .order(ByteOrder.nativeOrder());
        for (int v = 0; v < vertices; v++) {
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
    }

    /** The packed byte the repack must produce for vertex {@code v}, slot byte {@code i}. */
    private static byte particleByte(int v, int i) {
        ByteBuffer one = ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder());
        one.putFloat(0, v * 10f + 1f);
        one.putFloat(4, v * 10f + 2f);
        one.putFloat(8, v * 10f + 3f);
        for (int c = 0; c < 4; c++) {
            one.put(12 + c, (byte) (v * 10 + 4 + c));
        }
        one.putFloat(16, v + 0.5f);
        one.putFloat(20, v + 0.25f);
        return one.get(i);
    }
}
