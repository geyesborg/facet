package org.soutalab.facet.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.glcompat.IndexSpan;
import org.soutalab.facet.core.glcompat.VertexBindingSpan;
import org.soutalab.facet.glcompat.capture.ModProfileCensus;

/**
 * The indirect-decode contract behind fp2 rerun #11 (2026-12-01): the surface
 * routing delivered fp2's multipass indirect draws to the sink, and 281,750 of
 * them dropped at decode - 280,700 as {@code nonpositive_count}, 1,050 as
 * {@code repack_failed}. Both families are pinned here in fp2's actual shapes,
 * derived from the fp2 jar's bytecode and shaders, not from the drop totals.
 * <p>
 * The sparse-array shape: fp2's {@code MultidrawIndirectMultipassDrawElements
 * CommandBuffer} issues {@code glMultiDrawElementsIndirect(mode, type,
 * indirect = pass * 20, drawcount = capacity, stride = 20 * passes)} on every
 * draw - the drawcount is the slot array's full capacity, unoccupied slots hold
 * a zeroed command (count 0, instanceCount 1, baseInstance = slot), and GPU
 * frustum culling (the run's config had it on) only toggles instanceCount in
 * place via its selection compute shader; it never compacts the array. A
 * zero-count indirect command is therefore a defined no-op the guest relies
 * on, and the decoder must skip it without a drop and without a profile
 * Breach. A negative decoded count (an unsigned value above 2^31) is corrupt
 * data and still drops.
 * <p>
 * The baseVertex shape: fp2's bake storage builds each command with
 * {@code baseVertex} = the tile's vertex base in the shared interleaved buffer
 * (nonzero for every tile but the first) over tile-local indices. On the
 * repack path the source range the draw reads is the index span shifted by
 * baseVertex; the repack must copy and bounds-check exactly that range, with
 * the streamed indices rebased by the span start and a vertex offset of 0.
 */
final class DirectGlIndirectDecodeContractTest {

    private static final int GL_ARRAY_BUFFER = 0x8892;
    private static final int GL_ELEMENT_ARRAY_BUFFER = 0x8893;
    private static final int GL_DRAW_INDIRECT_BUFFER = 0x8F3F;
    private static final int GL_STATIC_DRAW = 0x88E4;
    private static final int GL_FLOAT = 0x1406;
    private static final int GL_UNSIGNED_INT = 0x1405;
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

    /** One float3 attribute over {@code vertices} vertices, plus the given uint index buffer. */
    private static void bindSimpleGeometry(DirectGlExecutor executor, int vertices, int[] indices) {
        int vao = executor.genVertexArrays();
        executor.bindVertexArray(vao);
        int buffer = executor.genBuffers();
        executor.bindBuffer(GL_ARRAY_BUFFER, buffer);
        ByteBuffer data = ByteBuffer.allocateDirect(vertices * 12).order(ByteOrder.nativeOrder());
        for (int v = 0; v < vertices; v++) {
            data.putFloat(v * 12, v * 10f + 1f);
            data.putFloat(v * 12 + 4, v * 10f + 2f);
            data.putFloat(v * 12 + 8, v * 10f + 3f);
        }
        executor.bufferData(GL_ARRAY_BUFFER, data, GL_STATIC_DRAW);
        executor.vertexAttribPointer(0, 3, GL_FLOAT, false, 12, 0);
        executor.enableVertexAttribArray(0);
        int element = executor.genBuffers();
        executor.bindBuffer(GL_ELEMENT_ARRAY_BUFFER, element);
        ByteBuffer indexData = ByteBuffer.allocateDirect(indices.length * 4).order(ByteOrder.nativeOrder());
        for (int i = 0; i < indices.length; i++) {
            indexData.putInt(i * 4, indices[i]);
        }
        executor.bufferData(GL_ELEMENT_ARRAY_BUFFER, indexData, GL_STATIC_DRAW);
    }

    private static void putCommand(ByteBuffer commands, int at, int count, int instanceCount,
                                   int firstIndex, int baseVertex, int baseInstance) {
        commands.putInt(at, count);
        commands.putInt(at + 4, instanceCount);
        commands.putInt(at + 8, firstIndex);
        commands.putInt(at + 12, baseVertex);
        commands.putInt(at + 16, baseInstance);
    }

    private static void bindCommands(DirectGlExecutor executor, ByteBuffer commands) {
        int buffer = executor.genBuffers();
        executor.bindBuffer(GL_DRAW_INDIRECT_BUFFER, buffer);
        executor.bufferData(GL_DRAW_INDIRECT_BUFFER, commands, GL_STATIC_DRAW);
    }

