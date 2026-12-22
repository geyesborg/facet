package org.soutalab.facet.shader.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;

import org.junit.jupiter.api.Test;

/**
 * Function names are ASCII: a Unicode case-fold spelling of an
 * {@code alphaTest.<pass>} function refuses as unknown like any mistyped
 * name, instead of landing as the canonical function because
 * {@code String.toUpperCase} folded it. ASCII case still resolves.
 */
class AlphaTestFunctionUnicodeCaseFoldContractTest {

    @Test
    void unicodeCaseFoldSpellingsRefuse() {
        assertTrue(AlphaTestFunction.fromString("le\u017fs").isEmpty());
        assertTrue(AlphaTestFunction.fromString("LE\u017fS").isEmpty());
        assertTrue(AlphaTestFunction.fromString("gl_alway\u017f").isEmpty());
        assertTrue(AlphaTestFunction.fromString("alway\u017f").isEmpty());
        assertTrue(AlphaTestFunction.fromString(" le\u017fs ").isEmpty());
    }

    @Test
    void asciiCaseAndPadsStillResolve() {
        assertEquals(Optional.of(AlphaTestFunction.LESS), AlphaTestFunction.fromString("LESS"));
        assertEquals(Optional.of(AlphaTestFunction.LESS), AlphaTestFunction.fromString("less"));
        assertEquals(Optional.of(AlphaTestFunction.GREATER), AlphaTestFunction.fromString("Greater"));
        assertEquals(Optional.of(AlphaTestFunction.ALWAYS), AlphaTestFunction.fromString("gl_always"));
        assertEquals(Optional.of(AlphaTestFunction.ALWAYS), AlphaTestFunction.fromString(" Gl_Always "));
        assertEquals(Optional.of(AlphaTestFunction.LEQUAL), AlphaTestFunction.fromString("\tlequal\r\n"));
    }

    @Test
    void garbageAndUnicodePadsStillRefuse() {
        assertTrue(AlphaTestFunction.fromString("sometimes").isEmpty());
        assertTrue(AlphaTestFunction.fromString("").isEmpty());
        assertTrue(AlphaTestFunction.fromString("GL_LESS").isEmpty(), "only GL_ALWAYS carries the prefix");
        assertTrue(AlphaTestFunction.fromString("\u2003LESS").isEmpty());
        assertTrue(AlphaTestFunction.fromString("\u001cLESS").isEmpty());
    }
}
