package org.soutalab.facet.shader.transform;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import org.junit.jupiter.api.Test;

/**
 * {@code renameReservedWords} skips its full-source reserved-word regex
 * scan when none of the eight literals the pattern requires is present.
 * An absent literal proves the pattern cannot match, so the result is
 * unchanged: when a literal is present the original word-boundary
 * pattern still decides, and longer identifiers or capitalised
 * near-misses keep missing exactly as before.
 */
class GlslTransformHelpersReservedWordAbsentLiteralScanContractTest {

    @Test
    void absentLiteralsReturnSameSource() {
        String plain = "void main() { float brightness = 1.0; gl_FragColor = vec4(brightness); }";
        assertSame(plain, GlslTransformHelpers.renameReservedWords(plain, 330));
        assertSame("", GlslTransformHelpers.renameReservedWords("", 330));
        // Capitalised near-misses contain none of the lowercase literals.
        String capitalised = "float Sample; float PATCH; float Active;";
        assertSame(capitalised, GlslTransformHelpers.renameReservedWords(capitalised, 330));
    }

    @Test
    void presentLiteralsStillRenamedByPattern() {
        assertEquals("float facet_resv_sample; float facet_resv_patch;",
                GlslTransformHelpers.renameReservedWords("float sample; float patch;", 330));
        assertEquals("facet_resv_common,facet_resv_filter(facet_resv_resource)",
                GlslTransformHelpers.renameReservedWords("common,filter(resource)", 130));
        assertEquals("float facet_resv_active; float facet_resv_subroutine;"
                        + " float facet_resv_partition;",
                GlslTransformHelpers.renameReservedWords(
                        "float active; float subroutine; float partition;", 450));
    }

    @Test
    void literalInsideLongerIdentifierLeftUntouched() {
        // The guard passes these through (a literal is present) and the
        // word-boundary pattern still finds nothing to rename.
        String longer = "float samples; float commonly; float myfilter; float patch2;";
        assertSame(longer, GlslTransformHelpers.renameReservedWords(longer, 330));
        assertEquals("float samples; float facet_resv_sample;",
                GlslTransformHelpers.renameReservedWords("float samples; float sample;", 330));
    }

    @Test
    void nullAndPre130Unchanged() {
        assertNull(GlslTransformHelpers.renameReservedWords(null, 330));
        String present = "float sample;";
        assertSame(present, GlslTransformHelpers.renameReservedWords(present, 120));
    }
}
