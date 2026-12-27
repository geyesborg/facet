package org.soutalab.facet.core.cem;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * A pack expression can hand {@code smooth()} any finite float, so one
 * entry can be asked to ease across almost the whole float range. The
 * easing subtracted in float, so a swing from -3e38 to 3e38 overflowed
 * the gap to Infinity, stored Infinity as the entry's value, and every
 * later step answered NaN (target - Infinity, then Infinity plus
 * -Infinity): the entry was poisoned for the rest of the session even
 * though every target it was given was finite. The gap is now widened
 * to double before subtracting, so the eased value stays between the
 * stored value and the target and the entry keeps easing normally.
 */
class CemSmootherExtremeSwingContractTest {

    @Test
    void extremeSwingEasesInsteadOfPoisoningTheEntry() {
        CemSmoother smoother = new CemSmoother();
        assertEquals(-3.0e38f, smoother.smooth(1, -3.0e38f, 1.0f, 1.0f, 0.0), 0.0f);
        // dt caps to 0.5, alpha = 0.5 / 1.5 = 1/3 of the 6e38 gap:
        // -3e38 + 2e38 = -1e38, still en route and finite.
        float eased = smoother.smooth(1, 3.0e38f, 1.0f, 1.0f, 1.0);
        assertTrue(Float.isFinite(eased), "eased value must stay finite: " + eased);
        assertEquals(-1.0e38f, eased, 1.0e31f);
        // The entry is not poisoned: the next step keeps easing toward
        // the same target instead of answering NaN.
        float next = smoother.smooth(1, 3.0e38f, 1.0f, 1.0f, 1.5);
        assertTrue(Float.isFinite(next), "next value must stay finite: " + next);
        assertTrue(next > eased && next < 3.0e38f,
                "next value must keep easing toward the target: " + next);
    }

    @Test
    void extremeDownwardSwingEasesInsteadOfPoisoningTheEntry() {
        CemSmoother smoother = new CemSmoother();
        assertEquals(3.0e38f, smoother.smooth(2, 3.0e38f, 1.0f, 1.0f, 0.0), 0.0f);
        float eased = smoother.smooth(2, -3.0e38f, 1.0f, 1.0f, 1.0);
        assertTrue(Float.isFinite(eased), "eased value must stay finite: " + eased);
        assertEquals(1.0e38f, eased, 1.0e31f);
        float next = smoother.smooth(2, -3.0e38f, 1.0f, 1.0f, 1.5);
        assertTrue(Float.isFinite(next), "next value must stay finite: " + next);
        assertTrue(next < eased && next > -3.0e38f,
                "next value must keep easing toward the target: " + next);
    }

    @Test
    void ordinaryEasingIsUnchanged() {
        CemSmoother smoother = new CemSmoother();
        assertEquals(0.0f, smoother.smooth(3, 0.0f, 1.0f, 1.0f, 0.0), 0.0f);
        assertEquals(3.3333335f, smoother.smooth(3, 10.0f, 1.0f, 1.0f, 1.0), 1e-6f);
        assertEquals(5.5555558f, smoother.smooth(3, 10.0f, 1.0f, 1.0f, 1.5), 1e-6f);
    }
}
