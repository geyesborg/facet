package org.soutalab.facet.glcompat.backend;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.soutalab.facet.glcompat.backend.DirectGlRuntime.GL_POLYGON_OFFSET_FILL;
import static org.soutalab.facet.glcompat.backend.DirectGlRuntime.GL_SCISSOR_TEST;

class DirectGlExtendedStateContractTest {

    @Test
    void isolatedDynamicChangesReachTheSink() {
        var runtime = new DirectGlRuntime();
        var sink = new DirectGlExecutorTest.FakeSink();
        runtime.setSink(sink);
        var tracker = runtime.stateTracker;
        tracker.viewport(1, 2, 80, 60);
        tracker.scissor(3, 4, 50, 40);
        tracker.pushExtendedState();

        tracker.viewport(8, 2, 80, 60);
        tracker.pushExtendedState();
        tracker.viewport(8, 9, 80, 60);
        tracker.pushExtendedState();
        tracker.scissor(10, 4, 50, 40);
        tracker.pushExtendedState();
        tracker.scissor(10, 11, 50, 40);
        tracker.pushExtendedState();
        tracker.scissor(10, 11, 50, 12);
        tracker.pushExtendedState();
        tracker.lineWidth(3.0f);
        tracker.pushExtendedState();
        tracker.enable(GL_SCISSOR_TEST);
        tracker.pushExtendedState();
        tracker.disable(GL_SCISSOR_TEST);
        tracker.pushExtendedState();
        tracker.pushExtendedState();

        var states = sink.extendedStates;
        assertEquals(9, states.size());
        assertEquals(8, states.get(1).viewportX());
        assertEquals(9, states.get(2).viewportY());
        assertEquals(10, states.get(3).scissorX());
        assertEquals(11, states.get(4).scissorY());
        assertEquals(12, states.get(5).scissorHeight());
        assertEquals(3.0f, states.get(6).lineWidth());
        assertTrue(states.get(7).scissorTestEnabled());
        assertFalse(states.get(8).scissorTestEnabled());
        assertEquals(12, states.get(8).scissorHeight());
        for (var state : states) {
            assertEquals(states.getFirst().hash(), state.hash());
        }

        var replacement = new DirectGlExecutorTest.FakeSink();
        runtime.setSink(replacement);
        tracker.pushExtendedState();
        assertEquals(states.getLast(), replacement.extendedStates.getFirst());
    }

    @Test
    void polygonOffsetDisablesAndReenablesWithTheOriginalParameters() {
        var runtime = new DirectGlRuntime();
        var sink = new DirectGlExecutorTest.FakeSink();
        runtime.setSink(sink);
        var tracker = runtime.stateTracker;
        tracker.polygonOffset(-2.0f, 3.0f);
        tracker.enable(GL_POLYGON_OFFSET_FILL);
        tracker.pushExtendedState();
        tracker.disable(GL_POLYGON_OFFSET_FILL);
        tracker.pushExtendedState();
        tracker.enable(GL_POLYGON_OFFSET_FILL);
        tracker.pushExtendedState();

        var enabled = sink.extendedStates.get(0);
        var disabled = sink.extendedStates.get(1);
        assertTrue(enabled.polygonOffsetFillEnabled());
        assertEquals(-2.0f, enabled.polygonOffsetFactor());
        assertEquals(3.0f, enabled.polygonOffsetUnits());
        assertFalse(disabled.polygonOffsetFillEnabled());
        assertEquals(0.0f, disabled.polygonOffsetFactor());
        assertEquals(0.0f, disabled.polygonOffsetUnits());
        assertNotEquals(enabled.hash(), disabled.hash());
        assertEquals(enabled, sink.extendedStates.get(2));
    }
}
