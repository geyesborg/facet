package org.soutalab.facet.shader.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;

import org.junit.jupiter.api.Test;

/**
 * Perf seat 269 under #1822: the mixed-case fallback in
 * {@code AlphaTestFunction.fromString} resolved names with
 * {@code valueOf} inside a try/catch, so every mistyped pack
 * spelling threw and caught an {@code IllegalArgumentException}
 * before being refused. The exact switch on the ASCII-uppered
 * token refuses without throwing; canonical, lower/mixed-case,
 * padded, Unicode and null behaviour are unchanged.
 */
class AlphaTestFunctionExactSwitchContractTest {

    @Test
    void everyCanonicalAndCaseVariantResolves() {
        for (AlphaTestFunction function : AlphaTestFunction.values()) {
            assertEquals(Optional.of(function),
                    AlphaTestFunction.fromString(function.name()));
            assertEquals(Optional.of(function), AlphaTestFunction
                    .fromString(function.name().toLowerCase(java.util.Locale.ROOT)));
        }
        assertEquals(Optional.of(AlphaTestFunction.GREATER),
                AlphaTestFunction.fromString("Greater"));
        assertEquals(Optional.of(AlphaTestFunction.LEQUAL),
                AlphaTestFunction.fromString("lEqUaL"));
        assertEquals(Optional.of(AlphaTestFunction.ALWAYS),
                AlphaTestFunction.fromString("GL_ALWAYS"));
        assertEquals(Optional.of(AlphaTestFunction.ALWAYS),
                AlphaTestFunction.fromString("gl_always"));
        assertEquals(Optional.of(AlphaTestFunction.ALWAYS),
                AlphaTestFunction.fromString("Gl_AlWaYs"));
        assertEquals(Optional.of(AlphaTestFunction.GREATER),
                AlphaTestFunction.fromString("  GREATER\t"));
    }

    @Test
    void unknownSpellingsStayEmpty() {
        for (String name : new String[] {
                "GREATER_", "GL_LESS", "GL_GREATER", "", "  ",
                "GREATER THAN", "ALWAY",
                // Unicode lookalikes never fold onto a canonical name:
                // long s in LESS, dotless i in EQUAL's neighbour.
                "LE\u017fS", "GL_ALWAY\u017f", "\u2003GREATER"}) {
            assertTrue(AlphaTestFunction.fromString(name).isEmpty(), name);
        }
    }

    @Test
    void nullStillThrows() {
        assertThrows(NullPointerException.class,
                () -> AlphaTestFunction.fromString(null));
    }
}
