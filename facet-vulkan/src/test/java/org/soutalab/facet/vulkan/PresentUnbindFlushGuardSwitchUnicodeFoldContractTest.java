package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Case folding is ASCII-only: a long-s spelling of the
 * {@code facet.vulkan.presentUnbindFlushGuard} opt-out leaves
 * the present-unbind flush guard on, instead of turning it off
 * because {@code equalsIgnoreCase} folded U+017F to {@code s}. Drives the
 * pure helper the static switch initialiser reads through, since the
 * switch itself is latched at class load.
 */
class PresentUnbindFlushGuardSwitchUnicodeFoldContractTest {

    @Test
    void longSSpellingStaysOn() {
        assertTrue(Lane2ImmediateRecorder.facet$presentUnbindFlushGuardEnabled("fal\u017fe"));
        assertTrue(Lane2ImmediateRecorder.facet$presentUnbindFlushGuardEnabled("FAL\u017fE"));
    }

    @Test
    void canonicalAsciiAnyCaseSwitchIsUnchanged() {
        assertFalse(Lane2ImmediateRecorder.facet$presentUnbindFlushGuardEnabled("false"));
        assertFalse(Lane2ImmediateRecorder.facet$presentUnbindFlushGuardEnabled("FALSE"));
        assertFalse(Lane2ImmediateRecorder.facet$presentUnbindFlushGuardEnabled("False"));
        assertTrue(Lane2ImmediateRecorder.facet$presentUnbindFlushGuardEnabled("true"));
        assertTrue(Lane2ImmediateRecorder.facet$presentUnbindFlushGuardEnabled("anything"));
        assertTrue(Lane2ImmediateRecorder.facet$presentUnbindFlushGuardEnabled(null));
    }
}