    @Test
    void sparseMultidrawIndirectSkipsZeroCountCommands() {
        DirectGlExecutorTest.FakeSink sink = new DirectGlExecutorTest.FakeSink();
        DirectGlExecutor executor = executorWith(sink);
        executor.useProgram(linkProgram(executor));
        bindSimpleGeometry(executor, 8, new int[] {0, 1, 2, 3, 4, 5});
        ModProfileCensus.resetForTest();
        ModProfileCensus.noteFiring("fp2-opengl45");
        try {
            // Six slots at fp2's single-pass stride of 20: four are the zeroed
            // dead slots fp2 leaves in its array, two are live tiles.
            ByteBuffer commands = ByteBuffer.allocateDirect(6 * 20).order(ByteOrder.nativeOrder());
            putCommand(commands, 20, 3, 1, 0, 0, 1);
            putCommand(commands, 60, 3, 1, 3, 0, 3);
            bindCommands(executor, commands);

            executor.multiDrawElementsIndirect(GL_TRIANGLES, GL_UNSIGNED_INT, 0L, 6, 20);

            assertEquals(0, executor.droppedDraws(),
                    "zero-count slots are no-op commands, not dropped draws");
            assertEquals(2, sink.draws.size(), "only the two live commands submit");
            assertEquals(0, ModProfileCensus.breachCount(),
                    "a sparse indirect array charges no profile Breach");
        } finally {
            ModProfileCensus.resetForTest();
        }
    }

    @Test
    void interleavedMultidrawIndirectReadsThePassSlice() {
        DirectGlExecutorTest.FakeSink sink = new DirectGlExecutorTest.FakeSink();
        DirectGlExecutor executor = executorWith(sink);
        executor.useProgram(linkProgram(executor));
        bindSimpleGeometry(executor, 8, new int[] {0, 1, 2});
        // fp2's multipass layout with passes = 2: each slot is 40 bytes, pass p's
        // command at slot * 40 + p * 20, and draw(1) reads indirect = 20 with
        // stride 40. Pass 0 is entirely dead; in pass 1 only slot 1 is live.
        ByteBuffer commands = ByteBuffer.allocateDirect(3 * 40).order(ByteOrder.nativeOrder());
        putCommand(commands, 40 + 20, 3, 1, 0, 0, 1);
        bindCommands(executor, commands);

        executor.multiDrawElementsIndirect(GL_TRIANGLES, GL_UNSIGNED_INT, 20L, 3, 40);

        assertEquals(0, executor.droppedDraws());
        assertEquals(1, sink.draws.size(), "the one live pass-1 command submits");
    }

    @Test
    void sparseMultidrawArraysIndirectSkipsZeroCountCommands() {
        DirectGlExecutorTest.FakeSink sink = new DirectGlExecutorTest.FakeSink();
        DirectGlExecutor executor = executorWith(sink);
        executor.useProgram(linkProgram(executor));
        bindSimpleGeometry(executor, 8, new int[] {0, 1, 2});
        // DrawArraysIndirectCommand is 16 bytes: count, instanceCount, first,
        // firstInstance. Slots 0 and 2 are zeroed; slot 1 is live.
        ByteBuffer commands = ByteBuffer.allocateDirect(3 * 16).order(ByteOrder.nativeOrder());
        commands.putInt(16, 3);
        commands.putInt(20, 1);
        commands.putInt(24, 0);
        commands.putInt(28, 0);
        bindCommands(executor, commands);

        executor.multiDrawArraysIndirect(GL_TRIANGLES, 0L, 3, 16);

        assertEquals(0, executor.droppedDraws(),
                "zero-count slots are no-op commands, not dropped draws");
        assertEquals(1, sink.draws.size(), "only the live command submits");
    }

    /** The split-buffer geometry of the baseVertex tests: 8 distinct vertices per buffer. */
    private static void bindSplitGeometry(DirectGlExecutor executor) {
        int vao = executor.genVertexArrays();
        executor.bindVertexArray(vao);
        int positions = executor.genBuffers();
        executor.bindBuffer(GL_ARRAY_BUFFER, positions);
        ByteBuffer positionData = ByteBuffer.allocateDirect(8 * 12).order(ByteOrder.nativeOrder());
        for (int v = 0; v < 8; v++) {
            positionData.putFloat(v * 12, v * 10f + 1f);
            positionData.putFloat(v * 12 + 4, v * 10f + 2f);
            positionData.putFloat(v * 12 + 8, v * 10f + 3f);
        }
        executor.bufferData(GL_ARRAY_BUFFER, positionData, GL_STATIC_DRAW);
        executor.vertexAttribPointer(0, 3, GL_FLOAT, false, 12, 0);
        executor.enableVertexAttribArray(0);
        int texcoords = executor.genBuffers();
        executor.bindBuffer(GL_ARRAY_BUFFER, texcoords);
        ByteBuffer texcoordData = ByteBuffer.allocateDirect(8 * 8).order(ByteOrder.nativeOrder());
        for (int v = 0; v < 8; v++) {
            texcoordData.putFloat(v * 8, v + 0.5f);
            texcoordData.putFloat(v * 8 + 4, v + 0.25f);
        }
        executor.bufferData(GL_ARRAY_BUFFER, texcoordData, GL_STATIC_DRAW);
        executor.vertexAttribPointer(1, 2, GL_FLOAT, false, 8, 0);
        executor.enableVertexAttribArray(1);
        int element = executor.genBuffers();
        executor.bindBuffer(GL_ELEMENT_ARRAY_BUFFER, element);
        ByteBuffer indexData = ByteBuffer.allocateDirect(3 * 4).order(ByteOrder.nativeOrder());
        indexData.putInt(0, 0);
        indexData.putInt(4, 1);
        indexData.putInt(8, 2);
        executor.bufferData(GL_ELEMENT_ARRAY_BUFFER, indexData, GL_STATIC_DRAW);
    }

