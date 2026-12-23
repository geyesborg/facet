package org.soutalab.facet.forge.mixin.core;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Case folding is ASCII-only: a long-s spelling of the
 * {@code facet.native.cloudCells} opt-out stays enabled, instead of keeping
 * Forge's whole-field cloud mesh because {@code equalsIgnoreCase} folded
 * U+017F to {@code s}. Drives the pure helper the static switch initialiser
 * reads through, by reflection because a mixin's {@code @Unique} members
 * must be private (the mixin visibility contract).
 */
class ForgeCloudCellsSwitchUnicodeFoldContractTest {

    private static boolean cloudCellsEnabled(String value) throws Exception {
        Method method = ForgeCloudCellsMixin.class
                .getDeclaredMethod("facet$cloudCellsEnabled", String.class);
        method.setAccessible(true);
        return (Boolean) method.invoke(null, value);
    }

    @Test
    void longSSpellingStaysEnabled() throws Exception {
        assertTrue(cloudCellsEnabled("fal\u017fe"));
        assertTrue(cloudCellsEnabled("FAL\u017fE"));
    }

    @Test
    void canonicalAsciiAnyCaseSwitchIsUnchanged() throws Exception {
        assertFalse(cloudCellsEnabled("false"));
        assertFalse(cloudCellsEnabled("FALSE"));
        assertFalse(cloudCellsEnabled("False"));
        assertTrue(cloudCellsEnabled("true"));
        assertTrue(cloudCellsEnabled("anything"));
        assertTrue(cloudCellsEnabled(null));
    }
}
