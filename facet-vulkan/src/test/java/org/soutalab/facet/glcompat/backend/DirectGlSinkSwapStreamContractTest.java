package org.soutalab.facet.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.glcompat.IndexSpan;
import org.soutalab.facet.core.glcompat.VertexBindingSpan;

/**
 * The draw assembler's streamed-upload buffers across a sink swap (side finding of
 * the checker byte-order lane, 2026-11-30). {@code streamVertexSinkId} /
 * {@code streamIndexSinkId} are handles issued by whichever sink was connected when
 * the previous streamed draw ran. The next streamed draw's
 * {@code freshStreamBuffer} creates its fresh buffer on the CURRENT sink and then
 * retires the remembered handle against that same sink - so after a swap, the
 * retire aims at the new sink's numbering. When the new sink renumbers from the
 * same start, the remembered handle is the fresh buffer itself: the destroy eats
 * it and the write that follows silently lands nowhere, leaving the span's bytes
 * missing (this is what turned {@code DirectGlTexcoordStreamingContractTest} red
 * in run 46375903000 when the byte-order class first ran before it). Production
 * connects one sink for the process lifetime, so the stale handles only ever bit
 * across test-class sink swaps; the byte-order lane's workaround was test hygiene
 * (handing the ids back at zero by reflection).
 *
 * <p>The contract pinned here is the permanent fix: {@code DirectGlRuntime.setSink}
 * forgets both ids when the sink actually changes. The drive is the real path on a
 * fresh executor (the {@link DirectGlRepackContractTest} harness shape): a
 * non-canonical particle layout forces the repack, an indexed draw streams both
 * the vertex and the index buffer, and the second sink's counter is set to
 * reissue the stale vertex handle to its first stream create - the exact
 * collision - so the post-swap draw only lands if the stale handles were
 * forgotten. A third draw on the same sink pins that normal same-sink retirement
 * (each streamed upload retiring the previous one) is unchanged.
 */
final class DirectGlSinkSwapStreamContractTest {

    private static final int GL_ARRAY_BUFFER = 0x8892;
    private static final int GL_ELEMENT_ARRAY_BUFFER = 0x8893;
    private static final int GL_STATIC_DRAW = 0x88E4;
    private static final int GL_FLOAT = 0x1406;
    private static final int GL_UNSIGNED_BYTE = 0x1401;
    private static final int GL_UNSIGNED_SHORT = 0x1403;
    private static final int GL_TRIANGLES = 0x0004;
    private static final int GL_VERTEX_SHADER = 0x8B31;
    private static final int GL_FRAGMENT_SHADER = 0x8B30;
    private static final int GL_LINK_STATUS = 0x8B82;

    private static final short[] INDICES = {0, 1, 2, 2, 3, 0};

    @Test
    void streamedDrawsSurviveASinkSwap() throws Exception {
        DirectGlExecutorTest.FakeSink sinkA = new DirectGlExecutorTest.FakeSink();
        DirectGlExecutor executor = new DirectGlExecutor();
        executor.setSink(sinkA);
        executor.useProgram(linkProgram(executor));
        bindParticleQuad(executor);

        executor.drawElements(GL_TRIANGLES, INDICES.length, GL_UNSIGNED_SHORT, 0L);
        assertEquals(0, executor.droppedDraws(), "the first draw is not dropped");
        assertEquals(1, sinkA.draws.size(), "exactly one draw reaches sink A");
        assertStreamLanded(sinkA, sinkA.draws.get(0));
        long staleVertex = streamSinkId(executor, "streamVertexSinkId");
        long staleIndex = streamSinkId(executor, "streamIndexSinkId");
        assertTrue(staleVertex != 0L && staleIndex != 0L,
                "the first draw streamed through both stream buffers");

        // The swap: sink B renumbers so that its first stream create reissues the
        // stale vertex handle (and the create after it the stale index handle) -
        // the collision shape. setSink must forget both handles at the swap.
        DirectGlExecutorTest.FakeSink sinkB = new DirectGlExecutorTest.FakeSink();
        sinkB.nextBuffer = staleVertex;
        executor.setSink(sinkB);
        assertEquals(0L, streamSinkId(executor, "streamVertexSinkId"),
                "the swap forgets the vertex stream handle");
        assertEquals(0L, streamSinkId(executor, "streamIndexSinkId"),
                "the swap forgets the index stream handle");
        executor.useProgram(linkProgram(executor));

        executor.drawElements(GL_TRIANGLES, INDICES.length, GL_UNSIGNED_SHORT, 0L);
        assertEquals(0, executor.droppedDraws(), "the post-swap draw is not dropped");
        assertEquals(1, sinkB.draws.size(), "exactly one draw reaches sink B");
        // Before the fix, freshStreamBuffer destroyed both fresh buffers under
        // their stale numbers and the writes landed nowhere: these are null.
        assertStreamLanded(sinkB, sinkB.draws.get(0));

        // Same-sink retirement is unchanged: a third draw on sink B retires the
        // second draw's stream buffers and lands its own.
        executor.drawElements(GL_TRIANGLES, INDICES.length, GL_UNSIGNED_SHORT, 0L);
        assertEquals(0, executor.droppedDraws(), "the third draw is not dropped");
        assertEquals(2, sinkB.draws.size(), "the third draw reaches sink B");
        DirectGlExecutorTest.FakeSink.Draw second = sinkB.draws.get(0);
        assertFalse(sinkB.bufferBytes.containsKey(second.vertices().bufferHandle()),
                "the third draw retires the second draw's vertex stream buffer");
        assertFalse(sinkB.bufferBytes.containsKey(second.indices().bufferHandle()),
                "the third draw retires the second draw's index stream buffer");
        assertStreamLanded(sinkB, sinkB.draws.get(1));
    }

