package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Case folding is ASCII-only: a long-s spelling of the
 * {@code facet.vulkan.skipSelfComposite} opt-out leaves
 * the self-composite skip on, instead of turning it off
 * because {@code equalsIgnoreCase} folded U+017F to {@code s}. Drives the
 * pure helper the static switch initialiser reads through, since the
 * switch itself is latched at class load.
 */
class SkipSelfCompositeSwitchUnicodeFoldContractTest {

    @Test
    void longSSpellingStaysOn() {
        assertTrue(Lane2ImmediateRecorder.facet$skipSelfCompositeEnabled("fal\u017fe"));
        assertTrue(Lane2ImmediateRecorder.facet$skipSelfCompositeEnabled("FAL\u017fE"));
    }

    @Test
    void canonicalAsciiAnyCaseSwitchIsUnchanged() {
        assertFalse(Lane2ImmediateRecorder.facet$skipSelfCompositeEnabled("false"));
        assertFalse(Lane2ImmediateRecorder.facet$skipSelfCompositeEnabled("FALSE"));
        assertFalse(Lane2ImmediateRecorder.facet$skipSelfCompositeEnabled("False"));
        assertTrue(Lane2ImmediateRecorder.facet$skipSelfCompositeEnabled("true"));
        assertTrue(Lane2ImmediateRecorder.facet$skipSelfCompositeEnabled("anything"));
        assertTrue(Lane2ImmediateRecorder.facet$skipSelfCompositeEnabled(null));
    }
}
