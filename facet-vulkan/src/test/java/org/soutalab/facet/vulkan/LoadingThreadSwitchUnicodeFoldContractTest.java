package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Case folding is ASCII-only: a long-s spelling of the loading-thread
 * opt-out stays enabled, instead of disabling the background loading
 * thread because {@code equalsIgnoreCase} folded U+017F to {@code s}.
 * Drives the pure helper the {@code BACKGROUND} flag reads through.
 */
class LoadingThreadSwitchUnicodeFoldContractTest {

    @Test
    void longSSpellingStaysEnabled() {
        assertTrue(LoadingScreenSurface.loadingThreadPropertyEnabled("fal\u017fe"));
        assertTrue(LoadingScreenSurface.loadingThreadPropertyEnabled("FAL\u017fE"));
    }

    @Test
    void canonicalAsciiAnyCaseSwitchIsUnchanged() {
        assertFalse(LoadingScreenSurface.loadingThreadPropertyEnabled("false"));
        assertFalse(LoadingScreenSurface.loadingThreadPropertyEnabled("FALSE"));
        assertFalse(LoadingScreenSurface.loadingThreadPropertyEnabled("False"));
        assertTrue(LoadingScreenSurface.loadingThreadPropertyEnabled("true"));
        assertTrue(LoadingScreenSurface.loadingThreadPropertyEnabled("anything"));
        assertTrue(LoadingScreenSurface.loadingThreadPropertyEnabled(null));
    }
}