    // -- helpers ----------------------------------------------------------------

    /** The draw's streamed vertex and index bytes are present in the sink, intact. */
    private static void assertStreamLanded(DirectGlExecutorTest.FakeSink sink,
                                           DirectGlExecutorTest.FakeSink.Draw draw) {
        VertexBindingSpan span = draw.vertices();
        assertEquals(24, span.strideBytes(), "the repack packs the particle layout at 24");
        assertEquals(4, span.vertexCount());
        ByteBuffer vertices = sink.bufferBytes.get(span.bufferHandle());
        assertNotNull(vertices, "the sink holds the streamed vertex bytes");
        ByteBuffer source = particleVertices();
        for (int v = 0; v < 4; v++) {
            for (int i = 0; i < 24; i++) {
                assertEquals(source.get(v * 32 + i), vertices.get(v * 24 + i),
                        "vertex " + v + " packed byte " + i);
            }
        }
        IndexSpan indices = draw.indices();
        assertNotNull(indices, "the indexed draw carries a streamed index span");
        ByteBuffer indexBytes = sink.bufferBytes.get(indices.bufferHandle());
        assertNotNull(indexBytes, "the sink holds the streamed index bytes");
        for (int i = 0; i < INDICES.length; i++) {
            assertEquals(INDICES[i], indexBytes.getShort(i * 2), "streamed index " + i);
        }
    }

    private static long streamSinkId(DirectGlExecutor executor, String fieldName) throws Exception {
        Field runtimeField = DirectGlExecutor.class.getDeclaredField("runtime");
        runtimeField.setAccessible(true);
        DirectGlRuntime runtime = (DirectGlRuntime) runtimeField.get(executor);
        Field field = DirectGlDrawAssembler.class.getDeclaredField(fieldName);
        field.setAccessible(true);
        return field.getLong(runtime.drawAssembler);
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
     * (32-byte records: position at 0, colour at 12, texcoord at 16, tail padding)
     * plus an element buffer - the non-canonical layout forces the repack and the
     * indexed draw streams the indices, so one draw exercises both stream buffers.
     */
    private static void bindParticleQuad(DirectGlExecutor executor) {
        int vao = executor.genVertexArrays();
        executor.bindVertexArray(vao);
        int buffer = executor.genBuffers();
        executor.bindBuffer(GL_ARRAY_BUFFER, buffer);
        executor.bufferData(GL_ARRAY_BUFFER, particleVertices(), GL_STATIC_DRAW);
        executor.vertexAttribPointer(0, 3, GL_FLOAT, false, 32, 0);
        executor.enableVertexAttribArray(0);
        executor.vertexAttribPointer(1, 4, GL_UNSIGNED_BYTE, true, 32, 12);
        executor.enableVertexAttribArray(1);
        executor.vertexAttribPointer(2, 2, GL_FLOAT, false, 32, 16);
        executor.enableVertexAttribArray(2);

        int elements = executor.genBuffers();
        executor.bindBuffer(GL_ELEMENT_ARRAY_BUFFER, elements);
        ByteBuffer indices = ByteBuffer.allocateDirect(INDICES.length * 2)
                .order(ByteOrder.nativeOrder());
        indices.asShortBuffer().put(INDICES);
        executor.bufferData(GL_ELEMENT_ARRAY_BUFFER, indices, GL_STATIC_DRAW);
    }

    /** Four particle records of 32 bytes; the packed form is each record's first 24. */
    private static ByteBuffer particleVertices() {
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
        return particles;
    }
}
