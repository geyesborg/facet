package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Case folding is ASCII-only: a long-s spelling of the
 * {@code facet.vulkan.immediateBlendEquation} opt-out leaves the
 * immediate blend-equation handling on, instead of turning it off
 * because {@code equalsIgnoreCase} folded U+017F to {@code s}. Drives the
 * pure helper the static switch initialiser reads through, since the
 * switch itself is latched at class load.
 */
class ImmediateBlendEquationSwitchUnicodeFoldContractTest {

    @Test
    void longSSpellingStaysOn() {
        assertTrue(Lane2ImmediateRecorder.facet$immediateBlendEquationEnabled("fal\u017fe"));
        assertTrue(Lane2ImmediateRecorder.facet$immediateBlendEquationEnabled("FAL\u017fE"));
    }

    @Test
    void canonicalAsciiAnyCaseSwitchIsUnchanged() {
        assertFalse(Lane2ImmediateRecorder.facet$immediateBlendEquationEnabled("false"));
        assertFalse(Lane2ImmediateRecorder.facet$immediateBlendEquationEnabled("FALSE"));
        assertFalse(Lane2ImmediateRecorder.facet$immediateBlendEquationEnabled("False"));
        assertTrue(Lane2ImmediateRecorder.facet$immediateBlendEquationEnabled("true"));
        assertTrue(Lane2ImmediateRecorder.facet$immediateBlendEquationEnabled("anything"));
        assertTrue(Lane2ImmediateRecorder.facet$immediateBlendEquationEnabled(null));
    }
}
