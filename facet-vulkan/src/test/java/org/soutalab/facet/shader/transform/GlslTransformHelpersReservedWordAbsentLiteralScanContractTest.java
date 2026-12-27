package org.soutalab.facet.shader.transform;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import org.junit.jupiter.api.Test;

/**
 * {@code renameReservedWords} scans whole word tokens in place. When no
 * token is one of the eight reserved words the source returns as itself;
 * a whole-token reserved word renames exactly as the old word-boundary
 * pattern did, and longer identifiers or capitalised near-misses keep
 * missing exactly as before.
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
        // A literal inside a longer token is not a whole-token match.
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
