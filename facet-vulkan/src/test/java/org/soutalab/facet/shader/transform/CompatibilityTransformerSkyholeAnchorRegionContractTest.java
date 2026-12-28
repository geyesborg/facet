package org.soutalab.facet.shader.transform;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * Perf seat 506 (#1822): {@code patchCaveSkyholeClouds} ran three full-source
 * regex {@code replaceAll} scans on every fragment mentioning {@code skyhole},
 * copying the fragment even when nothing matched. Each pattern starts with a
 * literal anchor ({@code VolumetricClouds} for the cloud terms, {@code isSky}
 * for the sky-color term), so the matcher now scans only from the anchor's
 * first occurrence and a fragment without an anchor skips that scan. The
 * original patterns still decide every ruling, so near-miss spellings stay
 * untouched exactly as before.
 */
class CompatibilityTransformerSkyholeAnchorRegionContractTest {

    @Test
    void skyholeWithoutAnchorsReturnsTheSameFragment() {
        String fragment = """
                uniform float skyhole;
                float shade = skyhole * caveFactor;
                """;
        // Same reference back proves no replaceAll copy was made.
        assertSame(fragment, CompatibilityTransformer.patchCaveSkyholeClouds(fragment));
    }

    @Test
    void anchorsWithoutAPatternMatchReturnTheSameFragment() {
        // Anchors present but every term is a near miss: longer names, a
        // scaled skyhole, and a sky term without the cave factors.
        String fragment = """
                float skyholeFactor;
                VolumetricClouds.rgb *= 1.0 - skyholeFactor;
                VolumetricClouds.a = mix(VolumetricClouds.a, 1.0, skyhole * 0.5);
                float sky = isSky ? skyhole : 0.0;
                """;
        assertSame(fragment, CompatibilityTransformer.patchCaveSkyholeClouds(fragment));
    }

    @Test
    void matchesAfterLeadingTextStillNeutralizeAllThreeTerms() {
        // Anchors first appear in unrelated declarations, the real matches
        // sit later in the fragment, and each term appears twice.
        String fragment = """
                uniform vec4 VolumetricClouds;
                uniform bool isSky;
                VolumetricClouds.rgb *= 1.0 - skyhole;
                VolumetricClouds.a = mix(VolumetricClouds.a, 1.0, skyhole);
                float sky = isSky ? skyhole * caveDetection * caveFactor : 0.0;
                VolumetricClouds.rgb  *=  1.0  -  skyhole ;
                VolumetricClouds.a=mix(VolumetricClouds.a,1.0,skyhole);
                float sky2 = isSky?skyhole*caveDetection*caveFactor:0.0;
                """;
        String expected = """
                uniform vec4 VolumetricClouds;
                uniform bool isSky;
                VolumetricClouds.rgb *= 1.0;
                VolumetricClouds.a = mix(VolumetricClouds.a, 1.0, 0.0);
                float sky = isSky ? 0.0 : 0.0;
                VolumetricClouds.rgb *= 1.0;
                VolumetricClouds.a = mix(VolumetricClouds.a, 1.0, 0.0);
                float sky2 = isSky ? 0.0 : 0.0;
                """;
        assertEquals(expected, CompatibilityTransformer.patchCaveSkyholeClouds(fragment));
    }

    @Test
    void gluedAnchorPrefixStillMatchesAsBefore() {
        // The patterns have no word-boundary guard, so a longer name ending
        // in the anchor still neutralizes, exactly as replaceAll did.
        assertEquals("xVolumetricClouds.rgb *= 1.0;",
                CompatibilityTransformer.patchCaveSkyholeClouds(
                        "xVolumetricClouds.rgb *= 1.0 - skyhole;"));
        assertEquals("float s = xisSky ? 0.0 : 0.0;",
                CompatibilityTransformer.patchCaveSkyholeClouds(
                        "float s = xisSky ? skyhole * caveDetection * caveFactor : 0.0;"));
    }
}
