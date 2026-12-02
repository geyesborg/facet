package org.soutalab.facet.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.glcompat.backend.DirectGlDropCensus.DropContext;
import org.soutalab.facet.glcompat.backend.DirectGlDropCensus.Reason;
import org.soutalab.facet.glcompat.capture.ModProfileCensus;

/**
 * The F3/F2/F1 contract of DIAG-FP2-3B-2026-12-02 §6, behind fp2 rerun #14's
 * row 3b. The re-derivation split #14's 36,063,201 {@code indirectExtentSkips}
 * into (A) the bake-frontier skips (a correct refusal - the range is out of
 * extent in real GL too) and (B) a terminal resident stream the old context
 * could not classify: the ring kept only the first failing attribute, so a
 * stream of guest reservations (commands whose shadow instanceCount the guest's
 * GPU culling pass zeroed) was indistinguishable from a live pass losing every
 * draw. Three changes follow:
 * <p>
 * F3 - the two indirect decoders skip an {@code instanceCount == 0} command
 * silently, symmetric with the {@code count == 0} skip that already exists: a
 * zero-instance command is a defined no-op in GL and in Vulkan, so assembling
 * it could only submit a draw that renders nothing (in extent) or charge an
 * extent skip for a command that was never a draw (past the frontier). The
 * skip is also the discriminator for stream (B): if the resident commands are
 * reservations, a rerun's terminal stream disappears; if they carry live
 * instance counts, it remains and is judged with the F2 context.
 * <p>
 * F2 - an extent skip's ring context now carries the refused command's shadow
 * instanceCount and every resolved attribute's shadow capacity, and the
 * verify summary's tail prints them ({@code inst=} / {@code caps=[...]}).
 * <p>
 * F1 - the skip counter is a since-boot cumulative and can never fall to 0,
 * so the summary also prints {@code indirectExtentSkipsWindow}, the delta
 * since the previous summary: the acceptance bar is a rate, not an absolute.
 * <p>
 * The geometry is the extent-skip contract's split-buffer shape (two
 * attribute buffers, 8 vertices each: positions 96 bytes, texcoords 64
 * bytes), so every draw takes the repack path and a range reaching vertex 8
 * overruns the shadows.
 */
final class DirectGlIndirectZeroInstanceContractTest {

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

    /** Split geometry: float3 positions (96 bytes) + float2 texcoords (64 bytes), 8 vertices each. */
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

    private static void putArraysCommand(ByteBuffer commands, int at, int count, int instanceCount,
                                         int first, int firstInstance) {
        commands.putInt(at, count);
        commands.putInt(at + 4, instanceCount);
        commands.putInt(at + 8, first);
        commands.putInt(at + 12, firstInstance);
    }

