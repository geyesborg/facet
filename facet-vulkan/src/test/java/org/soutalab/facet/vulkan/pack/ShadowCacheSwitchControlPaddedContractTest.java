/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Token whitespace is ASCII: a control-padded shadow-cache switch value
 * falls back to the default like an em-space pad already does, instead
 * of landing as canonical because {@code String.trim} removed the pad.
 */
class ShadowCacheSwitchControlPaddedContractTest {

    @Test
    void controlPaddedSwitchFallsBackToDefault() {
        assertTrue(ShadowMapReuseController.parseSwitch("\u001coff", true));
        assertTrue(ShadowMapReuseController.parseSwitch("off\u001d", true));
        assertFalse(ShadowMapReuseController.parseSwitch("\u0001on", false));
        assertTrue(ShadowMapReuseController.parseSwitch(" \u001cfalse ", true));
        assertTrue(ShadowMapReuseController.parseSwitch("0\u001f", true));
    }

    @Test
    void unicodePaddedSwitchStillFallsBackToDefault() {
        assertTrue(ShadowMapReuseController.parseSwitch("\u2003off", true));
        assertFalse(ShadowMapReuseController.parseSwitch("on\u2003", false));
    }

    @Test
    void canonicalAsciiPaddedAndMalformedAreUnchanged() {
        assertFalse(ShadowMapReuseController.parseSwitch("off", true));
        assertFalse(ShadowMapReuseController.parseSwitch(" FALSE ", true));
        assertFalse(ShadowMapReuseController.parseSwitch("0", true));
        assertTrue(ShadowMapReuseController.parseSwitch("on", false));
        assertTrue(ShadowMapReuseController.parseSwitch("\t\n\u000btrue\f\r", false));
        assertTrue(ShadowMapReuseController.parseSwitch("1", false));
        assertTrue(ShadowMapReuseController.parseSwitch(null, true));
        assertFalse(ShadowMapReuseController.parseSwitch("", false));
        assertTrue(ShadowMapReuseController.parseSwitch("maybe", true));
    }
}
