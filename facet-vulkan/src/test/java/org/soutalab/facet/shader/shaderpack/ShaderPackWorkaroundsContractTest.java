package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/**
 * The OGL 2.1 workaround disables Complementary's
 * {@code TAA_MOVEMENT_IMPROVEMENT_FILTER} define. It matched by raw
 * substring, so a longer macro name starting with that spelling
 * ({@code ..._FILTER_V2}) was commented out as if it were the same
 * define, while the spaced directive spellings the preprocessor accepts
 * ({@code # define}, tab separators) slipped past and kept the filter
 * the workaround exists to disable. The match is now the directive
 * itself: line-anchored, exact macro name at a word boundary.
 */
class ShaderPackWorkaroundsContractTest {

    private static final String DISABLED =
            "// #define TAA_MOVEMENT_IMPROVEMENT_FILTER // disabled: OGL 2.1 workaround";

    @Test
    void exactDefineIsDisabledAsBefore() {
        assertEquals(DISABLED + "\n",
                ShaderPackWorkarounds.apply("#define TAA_MOVEMENT_IMPROVEMENT_FILTER\n", 120));
        assertEquals(DISABLED + " 1\n",
                ShaderPackWorkarounds.apply("#define TAA_MOVEMENT_IMPROVEMENT_FILTER 1\n", 120));
        assertEquals(DISABLED + "(x) x\n",
                ShaderPackWorkarounds.apply("#define TAA_MOVEMENT_IMPROVEMENT_FILTER(x) x\n", 120));
        assertEquals(DISABLED + "\r\n",
                ShaderPackWorkarounds.apply("#define TAA_MOVEMENT_IMPROVEMENT_FILTER\r\n", 120));
    }

    @Test
    void longerMacroNamesStayEnabled() {
        assertEquals("#define TAA_MOVEMENT_IMPROVEMENT_FILTER_V2\n",
                ShaderPackWorkarounds.apply("#define TAA_MOVEMENT_IMPROVEMENT_FILTER_V2\n", 120));
        assertEquals("#define TAA_MOVEMENT_IMPROVEMENT_FILTER2\n",
                ShaderPackWorkarounds.apply("#define TAA_MOVEMENT_IMPROVEMENT_FILTER2\n", 120));
        assertEquals("#define TAA_MOVEMENT_IMPROVEMENT_FILTER_EXTRA\n" + DISABLED + "\n",
                ShaderPackWorkarounds.apply(
                        "#define TAA_MOVEMENT_IMPROVEMENT_FILTER_EXTRA\n"
                                + "#define TAA_MOVEMENT_IMPROVEMENT_FILTER\n", 120));
    }

    @Test
    void spacedDirectiveSpellingsAreDisabled() {
        assertEquals(DISABLED + "\n",
                ShaderPackWorkarounds.apply("# define  TAA_MOVEMENT_IMPROVEMENT_FILTER\n", 120));
        assertEquals(DISABLED + "\n",
                ShaderPackWorkarounds.apply("\t#define\tTAA_MOVEMENT_IMPROVEMENT_FILTER\n", 120));
    }

    @Test
    void nonDefinesAndNewerVersionsAreUntouched() {
        assertEquals("// #define TAA_MOVEMENT_IMPROVEMENT_FILTER\n",
                ShaderPackWorkarounds.apply("// #define TAA_MOVEMENT_IMPROVEMENT_FILTER\n", 120));
        assertEquals("#ifdef TAA_MOVEMENT_IMPROVEMENT_FILTER\n",
                ShaderPackWorkarounds.apply("#ifdef TAA_MOVEMENT_IMPROVEMENT_FILTER\n", 120));
        assertEquals("#define TAA_MOVEMENT_IMPROVEMENT_FILTER\n",
                ShaderPackWorkarounds.apply("#define TAA_MOVEMENT_IMPROVEMENT_FILTER\n", 450));
    }
}
