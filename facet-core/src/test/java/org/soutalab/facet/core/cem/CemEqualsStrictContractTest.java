package org.soutalab.facet.core.cem;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * OptiFine CEM documents {@code equals(x, y, margin)} as the strict
 * inequality {@code |x - y| < margin} (OptiDocs, CEM Animation /
 * Functions). The exact-boundary case is therefore false. Evaluated
 * through the production parser (#2294).
 */
class CemEqualsStrictContractTest {

    private static boolean eval(String expr) {
        CemState state = new CemState(0, new float[0], new CemSmoother());
        return CemExprParser.parseBool(expr, null)
                .evalBool(state, CemRenderContext.defaults());
    }

    @Test
    void documentedExamples() {
        assertTrue(eval("equals(3, 6, 4)"));
        assertTrue(eval("equals(0.05, 10, 10)"));
        assertFalse(eval("equals(0.83, 0.06, 0.2)"));
    }

    @Test
    void exactBoundaryIsFalse() {
        // |1 - 2| = 1 is not < 1.
        assertFalse(eval("equals(1, 2, 1)"));
        assertFalse(eval("equals(2, 1, 1)"));
        assertFalse(eval("equals(0, 0.5, 0.5)"));
        // Just inside the margin still holds.
        assertTrue(eval("equals(1, 2, 1.0001)"));
        assertTrue(eval("equals(5, 5, 0.1)"));
    }
}
