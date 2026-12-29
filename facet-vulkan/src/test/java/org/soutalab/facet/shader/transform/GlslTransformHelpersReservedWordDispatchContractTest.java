package org.soutalab.facet.shader.transform;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import org.junit.jupiter.api.Test;

/**
 * Second-round perf seat 197 under #1822: {@code renameReservedWords}
 * checked every word token in the shader by iterating the eight-word
 * reserved set. It now dispatches on token length, then first char for
 * the four 6-letter words, so an ordinary token costs one switch
 * instead of up to eight length checks at shader-compile time. The
 * ruling is unchanged: only a whole token that is exactly one of the
 * eight reserved words renames, at GLSL 130+, and no match returns the
 * source itself. These pins cover every dispatch arm; the speed proof
 * is the seat bench, since behaviour alone cannot fail on the old
 * shape.
 */
class GlslTransformHelpersReservedWordDispatchContractTest {

    @Test
    void everyDispatchArmRenames() {
        // Lengths 5, 8, 9, 10 and each 6-letter first char.
        assertEquals("facet_resv_patch facet_resv_resource facet_resv_partition"
                        + " facet_resv_subroutine",
                GlslTransformHelpers.renameReservedWords(
                        "patch resource partition subroutine", 330));
        assertEquals("facet_resv_sample facet_resv_common facet_resv_active"
                        + " facet_resv_filter",
                GlslTransformHelpers.renameReservedWords(
                        "sample common active filter", 330));
        assertEquals("(facet_resv_sample,facet_resv_patch)",
                GlslTransformHelpers.renameReservedWords("(sample,patch)", 130));
    }

    @Test
    void sameLengthNearMissesStayUntouched() {
        // Same length and first char, wrong tail; same length, wrong
        // first char; capitalised forms.
        String near = "samplf commom activi filtef patcf resourcf partitioo"
                + " subroutinf xample bbcdef abcdef abcde abcdefgh abcdefghi"
                + " abcdefghij Sample Common Active Filter Patch Resource";
        assertSame(near, GlslTransformHelpers.renameReservedWords(near, 330));
        // A near-miss beside a real word does not block the real rename.
        assertEquals("samplf facet_resv_sample patcf facet_resv_patch",
                GlslTransformHelpers.renameReservedWords(
                        "samplf sample patcf patch", 330));
    }

    @Test
    void gluedAndOtherLengthsStayUntouched() {
        String glued = "samples commonly actives filters patches resources"
                + " partitions subroutines mysample _sample sample_ 9sample"
                + " sample9 a ab abc abcd abcdefg abcdefghijk";
        assertSame(glued, GlslTransformHelpers.renameReservedWords(glued, 330));
        String plain = "void main() { gl_FragColor = vec4(1.0); }";
        assertSame(plain, GlslTransformHelpers.renameReservedWords(plain, 330));
    }

    @Test
    void nullEmptyAndPre130Unchanged() {
        assertNull(GlslTransformHelpers.renameReservedWords(null, 330));
        assertSame("", GlslTransformHelpers.renameReservedWords("", 330));
        String present = "float sample;";
        assertSame(present, GlslTransformHelpers.renameReservedWords(present, 129));
    }
}
