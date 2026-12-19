package org.soutalab.facet.core.cem;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * OptiFine CEM documents {@code random(seed)} with an optional
 * seed: "if given, randomizer is seeded with this value"
 * (OptiDocs, CEM Animation / Functions), and OptiFine's own
 * cem_animation.txt: "Providing a seed will always return the
 * same result." The exact sequence is not documented, so this
 * pins determinism, range, and distinct seeds through the
 * production parser and evaluator.
 */
class CemRandomSeedContractTest {

    private static float eval(String expr) {
        CemState state = new CemState(0, new float[0], new CemSmoother());
        return CemExprParser.parseFloat(expr, null)
                .evalFloat(state, CemRenderContext.defaults());
    }

    @Test
    void sameSeedAlwaysReturnsSameResult() {
        float first = eval("random(42)");
        assertEquals(first, eval("random(42)"), 0.0f);
        assertEquals(first, eval("random(40 + 2)"), 0.0f);
        assertEquals(eval("random(0)"), eval("random(0)"), 0.0f);
        assertEquals(eval("random(-1)"), eval("random(-1)"), 0.0f);
    }

    @Test
    void seededValuesStayInRangeAndDistinctSeedsDiffer() {
        float[] seeds = {0, 1, 2, 3, -1, 1.5f, 42, 100, 0.5f};
        java.util.Set<Float> seen = new java.util.HashSet<>();
        for (float seed : seeds) {
            float value = eval("random(" + seed + ")");
            assertTrue(value >= 0.0f && value < 1.0f,
                    "random(" + seed + ") = " + value);
            assertTrue(seen.add(value), "seed " + seed + " collided");
        }
        assertNotEquals(eval("random(1)"), eval("random(2)"));
    }

    @Test
    void wrongArityAndBoolArgsFailClosed() {
        assertThrows(CemParseException.class,
                () -> CemExprParser.parseFloat("random(1, 2)", null));
        assertThrows(CemParseException.class,
                () -> CemExprParser.parseFloat("random(true)", null));
    }
}
