package org.soutalab.facet.vulkan.hud;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The #3410 slice 2 gate contracts: a non-interactive element class redraws at most once per
 * measured refresh interval, an interval that does not read as a measured refresh never caps
 * at all, and peeking moves no state. Pure arithmetic - the caller owns the clock.
 */
class HudRefreshGateContractTest {

    private static final long AT_240_HZ = 4_166_666L;
    private static final long AT_60_HZ = 16_666_666L;

    @Test
    void theFirstDrawIsAlwaysDue() {
        HudRefreshGate gate = new HudRefreshGate();
        assertTrue(gate.due(0L, AT_240_HZ), "never drawn: due at once");
        assertTrue(gate.due(987_654_321L, AT_60_HZ), "never drawn: due whatever the clock says");
    }

    @Test
    void aRedrawInsideTheIntervalStandsDown() {
        HudRefreshGate gate = new HudRefreshGate();
        long drawn = 1_000_000_000L;
        gate.markDrawn(drawn);
        assertFalse(gate.due(drawn, AT_240_HZ), "the instant of the draw is not due again");
        assertFalse(gate.due(drawn + AT_240_HZ - 1L, AT_240_HZ),
                "one nanosecond short of the interval is not due");
        assertFalse(gate.due(drawn + AT_240_HZ / 2L, AT_240_HZ),
                "mid-interval frames keep the retained face");
    }

    @Test
    void aRedrawAtTheIntervalIsDue() {
        HudRefreshGate gate = new HudRefreshGate();
        long drawn = 1_000_000_000L;
        gate.markDrawn(drawn);
        assertTrue(gate.due(drawn + AT_240_HZ, AT_240_HZ),
                "exactly one interval later is due, not held a whole extra interval");
        assertTrue(gate.due(drawn + 60L * AT_240_HZ, AT_240_HZ),
                "long past the interval is due");
    }

    @Test
    void peekingMovesNoState() {
        HudRefreshGate gate = new HudRefreshGate();
        long drawn = 1_000_000_000L;
        gate.markDrawn(drawn);
        assertTrue(gate.due(drawn + AT_240_HZ, AT_240_HZ), "due at the boundary");
        assertTrue(gate.due(drawn + AT_240_HZ, AT_240_HZ),
                "asking twice answers the same: the peek anchored nothing");
        assertFalse(gate.due(drawn + AT_240_HZ - 1L, AT_240_HZ),
                "and the original deadline still stands");
    }

    @Test
    void anUnknownOrAbsurdIntervalNeverCaps() {
        HudRefreshGate gate = new HudRefreshGate();
        long drawn = 1_000_000_000L;
        gate.markDrawn(drawn);
        long[] uncapped = {0L, -1L, Long.MIN_VALUE, 999_999L, 100_000_001L, Long.MAX_VALUE};
        for (long interval : uncapped) {
            assertTrue(gate.due(drawn, interval),
                    "interval " + interval + " does not read as a measured refresh: uncapped");
            assertTrue(gate.due(drawn + 1L, interval),
                    "interval " + interval + " stays uncapped a nanosecond later");
        }
        assertFalse(gate.due(drawn, AT_240_HZ),
                "the uncapped answers moved no state: a valid interval still caps from the draw");
    }

    @Test
    void theValidIntervalBoundariesStayValid() {
        HudRefreshGate gate = new HudRefreshGate();
        long drawn = 1_000_000_000L;
        gate.markDrawn(drawn);
        assertFalse(gate.due(drawn + 999_999L, 1_000_000L),
                "1 ms (1000 Hz) is a valid interval and caps inside it");
        assertTrue(gate.due(drawn + 1_000_000L, 1_000_000L), "and releases at its boundary");
        assertFalse(gate.due(drawn + 99_999_999L, 100_000_000L),
                "100 ms (10 Hz) is a valid interval and caps inside it");
        assertTrue(gate.due(drawn + 100_000_000L, 100_000_000L),
                "and releases at its boundary");
    }

    @Test
    void anIntervalChangeReanchorsTheDeadlineFromTheLastDraw() {
        HudRefreshGate gate = new HudRefreshGate();
        long drawn = 1_000_000_000L;
        gate.markDrawn(drawn);
        assertFalse(gate.due(drawn + AT_240_HZ, AT_60_HZ),
                "moved to a slower panel mid-window: the longer interval governs from the draw");
        assertTrue(gate.due(drawn + AT_60_HZ, AT_60_HZ),
                "and releases at the new, longer deadline");
        assertTrue(gate.due(drawn + AT_240_HZ, AT_240_HZ),
                "moved to a faster panel mid-window: the shorter interval governs from the draw");
    }

    @Test
    void aBypassDrawAnchorsTheNextWindow() {
        HudRefreshGate gate = new HudRefreshGate();
        long drawn = 1_000_000_000L;
        gate.markDrawn(drawn);
        long bypass = drawn + AT_240_HZ / 2L;
        gate.markDrawn(bypass);
        assertFalse(gate.due(drawn + AT_240_HZ, AT_240_HZ),
                "an invalidation draw mid-window pushes the next capped redraw out");
        assertTrue(gate.due(bypass + AT_240_HZ, AT_240_HZ),
                "due one interval after the bypass draw");
    }

    @Test
    void aRegressingClockIsNotDueEarly() {
        HudRefreshGate gate = new HudRefreshGate();
        long drawn = 5_000_000_000L;
        gate.markDrawn(drawn);
        assertFalse(gate.due(drawn - 1L, AT_240_HZ),
                "a clock reading before the draw is inside the window, not past it");
        assertFalse(gate.due(1L, AT_240_HZ),
                "a near-zero clock after a real draw stands down rather than redrawing");
        assertTrue(gate.due(drawn + AT_240_HZ + 1L, AT_240_HZ),
                "one nanosecond past the interval is due, not only the exact boundary");
    }

    @Test
    void resetMakesTheNextDrawDueAtOnce() {
        HudRefreshGate gate = new HudRefreshGate();
        long drawn = 1_000_000_000L;
        gate.markDrawn(drawn);
        gate.reset();
        assertTrue(gate.due(drawn, AT_240_HZ), "after a reset the next draw is due at once");
        gate.markDrawn(drawn);
        assertFalse(gate.due(drawn, AT_240_HZ), "and the window anchors again from there");
    }
}
