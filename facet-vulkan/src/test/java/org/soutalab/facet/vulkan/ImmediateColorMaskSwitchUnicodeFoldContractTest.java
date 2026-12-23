package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Case folding is ASCII-only: a long-s spelling of the
 * {@code facet.vulkan.immediateColorMask} opt-out leaves the
 * immediate colour-mask handling on, instead of turning it off
 * because {@code equalsIgnoreCase} folded U+017F to {@code s}. Drives the
 * pure helper the static switch initialiser reads through, since the
 * switch itself is latched at class load.
 */
class ImmediateColorMaskSwitchUnicodeFoldContractTest {

    @Test
    void longSSpellingStaysOn() {
        assertTrue(Lane2ImmediateRecorder.facet$immediateColorMaskEnabled("fal\u017fe"));
        assertTrue(Lane2ImmediateRecorder.facet$immediateColorMaskEnabled("FAL\u017fE"));
    }

    @Test
    void canonicalAsciiAnyCaseSwitchIsUnchanged() {
        assertFalse(Lane2ImmediateRecorder.facet$immediateColorMaskEnabled("false"));
        assertFalse(Lane2ImmediateRecorder.facet$immediateColorMaskEnabled("FALSE"));
        assertFalse(Lane2ImmediateRecorder.facet$immediateColorMaskEnabled("False"));
        assertTrue(Lane2ImmediateRecorder.facet$immediateColorMaskEnabled("true"));
        assertTrue(Lane2ImmediateRecorder.facet$immediateColorMaskEnabled("anything"));
        assertTrue(Lane2ImmediateRecorder.facet$immediateColorMaskEnabled(null));
    }
}
