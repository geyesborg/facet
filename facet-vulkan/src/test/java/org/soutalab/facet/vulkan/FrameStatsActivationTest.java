package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The frame-stats report's permanent activation (q-facet-v040-1717): the report is the only
 * carrier of the preflush drain shape ({@code preflush[groupsPerFrame=...]}), and a leg in the
 * usual instrumented form - pass timings on, the {@code frameStats} switch unset - printed no
 * FACET_FRAME_STATS line at all, so the preflush record loop's per-group price could not be
 * measured. The activation predicate is executed directly here: it is the report's own switch
 * OR any pass-timing instrument, nothing else.
 */
class FrameStatsActivationTest {

    @Test
    @DisplayName("the activation predicate is the frameStats switch or any pass-timing instrument")
    void activationIsSwitchOrPassTimings() {
        assertEquals(Lane2ImmediateRecorder.FRAME_STATS || FramePassTimings.enabled(),
                Lane2ImmediateRecorder.facet$frameStatsActive(),
                "a run with the pass timings on prints FACET_FRAME_STATS even with frameStats unset");
    }

    @Test
    @DisplayName("the frame-boundary note returns early while the report is inactive")
    void noteReturnsEarlyWhileInactive() throws Exception {
        Assumptions.assumeFalse(Lane2ImmediateRecorder.facet$frameStatsActive(),
                "the gate's off path is what this case executes");
        Lane2ImmediateRecorder recorder = TestInstances.allocate(Lane2ImmediateRecorder.class);
        assertDoesNotThrow(() -> recorder.facet$noteFrameBoundary("test"),
                "the frame-boundary note returns early while the report is inactive");
    }
}
