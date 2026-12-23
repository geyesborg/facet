package org.soutalab.facet.forge.mixin.core;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Case folding is ASCII-only: a long-s spelling of the
 * {@code facet.vulkan.pumpInRedirect} opt-out stays enabled, instead of
 * disabling the swap-redirect window-message pump because
 * {@code equalsIgnoreCase} folded U+017F to {@code s}. Drives the pure
 * helper the static switch initialiser reads through, by reflection because
 * a mixin's {@code @Unique} members must be private (the mixin visibility
 * contract).
 */
class PumpInRedirectSwitchUnicodeFoldContractTest {

    private static boolean pumpInRedirectEnabled(String value) throws Exception {
        Method method = MinecraftMixin.class
                .getDeclaredMethod("facet$pumpInRedirectEnabled", String.class);
        method.setAccessible(true);
        return (Boolean) method.invoke(null, value);
    }

    @Test
    void longSSpellingStaysEnabled() throws Exception {
        assertTrue(pumpInRedirectEnabled("fal\u017fe"));
        assertTrue(pumpInRedirectEnabled("FAL\u017fE"));
    }

    @Test
    void canonicalAsciiAnyCaseSwitchIsUnchanged() throws Exception {
        assertFalse(pumpInRedirectEnabled("false"));
        assertFalse(pumpInRedirectEnabled("FALSE"));
        assertFalse(pumpInRedirectEnabled("False"));
        assertTrue(pumpInRedirectEnabled("true"));
        assertTrue(pumpInRedirectEnabled("anything"));
        assertTrue(pumpInRedirectEnabled(null));
    }
}
