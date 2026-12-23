package org.soutalab.facet.glcompat;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The {@code angelica.dumpShaders} switch resolves through the tree's
 * switch grammar: {@code =1} and a padded {@code " true "} dump shaders
 * as asked instead of raw {@code Boolean.parseBoolean} silently reading
 * them as off at both dump sites ({@code compat_shaders} here and
 * {@code ffp_shaders} in {@code ShaderManager}, which resolves through
 * the same {@code DebugProps} grammar directly). Drives the pure
 * production seam;
 * unset/unrecognised values and control/Unicode pads stay off.
 */
class CompatShaderTransformerDumpShadersGrammarContractTest {

    @Test
    void acceptsOneAndAsciiPaddedTrue() {
        assertTrue(CompatShaderTransformer.dumpShaders("1"));
        assertTrue(CompatShaderTransformer.dumpShaders(" true "));
        assertTrue(CompatShaderTransformer.dumpShaders("\tTRUE\r\n"));
        assertTrue(CompatShaderTransformer.dumpShaders("true"));
        assertTrue(CompatShaderTransformer.dumpShaders("TrUe"));
    }

    @Test
    void offSpellingsAndUnrecognisedStayOff() {
        assertFalse(CompatShaderTransformer.dumpShaders(null));
        assertFalse(CompatShaderTransformer.dumpShaders(""));
        assertFalse(CompatShaderTransformer.dumpShaders("0"));
        assertFalse(CompatShaderTransformer.dumpShaders(" false "));
        assertFalse(CompatShaderTransformer.dumpShaders("false"));
        assertFalse(CompatShaderTransformer.dumpShaders("garbage"));
        assertFalse(CompatShaderTransformer.dumpShaders("\u2003true"));
        assertFalse(CompatShaderTransformer.dumpShaders("true\u001c"));
    }
}
