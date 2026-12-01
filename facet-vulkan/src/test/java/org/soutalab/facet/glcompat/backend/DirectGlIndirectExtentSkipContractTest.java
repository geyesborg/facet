package org.soutalab.facet.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.glcompat.backend.DirectGlDropCensus.Reason;
import org.soutalab.facet.glcompat.capture.ModProfileCensus;

/**
 * The indirect extent-skip contract behind fp2 rerun #13 (2026-12-01): the
 * repack-extent fix unfroze the mirror shadow, and the {@code repack_failed}
 * flood that remained - 490,511 drops by present 120, every preserved context
 * a range at 2.8M-2.9M vertices against a shadow adopted at the guest's
 * then-current size - was re-derived in FP2-MIRROR-LAG-DERIVATION-2026-12-01:
 * the adoption is not lagging; the commands are indirect slots naming the
 * bake arena's final extent for sections not yet baked. In real GL the
 * guest's GPU culling pass zeroes those slots' instanceCount - a write the
 * shadow decode cannot observe (the known remainder in
 * INDIRECT-DECODE-FIX-2026-12-01) - so the command draws nothing there either
 * way. The defect was classification: an extent overflow on an
 * indirect-originated draw was charged as a guest-defect profile Breach.
 * <p>
 * The pinned shape (§5.1 of the derivation): the repack bounds check itself
 * is unchanged - the range is still refused, never read - but an
 * indirect-originated refusal is an {@code indirect_extent_pending} skip:
 * counted in the drop census and in the dedicated {@code indirectExtentSkips}
 * readout, context recorded with its extent, and NO profile Breach. A direct
 * draw's overflow stays {@code repack_failed} with its Breach, and an
 * indirect draw inside the extent assembles normally.
 * <p>
 * The geometry is the split-buffer shape of the baseVertex contract (two
 * attribute buffers, so every draw takes the repack path): 8 vertices per
 * buffer, so a range reaching vertex 8 overruns the shadow exactly the way
 * fp2's arena-frontier commands overrun the adopted shadow.
 */
final class DirectGlIndirectExtentSkipContractTest {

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

    /** Split geometry: float3 positions + float2 texcoords, 8 vertices each, indices {0,1,2}. */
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
    void elementsIndirectExtentOverflowSkipsWithoutBreach() {
        DirectGlExecutorTest.FakeSink sink = new DirectGlExecutorTest.FakeSink();
        DirectGlExecutor executor = executorWith(sink);
        executor.useProgram(linkProgram(executor));
        bindSplitGeometry(executor);
        long skipsBefore = DirectGlDropCensus.indirectExtentSkips();
        long repackBefore = DirectGlDropCensus.count(Reason.REPACK_FAILED);
        ModProfileCensus.resetForTest();
        ModProfileCensus.noteFiring("fp2-opengl45");
        try {
            // One live-shaped command whose baseVertex puts its range at
            // vertices 6, 7, 8 - vertex 8 is past the buffers' 8 vertices,
            // the arena-frontier shape: the range is refused, but as a skip.
            ByteBuffer commands = ByteBuffer.allocateDirect(20).order(ByteOrder.nativeOrder());
            putElementsCommand(commands, 0, 3, 1, 0, 6, 0);
            bindCommands(executor, commands);

            executor.multiDrawElementsIndirect(GL_TRIANGLES, GL_UNSIGNED_INT, 0L, 1, 20);

            assertEquals(0, sink.draws.size(), "the refused command submits nothing");
            assertEquals(1, executor.droppedDraws(), "the draw is still dropped, only reclassified");
            assertEquals(skipsBefore + 1, DirectGlDropCensus.indirectExtentSkips(),
                    "the skip lands in the dedicated counter");
            assertEquals(skipsBefore + 1, DirectGlDropCensus.count(Reason.INDIRECT_EXTENT_PENDING),
                    "the skip lands under its own census reason");
            assertEquals(repackBefore, DirectGlDropCensus.count(Reason.REPACK_FAILED),
                    "no repack_failed is charged for an indirect extent overflow");
            assertEquals(0, ModProfileCensus.breachCount(),
                    "a GPU-gated arena slot charges no profile Breach");
            assertTrue(DirectGlDropCensus.dropSummary().contains("indirectExtentSkips="),
                    "the verify summary surfaces the dedicated counter");
        } finally {
            ModProfileCensus.resetForTest();
        }
    }

