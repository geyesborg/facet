package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Case folding is ASCII-only: a long-s spelling of the
 * {@code facet.vulkan.immediateBlendAlpha} opt-out leaves the
 * immediate blend-alpha handling on, instead of turning it off
 * because {@code equalsIgnoreCase} folded U+017F to {@code s}. Drives the
 * pure helper the static switch initialiser reads through, since the
 * switch itself is latched at class load.
 */
class ImmediateBlendAlphaSwitchUnicodeFoldContractTest {

    @Test
    void longSSpellingStaysOn() {
        assertTrue(Lane2ImmediateRecorder.facet$immediateBlendAlphaEnabled("fal\u017fe"));
        assertTrue(Lane2ImmediateRecorder.facet$immediateBlendAlphaEnabled("FAL\u017fE"));
    }

    @Test
    void canonicalAsciiAnyCaseSwitchIsUnchanged() {
        assertFalse(Lane2ImmediateRecorder.facet$immediateBlendAlphaEnabled("false"));
        assertFalse(Lane2ImmediateRecorder.facet$immediateBlendAlphaEnabled("FALSE"));
        assertFalse(Lane2ImmediateRecorder.facet$immediateBlendAlphaEnabled("False"));
        assertTrue(Lane2ImmediateRecorder.facet$immediateBlendAlphaEnabled("true"));
        assertTrue(Lane2ImmediateRecorder.facet$immediateBlendAlphaEnabled("anything"));
        assertTrue(Lane2ImmediateRecorder.facet$immediateBlendAlphaEnabled(null));
    }
}
