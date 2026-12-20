package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

/**
 * FACET_RECORD dedupe is by message shape, not exact message: counter-carrying
 * records (the immediate-format histogram, frame numbers) repeat with new numbers
 * every batch, and exact-message dedupe printed every one (2026-12-19 session log).
 */
class BackendDiagnosticsRecordShapeTest {

    @Test
    void counterCarryingRepeatsShareAShape() {
        assertEquals(
                BackendDiagnostics.recordShape("immediate formats offered/accepted: id1=1206/1206 id2=13259/13258"),
                BackendDiagnostics.recordShape("immediate formats offered/accepted: id1=1232/1232 id2=13540/13539"));
        assertEquals(
                BackendDiagnostics.recordShape("window flush failed at frame 812 (windowFlushFailures=3)"),
                BackendDiagnostics.recordShape("window flush failed at frame 900 (windowFlushFailures=4)"));
    }

    @Test
    void differentMessagesKeepDifferentShapes() {
        assertNotEquals(
                BackendDiagnostics.recordShape("immediate batch refused: copy failed"),
                BackendDiagnostics.recordShape("window flush failed at frame 812"));
    }
}
