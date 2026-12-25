package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import org.junit.jupiter.api.Test;

/**
 * The workaround pattern requires the literal
 * {@code TAA_MOVEMENT_IMPROVEMENT_FILTER}, so a source without that
 * literal cannot match and must come back untouched — the same string,
 * proving the full-source regex scan and its copy were skipped. When
 * the literal is present the original pattern still decides: exact and
 * spaced defines are disabled, longer macro names and non-defines stay.
 */
class ShaderPackWorkaroundsAbsentLiteralScanContractTest {

    private static final String DISABLED =
            "// #define TAA_MOVEMENT_IMPROVEMENT_FILTER // disabled: OGL 2.1 workaround";

    @Test
    void absentLiteralReturnsSourceUntouched() {
        String plain = "#version 120\nvoid main() { gl_FragColor = vec4(1.0); }\n";
        assertSame(plain, ShaderPackWorkarounds.apply(plain, 120));
        String nearMiss = "#define TAA_MOVEMENT_IMPROVEMENT_FILTE\n"
                + "#define TAA_MOVEMENT_FILTER\n";
        assertSame(nearMiss, ShaderPackWorkarounds.apply(nearMiss, 120));
        assertSame("", ShaderPackWorkarounds.apply("", 120));
    }

    @Test
    void presentLiteralStillDecidedByPattern() {
        assertEquals(DISABLED + "\n",
                ShaderPackWorkarounds.apply("#define TAA_MOVEMENT_IMPROVEMENT_FILTER\n", 120));
        assertEquals(DISABLED + "\n",
                ShaderPackWorkarounds.apply("\t# define\tTAA_MOVEMENT_IMPROVEMENT_FILTER\n", 120));
        assertEquals("#define TAA_MOVEMENT_IMPROVEMENT_FILTER_V2\n",
                ShaderPackWorkarounds.apply("#define TAA_MOVEMENT_IMPROVEMENT_FILTER_V2\n", 120));
        assertEquals("// #define TAA_MOVEMENT_IMPROVEMENT_FILTER\n",
                ShaderPackWorkarounds.apply("// #define TAA_MOVEMENT_IMPROVEMENT_FILTER\n", 120));
        assertEquals("#ifdef TAA_MOVEMENT_IMPROVEMENT_FILTER\n",
                ShaderPackWorkarounds.apply("#ifdef TAA_MOVEMENT_IMPROVEMENT_FILTER\n", 120));
    }

    @Test
    void newerVersionsStayUntouched() {
        String define = "#define TAA_MOVEMENT_IMPROVEMENT_FILTER\n";
        assertSame(define, ShaderPackWorkarounds.apply(define, 450));
    }
}