    private static void putElementsCommand(ByteBuffer commands, int at, int count, int instanceCount,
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
    void arraysZeroInstanceCommandsAreSkippedSilently() {
        DirectGlExecutorTest.FakeSink sink = new DirectGlExecutorTest.FakeSink();
        DirectGlExecutor executor = executorWith(sink);
        executor.useProgram(linkProgram(executor));
        bindSplitGeometry(executor);
        long skipsBefore = DirectGlDropCensus.indirectExtentSkips();
        long contextsBefore = DirectGlDropCensus.contextsRecorded();
        ModProfileCensus.resetForTest();
        ModProfileCensus.noteFiring("fp2-opengl45");
        try {
            // One live command and two zero-instance commands: one inside the
            // extent (before F3 it submitted a 0-instance draw), one reaching
            // vertex 8 past the frontier (before F3 it dropped as an extent
            // skip). After F3 both are defined no-ops the decoder passes over:
            // neither drawn, nor dropped, nor counted anywhere.
            ByteBuffer commands = ByteBuffer.allocateDirect(48).order(ByteOrder.nativeOrder());
            putArraysCommand(commands, 0, 3, 1, 0, 0);
            putArraysCommand(commands, 16, 3, 0, 0, 0);
            putArraysCommand(commands, 32, 3, 0, 6, 0);
            bindCommands(executor, commands);

            executor.multiDrawArraysIndirect(GL_TRIANGLES, 0L, 3, 16);

            assertEquals(1, sink.draws.size(), "only the live command submits");
            assertEquals(0, executor.droppedDraws(),
                    "a zero-instance command is not a drop - it was never a draw");
            assertEquals(skipsBefore, DirectGlDropCensus.indirectExtentSkips(),
                    "a zero-instance command past the frontier charges no extent skip");
            assertEquals(contextsBefore, DirectGlDropCensus.contextsRecorded(),
                    "a silently skipped command records no drop context");
            assertEquals(0, ModProfileCensus.breachCount());
        } finally {
            ModProfileCensus.resetForTest();
        }
    }

    @Test
    void elementsZeroInstanceCommandsAreSkippedSilently() {
        DirectGlExecutorTest.FakeSink sink = new DirectGlExecutorTest.FakeSink();
        DirectGlExecutor executor = executorWith(sink);
        executor.useProgram(linkProgram(executor));
        bindSplitGeometry(executor);
        long skipsBefore = DirectGlDropCensus.indirectExtentSkips();
        long contextsBefore = DirectGlDropCensus.contextsRecorded();
        ModProfileCensus.resetForTest();
        ModProfileCensus.noteFiring("fp2-opengl45");
        try {
            // The elements decoder carries the same symmetric skip: a live
            // command (baseVertex 5, inside the extent), a zero-instance
            // command inside the extent, and a zero-instance command at
            // baseVertex 6 reaching vertex 8 past the frontier.
            ByteBuffer commands = ByteBuffer.allocateDirect(60).order(ByteOrder.nativeOrder());
            putElementsCommand(commands, 0, 3, 1, 0, 5, 0);
            putElementsCommand(commands, 20, 3, 0, 0, 0, 0);
            putElementsCommand(commands, 40, 3, 0, 0, 6, 0);
            bindCommands(executor, commands);

            executor.multiDrawElementsIndirect(GL_TRIANGLES, GL_UNSIGNED_INT, 0L, 3, 20);

            assertEquals(1, sink.draws.size(), "only the live command submits");
            assertEquals(0, executor.droppedDraws(),
                    "a zero-instance command is not a drop in the elements decoder either");
            assertEquals(skipsBefore, DirectGlDropCensus.indirectExtentSkips(),
                    "a zero-instance command past the frontier charges no extent skip");
            assertEquals(contextsBefore, DirectGlDropCensus.contextsRecorded(),
                    "a silently skipped command records no drop context");
            assertEquals(0, ModProfileCensus.breachCount());
        } finally {
            ModProfileCensus.resetForTest();
        }
    }

    @Test
    void extentSkipContextCarriesInstanceCountAndAllAttribCaps() {
        DirectGlExecutorTest.FakeSink sink = new DirectGlExecutorTest.FakeSink();
        DirectGlExecutor executor = executorWith(sink);
        executor.useProgram(linkProgram(executor));
        bindSplitGeometry(executor);
        long skipsBefore = DirectGlDropCensus.indirectExtentSkips();
        ModProfileCensus.resetForTest();
        ModProfileCensus.noteFiring("fp2-opengl45");
        try {
            // A live-shaped command (instanceCount 3) whose baseVertex puts
            // its range at vertices 6, 7, 8: still an extent skip - F3 passes
            // only zero-instance commands - and its context now answers the
            // two questions rerun #14's ring could not: the command's own
            // instanceCount, and every attribute's shadow capacity.
            ByteBuffer commands = ByteBuffer.allocateDirect(20).order(ByteOrder.nativeOrder());
            putElementsCommand(commands, 0, 3, 3, 0, 6, 0);
            bindCommands(executor, commands);

            executor.multiDrawElementsIndirect(GL_TRIANGLES, GL_UNSIGNED_INT, 0L, 1, 20);

            assertEquals(skipsBefore + 1, DirectGlDropCensus.indirectExtentSkips(),
                    "a live-instance command past the frontier still counts as a skip");
            List<DropContext> ring = DirectGlDropCensus.contextRing();
            DropContext last = ring.get(ring.size() - 1);
            assertEquals(Reason.INDIRECT_EXTENT_PENDING, last.reason());
            assertEquals(3, last.instanceCount(),
                    "the refused command's shadow instanceCount is in its context");
            assertEquals(2, last.attribCount(),
                    "both resolved attributes are accounted for");
            assertArrayEquals(new int[]{96, 64}, last.attribCaps(),
                    "every resolved attribute's shadow capacity is recorded, in resolved order");
            String summary = DirectGlDropCensus.dropSummary();
            assertTrue(summary.contains("inst=3"),
                    "the summary tail prints the instanceCount: " + summary);
            assertTrue(summary.contains("caps=[96,64]"),
                    "the summary tail prints the attribute capacities: " + summary);
        } finally {
            ModProfileCensus.resetForTest();
        }
    }

    @Test
    void nonSkipContextsCarryNoSkipExtension() {
        DirectGlDropCensus.note(Reason.NO_PROGRAM, 987650, 0, -1, -1);

        List<DropContext> ring = DirectGlDropCensus.contextRing();
        DropContext last = ring.get(ring.size() - 1);
        assertEquals(Reason.NO_PROGRAM, last.reason());
        assertEquals(-1, last.instanceCount(),
                "a context that is not an indirect extent skip records no instanceCount");
        assertEquals(0, last.attribCount());
        assertEquals(0, last.attribCaps().length,
                "a context that is not an indirect extent skip records no attribute capacities");
    }

    @Test
    void summaryWindowIsTheDeltaSinceThePreviousSummary() {
        // The first read is the baseline: whatever it reports as the window is
        // the past, and the bar form only ever compares two reads.
        DirectGlDropCensus.dropSummary();

        DirectGlDropCensus.noteIndirectExtentSkip(987651, 1, 0, 1, 0L, 16, 32768, 100, 4);
        DirectGlDropCensus.noteIndirectExtentSkip(987651, 1, 0, 1, 0L, 16, 32768, 200, 4);

        String after = DirectGlDropCensus.dropSummary();
        assertTrue(after.contains("indirectExtentSkipsWindow=2"),
                "the window is the delta since the previous summary read: " + after);
        String again = DirectGlDropCensus.dropSummary();
        assertTrue(again.contains("indirectExtentSkipsWindow=0"),
                "with no skip in between, the window is zero - the rate form of the bar: " + again);
    }
}
