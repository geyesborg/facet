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

    @Test
    void hardwareSamplerSpellingsMapToTheShadowDepthTargets() {
        // Ledger R-208 (Complementary audit C4-03): the HW spellings sample
        // the same depth targets as the raw spellings; leaving them unmapped
        // sent the binding to the 1x1 white fallback and every hardware
        // comparison read "fully lit", erasing the pack's shadows whole.
        assertEquals("shadowtex0", PackImageNames.hardwareSamplerTarget("shadowtex0HW"));
        assertEquals("shadowtex1", PackImageNames.hardwareSamplerTarget("shadowtex1HW"));
    }

    @Test
    void hardwareSamplerMappingLeavesEveryOtherNameAlone() {
        assertEquals("shadowtex0", PackImageNames.hardwareSamplerTarget("shadowtex0"));
        assertEquals("shadowtex1", PackImageNames.hardwareSamplerTarget("shadowtex1"));
        // No third depth target exists, and the colour targets have no HW form.
        assertEquals("shadowtex2HW", PackImageNames.hardwareSamplerTarget("shadowtex2HW"));
        assertEquals("shadowcolor0HW", PackImageNames.hardwareSamplerTarget("shadowcolor0HW"));
        assertEquals("shadowtex0Hw", PackImageNames.hardwareSamplerTarget("shadowtex0Hw"));
        assertEquals("shadowtex0HWx", PackImageNames.hardwareSamplerTarget("shadowtex0HWx"));
        assertEquals("", PackImageNames.hardwareSamplerTarget(""));
        assertNull(PackImageNames.hardwareSamplerTarget(null));
    }

    @Test
    void hardwareSamplerPredicateMatchesOnlyTheTwoSpellings() {
        assertTrue(PackImageNames.isHardwareSamplerSpelling("shadowtex0HW"));
        assertTrue(PackImageNames.isHardwareSamplerSpelling("shadowtex1HW"));
        assertFalse(PackImageNames.isHardwareSamplerSpelling("shadowtex0"));
        assertFalse(PackImageNames.isHardwareSamplerSpelling("shadowtex2HW"));
        assertFalse(PackImageNames.isHardwareSamplerSpelling(null));
    }

    @Test
    void hardwareSamplerSpellingsAreNotStorageSpellings() {
        // The mapping deliberately lives outside canonical(): an HW spelling
        // is a sampled spelling, so the storage predicate and canonical()
        // itself must keep treating it as an unrelated name.
        assertEquals("shadowtex0HW", PackImageNames.canonical("shadowtex0HW"));
        assertEquals("shadowtex1HW", PackImageNames.canonical("shadowtex1HW"));
        assertFalse(PackImageNames.isStorageImageSpelling("shadowtex0HW"));
        assertFalse(PackImageNames.isStorageImageSpelling("shadowtex1HW"));
    }
}
