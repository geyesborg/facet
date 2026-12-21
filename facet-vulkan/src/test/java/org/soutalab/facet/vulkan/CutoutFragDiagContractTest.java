package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.terrain.lane1.Lane1Shaders;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract for the q-facet-v040-2461 general-stream cutout fragment diagnostic.
 * Executes the production parse and transform functions directly: the property
 * parses to exactly one diagnostic mode (or production), the nofetch variant
 * carries no atlas fetch and no discard, the earlyz variant declares
 * early_fragment_tests, and an unknown mode returns the production source
 * unchanged.
 */
final class CutoutFragDiagContractTest {

    @Test
    void fragDiagParsesToOneModeOrNone() {
        assertEquals("nofetch", CutoutStreamCensus.fragDiagMode("nofetch"));
        assertEquals("earlyz", CutoutStreamCensus.fragDiagMode(" EARLYZ "));
        assertEquals("", CutoutStreamCensus.fragDiagMode(""));
        assertEquals("", CutoutStreamCensus.fragDiagMode(null));
        assertEquals("", CutoutStreamCensus.fragDiagMode("both"));
    }

    @Test
    void nofetchVariantHasNoFetchAndNoDiscard() {
        String variant = Lane1Shaders.cutoutFragDiagFragment(
                Lane1Shaders.GENERAL_FRAGMENT_NO_DYNLIGHT, "nofetch");
        assertTrue(variant.contains("texel = vec4(1.0);"), variant);
        assertFalse(variant.contains("texture("), variant);
        assertFalse(variant.contains("textureGrad("), variant);
        assertFalse(variant.contains("discard"), variant);
    }

    @Test
    void earlyzVariantDeclaresEarlyFragmentTestsAndKeepsFetch() {
        String variant = Lane1Shaders.cutoutFragDiagFragment(
                Lane1Shaders.GENERAL_FRAGMENT_NO_DYNLIGHT, "earlyz");
        assertTrue(variant.contains("layout(early_fragment_tests) in;"), variant);
        assertTrue(variant.contains("texture(atlas, fragAtlasUv)"), variant);
        assertTrue(variant.contains("discard"), variant);
    }

    @Test
    void unknownModeReturnsProductionSourceUnchanged() {
        assertEquals(Lane1Shaders.GENERAL_FRAGMENT_NO_DYNLIGHT,
                Lane1Shaders.cutoutFragDiagFragment(
                        Lane1Shaders.GENERAL_FRAGMENT_NO_DYNLIGHT, ""));
        assertEquals(Lane1Shaders.GENERAL_FRAGMENT_NO_DYNLIGHT,
                Lane1Shaders.cutoutFragDiagFragment(
                        Lane1Shaders.GENERAL_FRAGMENT_NO_DYNLIGHT, "bogus"));
    }
}
