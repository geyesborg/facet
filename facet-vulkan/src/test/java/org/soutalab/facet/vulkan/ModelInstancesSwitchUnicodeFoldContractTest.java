package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Case folding is ASCII-only: a long-s spelling of the
 * {@code facet.native.modelInstances} opt-out leaves
 * lit model instance runs on, instead of turning it off
 * because {@code equalsIgnoreCase} folded U+017F to {@code s}. Drives the
 * pure helper the static switch initialiser reads through, since the
 * switch itself is latched at class load.
 */
class ModelInstancesSwitchUnicodeFoldContractTest {

    @Test
    void longSSpellingStaysOn() {
        assertTrue(Lane2ImmediateRecorder.facet$modelInstancesEnabled("fal\u017fe"));
        assertTrue(Lane2ImmediateRecorder.facet$modelInstancesEnabled("FAL\u017fE"));
    }

    @Test
    void canonicalAsciiAnyCaseSwitchIsUnchanged() {
        assertFalse(Lane2ImmediateRecorder.facet$modelInstancesEnabled("false"));
        assertFalse(Lane2ImmediateRecorder.facet$modelInstancesEnabled("FALSE"));
        assertFalse(Lane2ImmediateRecorder.facet$modelInstancesEnabled("False"));
        assertTrue(Lane2ImmediateRecorder.facet$modelInstancesEnabled("true"));
        assertTrue(Lane2ImmediateRecorder.facet$modelInstancesEnabled("anything"));
        assertTrue(Lane2ImmediateRecorder.facet$modelInstancesEnabled(null));
    }
}
