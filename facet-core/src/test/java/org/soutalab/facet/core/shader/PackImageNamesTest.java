package org.soutalab.facet.core.shader;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The storage-image spelling contract (shadow hunt H2-04): a render target
 * addressed as {@code colorimg<N>} or {@code shadowcolorimg<N>} is the same
 * target as {@code colortex<N>} / {@code shadowcolor<N>}, and every other
 * spelling passes through untouched - including the prefixes themselves with
 * an out-of-range or non-numeric suffix, which name no target at all.
 */
class PackImageNamesTest {

    @Test
    void colorImageSpellingsMapToColorTargets() {
        assertEquals("colortex0", PackImageNames.canonical("colorimg0"));
        assertEquals("colortex7", PackImageNames.canonical("colorimg7"));
        assertEquals("colortex15", PackImageNames.canonical("colorimg15"));
    }

    @Test
    void shadowColorImageSpellingsMapToShadowColorTargets() {
        assertEquals("shadowcolor0", PackImageNames.canonical("shadowcolorimg0"));
        assertEquals("shadowcolor7", PackImageNames.canonical("shadowcolorimg7"));
    }

    @Test
    void outOfRangeAndMalformedSuffixesPassThrough() {
        assertEquals("colorimg16", PackImageNames.canonical("colorimg16"));
        assertEquals("shadowcolorimg8", PackImageNames.canonical("shadowcolorimg8"));
        assertEquals("colorimg", PackImageNames.canonical("colorimg"));
        assertEquals("colorimgx", PackImageNames.canonical("colorimgx"));
        assertEquals("colorimg-1", PackImageNames.canonical("colorimg-1"));
    }

    @Test
    void unrelatedNamesPassThroughUnchanged() {
        assertEquals("colortex0", PackImageNames.canonical("colortex0"));
        assertEquals("shadowcolor0", PackImageNames.canonical("shadowcolor0"));
        assertEquals("shadowtex0", PackImageNames.canonical("shadowtex0"));
        assertEquals("depthtex1", PackImageNames.canonical("depthtex1"));
        assertEquals("voxelimg", PackImageNames.canonical("voxelimg"));
        assertEquals("", PackImageNames.canonical(""));
    }

    @Test
    void nullPassesThrough() {
        assertNull(PackImageNames.canonical(null));
    }

    @Test
    void storageSpellingPredicateMatchesOnlyTheMappedForms() {
        assertTrue(PackImageNames.isStorageImageSpelling("colorimg3"));
        assertTrue(PackImageNames.isStorageImageSpelling("shadowcolorimg2"));
        assertFalse(PackImageNames.isStorageImageSpelling("colorimg16"));
        assertFalse(PackImageNames.isStorageImageSpelling("colortex3"));
        assertFalse(PackImageNames.isStorageImageSpelling(null));
    }
}
