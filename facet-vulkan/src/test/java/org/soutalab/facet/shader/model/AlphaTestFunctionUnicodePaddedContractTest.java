package org.soutalab.facet.shader.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;

import org.junit.jupiter.api.Test;

/**
 * A Unicode or separator-padded alpha-test function keeps its pad and misses
 * as unknown, instead of {@code String.strip} removing it so a padded
 * {@code GREATER} / {@code GL_ALWAYS} is recognised as canonical.
 */
class AlphaTestFunctionUnicodePaddedContractTest {

    @Test
    void unicodeAndSeparatorPaddedFunctionsMiss() {
        assertTrue(AlphaTestFunction.fromString("\u2003GREATER").isEmpty());
        assertTrue(AlphaTestFunction.fromString("GREATER\u2003").isEmpty());
        assertTrue(AlphaTestFunction.fromString("\u001cGREATER").isEmpty());
        assertTrue(AlphaTestFunction.fromString("GL_ALWAYS\u001d").isEmpty());
        assertTrue(AlphaTestFunction.fromString("\u2003greater").isEmpty());
    }

    @Test
    void canonicalLowercaseAndAsciiPaddedFunctionsAreUnchanged() {
        assertEquals(Optional.of(AlphaTestFunction.GREATER), AlphaTestFunction.fromString("GREATER"));
        assertEquals(Optional.of(AlphaTestFunction.GREATER), AlphaTestFunction.fromString("greater"));
        assertEquals(Optional.of(AlphaTestFunction.ALWAYS), AlphaTestFunction.fromString(" Gl_Always "));
        assertEquals(Optional.of(AlphaTestFunction.LEQUAL), AlphaTestFunction.fromString("\tLEQUAL\r\n"));
        assertTrue(AlphaTestFunction.fromString("sometimes").isEmpty());
        assertEquals("x", AlphaTestFunction.asciiStrip("\u000b\fx\f\r"));
        assertEquals("\u2003", AlphaTestFunction.asciiStrip("\u2003"));
    }
}
