package org.soutalab.facet.shader.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;

import org.junit.jupiter.api.Test;

/**
 * Exact canonical {@code alphaTest.<pass>} spellings resolve directly
 * instead of paying the ASCII-upper scan (plus a builder and copy for
 * the lower-case names) on the way to {@code valueOf}. Mixed-case,
 * padded, garbage and lookalike spellings keep the general path and
 * resolve or refuse exactly as before.
 */
class AlphaTestFunctionExactSpellingContractTest {

    @Test
    void exactUpperAndLowerSpellingsResolve() {
        assertEquals(Optional.of(AlphaTestFunction.NEVER), AlphaTestFunction.fromString("NEVER"));
        assertEquals(Optional.of(AlphaTestFunction.NEVER), AlphaTestFunction.fromString("never"));
        assertEquals(Optional.of(AlphaTestFunction.LESS), AlphaTestFunction.fromString("LESS"));
        assertEquals(Optional.of(AlphaTestFunction.LESS), AlphaTestFunction.fromString("less"));
        assertEquals(Optional.of(AlphaTestFunction.EQUAL), AlphaTestFunction.fromString("EQUAL"));
        assertEquals(Optional.of(AlphaTestFunction.EQUAL), AlphaTestFunction.fromString("equal"));
        assertEquals(Optional.of(AlphaTestFunction.LEQUAL), AlphaTestFunction.fromString("LEQUAL"));
        assertEquals(Optional.of(AlphaTestFunction.LEQUAL), AlphaTestFunction.fromString("lequal"));
        assertEquals(Optional.of(AlphaTestFunction.GREATER), AlphaTestFunction.fromString("GREATER"));
        assertEquals(Optional.of(AlphaTestFunction.GREATER), AlphaTestFunction.fromString("greater"));
        assertEquals(Optional.of(AlphaTestFunction.NOTEQUAL), AlphaTestFunction.fromString("NOTEQUAL"));
        assertEquals(Optional.of(AlphaTestFunction.NOTEQUAL), AlphaTestFunction.fromString("notequal"));
        assertEquals(Optional.of(AlphaTestFunction.GEQUAL), AlphaTestFunction.fromString("GEQUAL"));
        assertEquals(Optional.of(AlphaTestFunction.GEQUAL), AlphaTestFunction.fromString("gequal"));
        assertEquals(Optional.of(AlphaTestFunction.ALWAYS), AlphaTestFunction.fromString("ALWAYS"));
        assertEquals(Optional.of(AlphaTestFunction.ALWAYS), AlphaTestFunction.fromString("always"));
        assertEquals(Optional.of(AlphaTestFunction.ALWAYS), AlphaTestFunction.fromString("GL_ALWAYS"));
        assertEquals(Optional.of(AlphaTestFunction.ALWAYS), AlphaTestFunction.fromString("gl_always"));
    }

    @Test
    void mixedCaseAndAsciiPaddedSpellingsUnchanged() {
        assertEquals(Optional.of(AlphaTestFunction.GREATER), AlphaTestFunction.fromString("Greater"));
        assertEquals(Optional.of(AlphaTestFunction.NOTEQUAL), AlphaTestFunction.fromString("NotEqual"));
        assertEquals(Optional.of(AlphaTestFunction.ALWAYS), AlphaTestFunction.fromString(" Gl_Always "));
        assertEquals(Optional.of(AlphaTestFunction.LEQUAL), AlphaTestFunction.fromString("\tlequal\r\n"));
        assertEquals(Optional.of(AlphaTestFunction.LESS), AlphaTestFunction.fromString(" LESS "));
    }

    @Test
    void garbageAndLookalikeSpellingsStillRefuse() {
        assertTrue(AlphaTestFunction.fromString("sometimes").isEmpty());
        assertTrue(AlphaTestFunction.fromString("").isEmpty());
        assertTrue(AlphaTestFunction.fromString("GL_LESS").isEmpty(), "only GL_ALWAYS carries the prefix");
        assertTrue(AlphaTestFunction.fromString("gl_less").isEmpty());
        assertTrue(AlphaTestFunction.fromString("le\u017fs").isEmpty());
        assertTrue(AlphaTestFunction.fromString("gl_alway\u017f").isEmpty());
        assertTrue(AlphaTestFunction.fromString("\u2003LESS").isEmpty());
        assertTrue(AlphaTestFunction.fromString("\u001cLESS").isEmpty());
    }
}
