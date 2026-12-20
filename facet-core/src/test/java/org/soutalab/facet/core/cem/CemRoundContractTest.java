package org.soutalab.facet.core.cem;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * OptiFine CEM {@code round(x)} is the nearest-integer member of the
 * floor/ceil family and must stay in the float domain. Routing it
 * through {@code Math.round(float)} narrowed the result to int range:
 * {@code round(3000000000)} returned 2147483648 instead of 3000000000,
 * {@code round(NaN)} returned 0, and {@code round(+-Inf)} returned
 * +-2147483648. The fix evaluates in double domain with the same
 * half-up ties, so results saturate at the float domain's own bounds.
 * Evaluated through the production parser.
 */
class CemRoundContractTest {

    private static final float EPS = 1e-5f;

    private static float eval(String expr) {
        CemState state = new CemState(0, new float[0], new CemSmoother());
        return CemExprParser.parseFloat(expr, null)
                .evalFloat(state, CemRenderContext.defaults());
    }

    @Test
    void ordinaryValuesKeepHalfUpTies() {
        assertEquals(0.0f, eval("round(0)"), EPS);
        assertEquals(2.0f, eval("round(2.4)"), EPS);
        assertEquals(3.0f, eval("round(2.5)"), EPS);
        assertEquals(1.0f, eval("round(0.6)"), EPS);
        assertEquals(-2.0f, eval("round(0-2.5)"), EPS);
        assertEquals(-3.0f, eval("round(0-2.6)"), EPS);
    }

    @Test
    void magnitudesBeyondIntRangeStayInFloatDomain() {
        // Math.round(float) clamped every one of these to +-2147483648.
        assertEquals(3.0e9f, eval("round(3000000000)"), EPS);
        assertEquals(-3.0e9f, eval("round(0-3000000000)"), EPS);
        assertEquals(1.0e11f, eval("round(100000000000)"), EPS);
    }

    @Test
    void nonFiniteInputsPropagate() {
        assertTrue(Float.isNaN(eval("round(0/0)")), "round(NaN) must stay NaN");
        assertEquals(Float.POSITIVE_INFINITY, eval("round(1/0)"), 0.0f);
        assertEquals(Float.NEGATIVE_INFINITY, eval("round(0-1/0)"), 0.0f);
    }
}