    @Test
    void repackCopiesTheBaseVertexRange() {
        DirectGlExecutorTest.FakeSink sink = new DirectGlExecutorTest.FakeSink();
        DirectGlExecutor executor = executorWith(sink);
        executor.useProgram(linkProgram(executor));
        bindSplitGeometry(executor);

        // Tile-local indices {0,1,2} over a vertex base of 5: the draw reads
        // source vertices 5, 6, 7 - the repack must copy those, not 0, 1, 2.
        executor.drawElementsBaseVertex(GL_TRIANGLES, 3, GL_UNSIGNED_INT, 0L, 5);

        assertEquals(0, executor.droppedDraws(), "the baseVertex draw is not dropped");
        assertEquals(1, sink.draws.size());
        DirectGlExecutorTest.FakeSink.Draw draw = sink.draws.get(0);
        assertEquals(0, draw.command().vertexOffset(),
                "rebased indices over a baseVertex-shifted span need no vertex offset");
        VertexBindingSpan span = draw.vertices();
        assertEquals(20, span.strideBytes(), "position (12) + texcoord (8) packed");
        assertEquals(3, span.vertexCount());
        ByteBuffer written = sink.bufferBytes.get(span.bufferHandle());
        int streamBase = (int) span.offsetBytes();
        for (int v = 0; v < 3; v++) {
            int src = 5 + v;
            assertEquals(src * 10f + 1f, written.getFloat(streamBase + v * 20),
                    "span vertex " + v + " is source vertex " + src);
            assertEquals(src + 0.5f, written.getFloat(streamBase + v * 20 + 12),
                    "span vertex " + v + " texcoord is source vertex " + src + "'s");
        }
        IndexSpan indices = draw.indices();
        ByteBuffer streamed = sink.bufferBytes.get(indices.bufferHandle());
        int indexBase = (int) indices.offsetBytes();
        assertEquals(0, streamed.getInt(indexBase), "indices are rebased to the span start");
        assertEquals(1, streamed.getInt(indexBase + 4));
        assertEquals(2, streamed.getInt(indexBase + 8));
    }

    @Test
    void repackFailsWhenTheBaseVertexRangeOverruns() {
        DirectGlExecutorTest.FakeSink sink = new DirectGlExecutorTest.FakeSink();
        DirectGlExecutor executor = executorWith(sink);
        executor.useProgram(linkProgram(executor));
        bindSplitGeometry(executor);

        // Base 6 over indices {0,1,2} reads source vertices 6, 7, 8 - vertex 8
        // is past the buffers' 8 vertices, so the draw must drop as
        // repack_failed. The pre-fix check read the unshifted range {0,1,2},
        // passed it, and submitted a draw over data it never validated.
        executor.drawElementsBaseVertex(GL_TRIANGLES, 3, GL_UNSIGNED_INT, 0L, 6);

        assertEquals(1, executor.droppedDraws(),
                "a baseVertex range past the buffer end drops instead of drawing");
        assertEquals(0, sink.draws.size());
    }

    @Test
    void breachSummaryBreaksDownByReason() {
        ModProfileCensus.resetForTest();
        try {
            ModProfileCensus.noteFiring("fp2-opengl45");
            ModProfileCensus.noteBreach("drop nonpositive_count");
            ModProfileCensus.noteBreach("drop nonpositive_count");
            ModProfileCensus.noteBreach("drop repack_failed");
            assertEquals(3, ModProfileCensus.breachCount());
            String summary = ModProfileCensus.profileSummary();
            assertTrue(summary.contains(
                    "modProfileBreachesByReason=[drop nonpositive_count=2 drop repack_failed=1]"),
                    summary);
        } finally {
            ModProfileCensus.resetForTest();
        }
    }
}
