package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Case folding is ASCII-only: a long-s spelling of the
 * {@code facet.vulkan.positionNormalDepthTest} opt-out leaves the
 * POSITION_NORMAL pipeline's depth test on, instead of turning it off
 * because {@code equalsIgnoreCase} folded U+017F to {@code s}. Drives the
 * pure helper the static switch initialiser reads through, since the
 * switch itself is latched at class load.
 */
class PositionNormalDepthTestSwitchUnicodeFoldContractTest {

    @Test
    void longSSpellingStaysOn() {
        assertTrue(Lane2ImmediateRecorder.facet$positionNormalDepthTestEnabled("fal\u017fe"));
        assertTrue(Lane2ImmediateRecorder.facet$positionNormalDepthTestEnabled("FAL\u017fE"));
    }

    @Test
    void canonicalAsciiAnyCaseSwitchIsUnchanged() {
        assertFalse(Lane2ImmediateRecorder.facet$positionNormalDepthTestEnabled("false"));
        assertFalse(Lane2ImmediateRecorder.facet$positionNormalDepthTestEnabled("FALSE"));
        assertFalse(Lane2ImmediateRecorder.facet$positionNormalDepthTestEnabled("False"));
        assertTrue(Lane2ImmediateRecorder.facet$positionNormalDepthTestEnabled("true"));
        assertTrue(Lane2ImmediateRecorder.facet$positionNormalDepthTestEnabled("anything"));
        assertTrue(Lane2ImmediateRecorder.facet$positionNormalDepthTestEnabled(null));
    }
}
