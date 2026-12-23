package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Case folding is ASCII-only: a long-s spelling of the
 * {@code facet.vulkan.terrainShadow} opt-out leaves the
 * terrain shadow lookup on, instead of turning it off
 * because {@code equalsIgnoreCase} folded U+017F to {@code s}. Drives the
 * pure helper the static switch initialiser reads through, since the
 * switch itself is latched at class load.
 */
class TerrainShadowSwitchUnicodeFoldContractTest {

    @Test
    void longSSpellingStaysOn() {
        assertTrue(Lane2ImmediateRecorder.facet$terrainShadowEnabled("fal\u017fe"));
        assertTrue(Lane2ImmediateRecorder.facet$terrainShadowEnabled("FAL\u017fE"));
    }

    @Test
    void canonicalAsciiAnyCaseSwitchIsUnchanged() {
        assertFalse(Lane2ImmediateRecorder.facet$terrainShadowEnabled("false"));
        assertFalse(Lane2ImmediateRecorder.facet$terrainShadowEnabled("FALSE"));
        assertFalse(Lane2ImmediateRecorder.facet$terrainShadowEnabled("False"));
        assertTrue(Lane2ImmediateRecorder.facet$terrainShadowEnabled("true"));
        assertTrue(Lane2ImmediateRecorder.facet$terrainShadowEnabled("anything"));
        assertTrue(Lane2ImmediateRecorder.facet$terrainShadowEnabled(null));
    }
}
