package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Case folding is ASCII-only: a long-s spelling of the
 * {@code facet.vulkan.paceDivisor} opt-out stays enabled, instead of
 * disabling divisor pacing because {@code equalsIgnoreCase} folded
 * U+017F to {@code s}. Drives the pure helper the static switch
 * initialiser reads through, since the switch itself is latched at
 * class load.
 */
class PaceDivisorSwitchUnicodeFoldContractTest {

    @Test
    void longSSpellingStaysEnabled() {
        assertTrue(FacetFramePacing.facet$divisorSwitchEnabled("fal\u017fe"));
        assertTrue(FacetFramePacing.facet$divisorSwitchEnabled("FAL\u017fE"));
    }

    @Test
    void canonicalAsciiAnyCaseSwitchIsUnchanged() {
        assertFalse(FacetFramePacing.facet$divisorSwitchEnabled("false"));
        assertFalse(FacetFramePacing.facet$divisorSwitchEnabled("FALSE"));
        assertFalse(FacetFramePacing.facet$divisorSwitchEnabled("False"));
        assertTrue(FacetFramePacing.facet$divisorSwitchEnabled("true"));
        assertTrue(FacetFramePacing.facet$divisorSwitchEnabled("anything"));
        assertTrue(FacetFramePacing.facet$divisorSwitchEnabled(null));
    }
}
