package org.soutalab.facet.core.cem;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/**
 * OptiFine CEM trig is degree-based (OptiDocs, CEM Animation /
 * Functions): {@code sin/cos/tan} take degrees and
 * {@code asin/acos/atan} return degrees, while {@code atan2}'s
 * documented example is the radian value. Values below are the
 * documented examples, evaluated through the production parser.
 */
class CemTrigDegreesContractTest {

    private static final float EPS = 1e-4f;

    private static float eval(String expr) {
        CemState state = new CemState(0, new float[0], new CemSmoother());
        return CemExprParser.parseFloat(expr, null)
                .evalFloat(state, CemRenderContext.defaults());
    }

    @Test
    void forwardTrigTakesDegrees() {
        assertEquals(0.5735764f, eval("sin(35)"), EPS);
        assertEquals(-0.1736482f, eval("cos(100)"), EPS);
        assertEquals(1.1917536f, eval("tan(50)"), EPS);
        assertEquals(1.0f, eval("sin(90)"), EPS);
        assertEquals(-1.0f, eval("cos(180)"), EPS);
        // The documented composite example.
        assertEquals(500.5735764f, eval("sin(35) + max(5, 50, 500)"), 1e-3f);
    }

    @Test
    void inverseTrigReturnsDegrees() {
        assertEquals(34.99465f, eval("asin(0.5735)"), EPS);
        assertEquals(99.99720f, eval("acos(-0.1736)"), EPS);
        assertEquals(49.99873f, eval("atan(1.1917)"), EPS);
        // Round trips through the degree-based pair.
        assertEquals(35.0f, eval("asin(sin(35))"), EPS);
        assertEquals(0.5f, eval("cos(acos(0.5))"), EPS);
    }

    @Test
    void atan2AndConvertersKeepTheirUnits() {
        // Documented atan2 example is the radian value; unchanged.
        assertEquals(0.3217506f, eval("atan2(1, 3)"), EPS);
        assertEquals(1.5707963f, eval("torad(90)"), EPS);
        assertEquals(89.99448f, eval("todeg(1.5707)"), EPS);
    }
}
