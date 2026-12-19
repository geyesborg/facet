package org.soutalab.facet.core.cem;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/**
 * OptiFine CEM {@code frac(x)} is the sign-preserving fractional
 * part (OptiDocs, CEM Animation / Functions): {@code frac(3.25)}
 * is 0.25 and {@code frac(-9.99992)} is -0.99992, i.e. truncation
 * toward zero, not {@code x - floor(x)}. Values below are the
 * documented examples plus sign/edge cases, evaluated through the
 * production parser.
 */
class CemFracSignContractTest {

    private static final float EPS = 1e-5f;

    private static float eval(String expr) {
        CemState state = new CemState(0, new float[0], new CemSmoother());
        return CemExprParser.parseFloat(expr, null)
                .evalFloat(state, CemRenderContext.defaults());
    }

    @Test
    void documentedExamples() {
        assertEquals(0.25f, eval("frac(3.25)"), EPS);
        assertEquals(-0.99992f, eval("frac(-9.99992)"), EPS);
    }

    @Test
    void negativeInputsKeepTheirSign() {
        assertEquals(-0.25f, eval("frac(-0.25)"), EPS);
        assertEquals(-0.5f, eval("frac(-1.5)"), EPS);
        // No ~1 jump as a phase value crosses below zero.
        assertEquals(-0.001f, eval("frac(-2.001)"), EPS);
        assertEquals(0.999f, eval("frac(2.999)"), EPS);
    }

    @Test
    void integersAndZeroAreZero() {
        assertEquals(0.0f, eval("frac(0)"), EPS);
        assertEquals(0.0f, eval("frac(3)"), EPS);
        assertEquals(0.0f, eval("frac(-3)"), EPS);
    }
}
