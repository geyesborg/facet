/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Case folding is ASCII-only: a long-s shadow-cache switch spelling
 * falls back to the default, instead of landing as {@code false}
 * because {@code String.equalsIgnoreCase} folded U+017F to {@code s}.
 */
class ShadowCacheSwitchUnicodeFoldContractTest {

    @Test
    void longSSpellingFallsBackToDefault() {
        assertTrue(ShadowMapReuseController.parseSwitch("fal\u017fe", true));
        assertFalse(ShadowMapReuseController.parseSwitch("fal\u017fe", false));
        assertTrue(ShadowMapReuseController.parseSwitch("FAL\u017fE", true));
    }

    @Test
    void canonicalAsciiAnyCaseAndNumericAreUnchanged() {
        assertFalse(ShadowMapReuseController.parseSwitch("off", true));
        assertFalse(ShadowMapReuseController.parseSwitch("OFF", true));
        assertFalse(ShadowMapReuseController.parseSwitch(" False ", true));
        assertFalse(ShadowMapReuseController.parseSwitch("0", true));
        assertTrue(ShadowMapReuseController.parseSwitch("on", false));
        assertTrue(ShadowMapReuseController.parseSwitch("ON", false));
        assertTrue(ShadowMapReuseController.parseSwitch("True", false));
        assertTrue(ShadowMapReuseController.parseSwitch("1", false));
        assertTrue(ShadowMapReuseController.parseSwitch(null, true));
        assertFalse(ShadowMapReuseController.parseSwitch("", false));
        assertTrue(ShadowMapReuseController.parseSwitch("maybe", true));
    }

    @Test
    void controlPaddedSwitchStillFallsBackToDefault() {
        assertTrue(ShadowMapReuseController.parseSwitch("\u001cfalse", true));
        assertFalse(ShadowMapReuseController.parseSwitch("true\u001d", false));
    }
}
