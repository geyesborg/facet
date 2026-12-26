package org.soutalab.facet.shader.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * An {@link AlphaTest} is frozen once built: a null function only
 * surfaced later as an unnamed {@code NullPointerException} inside
 * {@code toExpression}, and a non-finite reference baked a threshold
 * that discards or keeps every fragment. The {@code alphaTest.<pass>}
 * parser already refuses both shapes; direct construction now does
 * too. Finite references outside 0..1 stay accepted, as before.
 */
class AlphaTestConstructorContractTest {

    @Test
    void nullFunctionIsRefusedNamingTheField() {
        NullPointerException e = assertThrows(NullPointerException.class,
                () -> new AlphaTest(null, 0.5f));
        assertEquals("function", e.getMessage());
    }

    @Test
    void nonFiniteReferenceIsRefusedNamingTheField() {
        for (float reference : new float[] {Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY}) {
            IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                    () -> new AlphaTest(AlphaTestFunction.GREATER, reference));
            assertTrue(e.getMessage().contains("reference"), e.getMessage());
        }
    }

    @Test
    void ordinaryAndOutOfRangeFiniteReferencesAreUnchanged() {
        assertEquals(AlphaTestFunction.ALWAYS, AlphaTest.ALWAYS.getFunction());
        assertEquals(0.0f, AlphaTest.ALWAYS.getReference());
        AlphaTest below = new AlphaTest(AlphaTestFunction.GREATER, -0.5f);
        assertEquals(-0.5f, below.getReference());
        AlphaTest above = new AlphaTest(AlphaTestFunction.GREATER, 1.5f);
        assertEquals(1.5f, above.getReference());
        assertEquals(new AlphaTest(AlphaTestFunction.LESS, 0.5f),
                new AlphaTest(AlphaTestFunction.LESS, 0.5f));
        assertTrue(new AlphaTest(AlphaTestFunction.LESS, 0.5f).toExpression("    ")
                .contains("gl_FragData[0].a < iris_currentAlphaTest"));
    }
}
