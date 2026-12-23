package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Case folding is ASCII-only: a long-s spelling of the
 * {@code facet.vulkan.alphaTest} opt-out leaves the immediate path's
 * alpha test on, instead of turning it off because
 * {@code equalsIgnoreCase} folded U+017F to {@code s}. Drives the pure
 * helper the static switch initialiser reads through, since the switch
 * itself is latched at class load.
 */
class AlphaTestSwitchUnicodeFoldContractTest {

    @Test
    void longSSpellingStaysOn() {
        assertTrue(Lane2ImmediateRecorder.facet$alphaTestEnabled("fal\u017fe"));
        assertTrue(Lane2ImmediateRecorder.facet$alphaTestEnabled("FAL\u017fE"));
    }

    @Test
    void canonicalAsciiAnyCaseSwitchIsUnchanged() {
        assertFalse(Lane2ImmediateRecorder.facet$alphaTestEnabled("false"));
        assertFalse(Lane2ImmediateRecorder.facet$alphaTestEnabled("FALSE"));
        assertFalse(Lane2ImmediateRecorder.facet$alphaTestEnabled("False"));
        assertTrue(Lane2ImmediateRecorder.facet$alphaTestEnabled("true"));
        assertTrue(Lane2ImmediateRecorder.facet$alphaTestEnabled("anything"));
        assertTrue(Lane2ImmediateRecorder.facet$alphaTestEnabled(null));
    }
}
