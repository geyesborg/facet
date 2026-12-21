package org.soutalab.facet.shader.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;

import org.junit.jupiter.api.Test;

/**
 * Blend factors accept camelCase and the neighbouring format / ordering
 * enums are uppercased by their callers, so an {@code alphaTest.<pass>}
 * function spelled in any case ({@code greater}, {@code gl_always}) means
 * that function, not an unknown-function drop.
 */
class AlphaTestFunctionLowercaseContractTest {

    @Test
    void lowercaseAndMixedCaseSpellingsApply() {
        assertEquals(Optional.of(AlphaTestFunction.GREATER), AlphaTestFunction.fromString("greater"));
        assertEquals(Optional.of(AlphaTestFunction.GREATER), AlphaTestFunction.fromString("Greater"));
        assertEquals(Optional.of(AlphaTestFunction.LEQUAL), AlphaTestFunction.fromString("lequal"));
        assertEquals(Optional.of(AlphaTestFunction.NOTEQUAL), AlphaTestFunction.fromString("NotEqual"));
    }

    @Test
    void glAlwaysAnyCaseAndPaddedApplies() {
        assertEquals(Optional.of(AlphaTestFunction.ALWAYS), AlphaTestFunction.fromString("gl_always"));
        assertEquals(Optional.of(AlphaTestFunction.ALWAYS), AlphaTestFunction.fromString(" Gl_Always "));
    }

    @Test
    void uppercaseAndGarbageAreUnchanged() {
        assertEquals(Optional.of(AlphaTestFunction.GREATER), AlphaTestFunction.fromString("GREATER"));
        assertEquals(Optional.of(AlphaTestFunction.ALWAYS), AlphaTestFunction.fromString("GL_ALWAYS"));
        assertEquals(Optional.of(AlphaTestFunction.ALWAYS), AlphaTestFunction.fromString("ALWAYS"));
        assertTrue(AlphaTestFunction.fromString("sometimes").isEmpty());
        assertTrue(AlphaTestFunction.fromString("").isEmpty());
        assertTrue(AlphaTestFunction.fromString("GL_LESS").isEmpty(), "only GL_ALWAYS carries the prefix");
    }
}
