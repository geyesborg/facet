package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import org.junit.jupiter.api.Test;

/**
 * When the macro name was present, the workaround still ran a
 * full-source regex {@code replaceAll} to decide, even when the only
 * occurrences were non-defines ({@code #ifdef}, a longer macro name, an
 * already commented-out line). The directive is now scanned in place
 * from each occurrence, with the pattern's rulings kept exactly:
 * line-anchored, spaced spellings disabled, longer names and
 * non-defines untouched and returned as the same string.
 */
class ShaderPackWorkaroundsDirectiveScanContractTest {

    private static final String DISABLED =
            "// #define TAA_MOVEMENT_IMPROVEMENT_FILTER // disabled: OGL 2.1 workaround";

    @Test
    void presentButNotADefineReturnsSourceUntouched() {
        String ifdef = "#ifdef TAA_MOVEMENT_IMPROVEMENT_FILTER\nvoid main() {}\n";
        assertSame(ifdef, ShaderPackWorkarounds.apply(ifdef, 120));
        String longer = "#define TAA_MOVEMENT_IMPROVEMENT_FILTER_V2\n";
        assertSame(longer, ShaderPackWorkarounds.apply(longer, 120));
        String commented = "// #define TAA_MOVEMENT_IMPROVEMENT_FILTER\n";
        assertSame(commented, ShaderPackWorkarounds.apply(commented, 120));
        String midLine = "x #define TAA_MOVEMENT_IMPROVEMENT_FILTER\n";
        assertSame(midLine, ShaderPackWorkarounds.apply(midLine, 120));
    }

    @Test
    void everyDefineSpellingIsDisabled() {
        assertEquals(DISABLED + "\n",
                ShaderPackWorkarounds.apply("#define TAA_MOVEMENT_IMPROVEMENT_FILTER\n", 120));
        assertEquals(DISABLED + " 1\n",
                ShaderPackWorkarounds.apply("  # define\tTAA_MOVEMENT_IMPROVEMENT_FILTER 1\n", 120));
        assertEquals(DISABLED + "(x)\n",
                ShaderPackWorkarounds.apply("\t#define TAA_MOVEMENT_IMPROVEMENT_FILTER(x)\n", 120));
        assertEquals("head\n" + DISABLED + "\r\ntail\n",
                ShaderPackWorkarounds.apply(
                        "head\n#define TAA_MOVEMENT_IMPROVEMENT_FILTER\r\ntail\n", 120));
        assertEquals(DISABLED,
                ShaderPackWorkarounds.apply("#define TAA_MOVEMENT_IMPROVEMENT_FILTER", 120));
    }

    @Test
    void mixedOccurrencesOnlyDisableTheDefine() {
        assertEquals("#ifdef TAA_MOVEMENT_IMPROVEMENT_FILTER\n" + DISABLED + "\n"
                        + "#define TAA_MOVEMENT_IMPROVEMENT_FILTER_V2\n" + DISABLED + " 1\n",
                ShaderPackWorkarounds.apply(
                        "#ifdef TAA_MOVEMENT_IMPROVEMENT_FILTER\n"
                                + "#define TAA_MOVEMENT_IMPROVEMENT_FILTER\n"
                                + "#define TAA_MOVEMENT_IMPROVEMENT_FILTER_V2\n"
                                + "#define TAA_MOVEMENT_IMPROVEMENT_FILTER 1\n", 120));
    }

    @Test
    void newerVersionsStayUntouched() {
        String define = "#define TAA_MOVEMENT_IMPROVEMENT_FILTER\n";
        assertSame(define, ShaderPackWorkarounds.apply(define, 450));
    }
}
