package org.soutalab.facet.core.cem;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

/**
 * OptiFine CEM documents {@code lerp(k, x, y)} - linear interpolation
 * of {@code k} between {@code x} and {@code y}, factor first:
 * {@code ((1 - k) * x) + (k * y)} (OptiDocs, CEM Animation /
 * Functions). Evaluated through the production parser.
 */
class CemLerpContractTest {

    private static final float EPS = 1e-6f;

    private static float eval(String expr) {
        CemState state = new CemState(0, new float[0], new CemSmoother());
        return CemExprParser.parseFloat(expr, null)
                .evalFloat(state, CemRenderContext.defaults());
    }

    @Test
    void endpointsAndMidpoint() {
        assertEquals(10.0f, eval("lerp(0, 10, 20)"), EPS);
        assertEquals(20.0f, eval("lerp(1, 10, 20)"), EPS);
        assertEquals(15.0f, eval("lerp(0.5, 10, 20)"), EPS);
        assertEquals(12.5f, eval("lerp(0.25, 10, 20)"), EPS);
    }

    @Test
    void factorComesFirstAndExtrapolates() {
        // k outside [0, 1] extrapolates along the same line; a
        // factor-last reading would give different values here.
        assertEquals(30.0f, eval("lerp(2, 10, 20)"), EPS);
        assertEquals(0.0f, eval("lerp(-1, 10, 20)"), EPS);
        // Reversed interval interpolates downward.
        assertEquals(15.0f, eval("lerp(0.5, 20, 10)"), EPS);
        assertEquals(-5.0f, eval("lerp(0.5, -10, 0)"), EPS);
    }

    @Test
    void wrongArityAndBoolArgsFailClosed() {
        assertThrows(CemParseException.class,
                () -> CemExprParser.parseFloat("lerp(0.5, 10)", null));
        assertThrows(CemParseException.class,
                () -> CemExprParser.parseFloat("lerp(0.5, 10, 20, 30)", null));
        assertThrows(CemParseException.class,
                () -> CemExprParser.parseFloat("lerp(true, 10, 20)", null));
    }
}