    @Test
    void arraysIndirectExtentOverflowSkipsWithoutBreach() {
        DirectGlExecutorTest.FakeSink sink = new DirectGlExecutorTest.FakeSink();
        DirectGlExecutor executor = executorWith(sink);
        executor.useProgram(linkProgram(executor));
        bindSplitGeometry(executor);
        long skipsBefore = DirectGlDropCensus.indirectExtentSkips();
        long repackBefore = DirectGlDropCensus.count(Reason.REPACK_FAILED);
        ModProfileCensus.resetForTest();
        ModProfileCensus.noteFiring("fp2-opengl45");
        try {
            // DrawArraysIndirectCommand is 16 bytes: count, instanceCount,
            // first, firstInstance. first 6 with count 3 reads vertices
            // 6, 7, 8 - the same overrun through the arrays decoder.
            ByteBuffer commands = ByteBuffer.allocateDirect(16).order(ByteOrder.nativeOrder());
            commands.putInt(0, 3);
            commands.putInt(4, 1);
            commands.putInt(8, 6);
            commands.putInt(12, 0);
            bindCommands(executor, commands);

            executor.multiDrawArraysIndirect(GL_TRIANGLES, 0L, 1, 16);

            assertEquals(0, sink.draws.size(), "the refused command submits nothing");
            assertEquals(1, executor.droppedDraws());
            assertEquals(skipsBefore + 1, DirectGlDropCensus.indirectExtentSkips(),
                    "the arrays decoder's overflow is the same skip");
            assertEquals(repackBefore, DirectGlDropCensus.count(Reason.REPACK_FAILED));
            assertEquals(0, ModProfileCensus.breachCount(),
                    "the arrays decoder's overflow charges no profile Breach either");
        } finally {
            ModProfileCensus.resetForTest();
        }
    }

    @Test
    void directExtentOverflowStaysRepackFailedWithBreach() {
        DirectGlExecutorTest.FakeSink sink = new DirectGlExecutorTest.FakeSink();
        DirectGlExecutor executor = executorWith(sink);
        executor.useProgram(linkProgram(executor));
        bindSplitGeometry(executor);
        long skipsBefore = DirectGlDropCensus.indirectExtentSkips();
        long repackBefore = DirectGlDropCensus.count(Reason.REPACK_FAILED);
        ModProfileCensus.resetForTest();
        ModProfileCensus.noteFiring("fp2-opengl45");
        try {
            // The identical overrun through a direct entry point: base 6 over
            // indices {0,1,2} reads vertices 6, 7, 8. A direct draw has no
            // GPU gate behind it, so the overflow stays a defect signal.
            executor.drawElementsBaseVertex(GL_TRIANGLES, 3, GL_UNSIGNED_INT, 0L, 6);

            assertEquals(0, sink.draws.size());
            assertEquals(1, executor.droppedDraws());
            assertEquals(repackBefore + 1, DirectGlDropCensus.count(Reason.REPACK_FAILED),
                    "a direct extent overflow still counts as repack_failed");
            assertEquals(skipsBefore, DirectGlDropCensus.indirectExtentSkips(),
                    "a direct extent overflow is never reclassified as a skip");
            assertEquals(1, ModProfileCensus.breachCount(),
                    "a direct extent overflow still charges its profile Breach");
            assertTrue(ModProfileCensus.profileSummary().contains("drop repack_failed=1"),
                    ModProfileCensus.profileSummary());
        } finally {
            ModProfileCensus.resetForTest();
        }
    }

    @Test
    void indirectWithinExtentAssemblesNormally() {
        DirectGlExecutorTest.FakeSink sink = new DirectGlExecutorTest.FakeSink();
        DirectGlExecutor executor = executorWith(sink);
        executor.useProgram(linkProgram(executor));
        bindSplitGeometry(executor);
        long skipsBefore = DirectGlDropCensus.indirectExtentSkips();
        ModProfileCensus.resetForTest();
        ModProfileCensus.noteFiring("fp2-opengl45");
        try {
            // baseVertex 5 over indices {0,1,2} reads vertices 5, 6, 7 -
            // inside the extent, so the indirect flag must not skip it.
            ByteBuffer commands = ByteBuffer.allocateDirect(20).order(ByteOrder.nativeOrder());
            putElementsCommand(commands, 0, 3, 1, 0, 5, 0);
            bindCommands(executor, commands);

            executor.multiDrawElementsIndirect(GL_TRIANGLES, GL_UNSIGNED_INT, 0L, 1, 20);

            assertEquals(0, executor.droppedDraws(), "an in-extent indirect draw is not dropped");
            assertEquals(1, sink.draws.size(), "an in-extent indirect draw submits");
            assertEquals(skipsBefore, DirectGlDropCensus.indirectExtentSkips(),
                    "no skip is counted for a draw that assembled");
            assertEquals(0, ModProfileCensus.breachCount());
        } finally {
            ModProfileCensus.resetForTest();
        }
    }
}
