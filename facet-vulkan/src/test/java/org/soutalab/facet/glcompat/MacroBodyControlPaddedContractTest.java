package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import org.junit.jupiter.api.Test;

/**
 * A control-padded {@code #define} body keeps its pad, like an em-space pad
 * already did, instead of {@code String.trim} stripping the control so the
 * value lands canonical or a function-like body is skipped as function-like.
 */
class MacroBodyControlPaddedContractTest {

    @Test
    void controlPaddedBodiesKeepTheirPad() {
        assertEquals("\u001c1", CompatShaderTransformer.macroBody("\u001c1"));
        assertEquals("1\u001d", CompatShaderTransformer.macroBody("1\u001d"));
        assertEquals("\u0001(x) x \u0001", CompatShaderTransformer.macroBody(" \u0001(x) x \u0001 "));
        assertFalse(CompatShaderTransformer.macroBody("\u001c(x) x").startsWith("("));
    }

    @Test
    void canonicalAndAsciiPaddedBodiesAreUnchanged() {
        assertEquals("1", CompatShaderTransformer.macroBody("1"));
        assertEquals("1", CompatShaderTransformer.macroBody(" 1 "));
        assertEquals("(x) x", CompatShaderTransformer.macroBody("\t\n\u000b(x) x\f\r"));
        assertEquals("", CompatShaderTransformer.macroBody(" \t "));
    }

    @Test
    void unicodePaddedBodiesStillKeepTheirPad() {
        assertEquals("\u20031", CompatShaderTransformer.macroBody("\u20031"));
        assertEquals("1\u2003", CompatShaderTransformer.macroBody("1\u2003"));
        assertEquals("", CompatShaderTransformer.macroBody(""));
    }
}
