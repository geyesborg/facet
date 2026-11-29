package org.soutalab.celtium.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.soutalab.celtium.glcompat.backend.DirectGlDropCensus.Reason;

/**
 * The assembler drop census: until this census existed, the draw assembler's drops were a
 * bare total ({@code droppedDraws}) that no verify line read and no reason explained, so
 * a draw lost at program resolution was invisible to every leg (glprobe (b)). These tests
 * pin the three-way agreement - executor total, census total, census reason - on the two
 * head-gate shapes a headless executor can reach, and the summary's shape on the verify
 * line. The census is process-wide, so counts are read as deltas.
 */
final class DirectGlDropCensusTest {

    private static final int GL_TRIANGLES = 0x0004;

    private static DirectGlExecutor executorWith(DirectGlExecutorTest.FakeSink sink) {
        DirectGlExecutor executor = new DirectGlExecutor();
        executor.setSink(sink);
        return executor;
    }

    @Test
    void drawWithNoProgramCountsTheNoProgramReason() {
        DirectGlExecutor executor = executorWith(new DirectGlExecutorTest.FakeSink());
        long reasonBefore = DirectGlDropCensus.count(Reason.NO_PROGRAM);
        long totalBefore = DirectGlDropCensus.total();
        int droppedBefore = executor.droppedDraws();

        executor.drawArrays(GL_TRIANGLES, 0, 3);

        assertEquals(droppedBefore + 1, executor.droppedDraws(),
                "the draw is dropped, not thrown and not drawn");
        assertEquals(reasonBefore + 1, DirectGlDropCensus.count(Reason.NO_PROGRAM),
                "the store naming no program is the no_program reason");
        assertEquals(totalBefore + 1, DirectGlDropCensus.total(),
                "the census total counts the same event as the executor total");
    }

    @Test
    void drawWithAnUnlinkedProgramCountsTheNotLinkedReason() {
        DirectGlExecutor executor = executorWith(new DirectGlExecutorTest.FakeSink());
        int program = executor.createProgram();
        executor.useProgram(program);
        long reasonBefore = DirectGlDropCensus.count(Reason.PROGRAM_NOT_LINKED);
        int droppedBefore = executor.droppedDraws();

        executor.drawArrays(GL_TRIANGLES, 0, 3);

        assertEquals(droppedBefore + 1, executor.droppedDraws());
        assertEquals(reasonBefore + 1, DirectGlDropCensus.count(Reason.PROGRAM_NOT_LINKED),
                "a created but never linked program is its own reason, not no_program");
    }

    @Test
    void currentProgramTracksTheStoreThroughUseProgram() {
        DirectGlExecutor executor = executorWith(new DirectGlExecutorTest.FakeSink());
        assertEquals(0, executor.currentProgram(), "a fresh store names no program");

        executor.useProgram(7);
        assertEquals(7, executor.currentProgram(),
                "the accessor the FFP layer compares against reads the store, not a cache");

        executor.useProgram(0);
        assertEquals(0, executor.currentProgram(),
                "a game-side glUseProgram(0) rewrites the store - the divergence fix (i) repairs");
    }

    @Test
    void dropSummaryNamesEveryReason() {
        String summary = DirectGlDropCensus.dropSummary();
        assertTrue(summary.startsWith("directGlDroppedDraws="),
                "the summary opens with the total: " + summary);
        assertTrue(summary.contains(" directGlDroppedByReason["),
                "the summary carries the reason bracket: " + summary);
        for (Reason reason : Reason.values()) {
            assertTrue(summary.contains(reason.key() + "="),
                    "every reason is printed, present or not: missing " + reason.key());
        }
    }
}
