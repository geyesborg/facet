package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Case folding is ASCII-only: a long-s spelling of the frame-pacing
 * opt-out stays enabled, instead of disabling pace-to-refresh because
 * {@code equalsIgnoreCase} folded U+017F to {@code s}. Drives the pure
 * helper the static switch initialiser reads through, since the switch
 * itself is latched at class load.
 */
class FacetFramePacingSwitchUnicodeFoldContractTest {

    @Test
    void longSSpellingStaysEnabled() {
        assertTrue(FacetFramePacing.facet$switchEnabled("fal\u017fe"));
        assertTrue(FacetFramePacing.facet$switchEnabled("FAL\u017fE"));
    }

    @Test
    void canonicalAsciiAnyCaseSwitchIsUnchanged() {
        assertFalse(FacetFramePacing.facet$switchEnabled("false"));
        assertFalse(FacetFramePacing.facet$switchEnabled("FALSE"));
        assertFalse(FacetFramePacing.facet$switchEnabled("False"));
        assertTrue(FacetFramePacing.facet$switchEnabled("true"));
        assertTrue(FacetFramePacing.facet$switchEnabled("anything"));
        assertTrue(FacetFramePacing.facet$switchEnabled(null));
    }
}
