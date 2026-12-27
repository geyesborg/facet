package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The Lane 3 per-op breakdown and boot-window split (G5 A2 (b)): every sink call is filed
 * under exactly one entry group, the group totals sum to the headline total the Gate G2
 * proof reads, and the boot window (frames 0-200) closes at the first report boundary at
 * or past frame 200 so boot-phase creations and steady-state calls separate mechanically.
 * Counts are cumulative statics shared with the rest of the suite, so every assertion is
 * a delta against a baseline taken inside the test.
 */
class BackendCallCountersLane3BreakdownTest {

    @Test
    void perOpTotalsSumToTheHeadlineTotal() {
        long totalBefore = BackendCallCounters.lane3SinkCalls();
        long[] before = new long[BackendCallCounters.Lane3Op.values().length];
        for (BackendCallCounters.Lane3Op op : BackendCallCounters.Lane3Op.values()) {
            before[op.ordinal()] = BackendCallCounters.lane3SinkCalls(op);
        }
        BackendCallCounters.noteLane3SinkCall(BackendCallCounters.Lane3Op.TEXTURE);
        BackendCallCounters.noteLane3SinkCall(BackendCallCounters.Lane3Op.SHADER);
        BackendCallCounters.noteLane3SinkCall(BackendCallCounters.Lane3Op.SHADER);
        long groupDelta = 0L;
        for (BackendCallCounters.Lane3Op op : BackendCallCounters.Lane3Op.values()) {
            groupDelta += BackendCallCounters.lane3SinkCalls(op) - before[op.ordinal()];
        }
        assertEquals(3L, BackendCallCounters.lane3SinkCalls() - totalBefore);
        assertEquals(3L, groupDelta, "per-op groups must sum to the headline total");
        assertEquals(1L, BackendCallCounters.lane3SinkCalls(BackendCallCounters.Lane3Op.TEXTURE)
                - before[BackendCallCounters.Lane3Op.TEXTURE.ordinal()]);
        assertEquals(2L, BackendCallCounters.lane3SinkCalls(BackendCallCounters.Lane3Op.SHADER)
                - before[BackendCallCounters.Lane3Op.SHADER.ordinal()]);
    }

    @Test
    void bootWindowClosesAtTheFrame200ReportBoundary() {
        // The boot window may already be closed by an earlier test in this JVM; the split
        // invariant (boot + steady == total, per group) must hold either way.
        BackendCallCounters.reportIfDue(200L);
        long bootTexture = BackendCallCounters.lane3BootSinkCalls(BackendCallCounters.Lane3Op.TEXTURE);
        long steadyBefore = BackendCallCounters.lane3SteadySinkCalls(BackendCallCounters.Lane3Op.TEXTURE);
        BackendCallCounters.noteLane3SinkCall(BackendCallCounters.Lane3Op.TEXTURE);
        assertEquals(bootTexture,
                BackendCallCounters.lane3BootSinkCalls(BackendCallCounters.Lane3Op.TEXTURE),
                "calls after the frame-200 boundary must not file under the boot window");
        assertEquals(steadyBefore + 1L,
                BackendCallCounters.lane3SteadySinkCalls(BackendCallCounters.Lane3Op.TEXTURE));
        for (BackendCallCounters.Lane3Op op : BackendCallCounters.Lane3Op.values()) {
            assertEquals(BackendCallCounters.lane3SinkCalls(op),
                    BackendCallCounters.lane3BootSinkCalls(op)
                            + BackendCallCounters.lane3SteadySinkCalls(op),
                    "boot + steady must equal the group total for " + op);
        }
    }

    @Test
    void precomputedLabelsMatchTheDerivedForms() {
        // The labels are built once at class init from the same expressions
        // the report paths used to evaluate per call; pin every op's exact
        // breakdown label and sink key so a label change cannot slip in
        // silently, and check format() prints them in ordinal order.
        String[] expectedLabels = {
                "texture", "buffer", "framebuffer", "shader", "draw", "dispatch", "barrier"};
        String[] expectedSinkKeys = {
                " sinkTexture", " sinkBuffer", " sinkFramebuffer", " sinkShader",
                " sinkDraw", " sinkDispatch", " sinkBarrier"};
        assertEquals(expectedLabels.length, BackendCallCounters.Lane3Op.values().length);
        for (BackendCallCounters.Lane3Op op : BackendCallCounters.Lane3Op.values()) {
            assertEquals(expectedLabels[op.ordinal()], BackendCallCounters.lane3OpLabel(op));
            assertEquals(expectedSinkKeys[op.ordinal()], BackendCallCounters.lane3SinkKey(op));
        }
        String line = BackendCallCounters.format();
        int at = line.indexOf("lane3Ops=[");
        assertTrue(at >= 0, line);
        for (String label : expectedLabels) {
            int next = line.indexOf(label + "=", at);
            assertTrue(next > at, line);
            at = next;
        }
    }

    @Test
    void formatCarriesTheBreakdown() {
        String line = BackendCallCounters.format();
        assertTrue(line.contains("lane3Ops=[texture="), line);
        assertTrue(line.contains("lane3BootOps=[texture="), line);
    }
}
