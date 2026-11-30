package org.soutalab.celtium.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;
import org.soutalab.celtium.glcompat.backend.DirectGlDropCensus.Reason;

/**
 * R-165: the draw entries this backend does not serve - instanced arrays draws and the
 * indirect-count pair - used to throw {@code UnsupportedOperationException} out of the
 * executor, and the exception escaped through the capture route (try/finally, no catch)
 * into the mod that issued the draw: a refusal no census counted and no leg could read.
 * These tests pin the counted-refusal form - no throw, and the executor total, the census
 * total and the census reason move together. The census is process-wide, so counts are
 * read as deltas.
 */
final class DirectGlInstancedRefusalTest {

    private static final int GL_TRIANGLES = 0x0004;
    private static final int GL_UNSIGNED_INT = 0x1405;

    @Test
    void drawArraysInstancedIsCountedAndRefusedNotThrown() {
        DirectGlExecutor executor = new DirectGlExecutor();
        long reasonBefore = DirectGlDropCensus.count(Reason.INSTANCED_DRAW_REFUSED);
        long totalBefore = DirectGlDropCensus.total();
        int droppedBefore = executor.droppedDraws();

        assertDoesNotThrow(() -> executor.drawArraysInstanced(GL_TRIANGLES, 0, 3, 2),
                "a refused draw must not escape to the caller as an exception");

        assertEquals(droppedBefore + 1, executor.droppedDraws(),
                "the draw is dropped, not drawn");
        assertEquals(reasonBefore + 1, DirectGlDropCensus.count(Reason.INSTANCED_DRAW_REFUSED),
                "the refusal carries its own reason");
        assertEquals(totalBefore + 1, DirectGlDropCensus.total(),
                "the census total counts the same event as the executor total");
    }

    @Test
    void indirectCountPairIsCountedAndRefusedNotThrown() {
        DirectGlExecutor executor = new DirectGlExecutor();
        long reasonBefore = DirectGlDropCensus.count(Reason.INDIRECT_COUNT_REFUSED);
        int droppedBefore = executor.droppedDraws();

        assertDoesNotThrow(() -> executor.multiDrawArraysIndirectCount(GL_TRIANGLES, 0L, 0L, 4, 16));
        assertDoesNotThrow(() -> executor.multiDrawElementsIndirectCount(
                GL_TRIANGLES, GL_UNSIGNED_INT, 0L, 0L, 4, 20));

        assertEquals(droppedBefore + 2, executor.droppedDraws(),
                "both indirect-count entries are dropped, not drawn");
        assertEquals(reasonBefore + 2, DirectGlDropCensus.count(Reason.INDIRECT_COUNT_REFUSED),
                "both entries share the indirect-count reason");
    }
}
