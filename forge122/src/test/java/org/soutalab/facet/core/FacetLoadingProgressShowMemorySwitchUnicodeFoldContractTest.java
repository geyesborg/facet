package org.soutalab.facet.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Case folding is ASCII-only: a long-s spelling of the splash
 * {@code showMemory} value keeps the memory bar shown, instead of hiding it
 * because {@code equalsIgnoreCase} folded U+017F to {@code s}. Drives the
 * pure helper the splash config read goes through.
 */
class FacetLoadingProgressShowMemorySwitchUnicodeFoldContractTest {

    @Test
    void longSSpellingStaysShown() {
        assertTrue(FacetLoadingProgress.showMemoryValue("fal\u017fe"));
        assertTrue(FacetLoadingProgress.showMemoryValue("FAL\u017fE"));
    }

    @Test
    void canonicalAsciiAnyCaseSwitchIsUnchanged() {
        assertFalse(FacetLoadingProgress.showMemoryValue("false"));
        assertFalse(FacetLoadingProgress.showMemoryValue("FALSE"));
        assertFalse(FacetLoadingProgress.showMemoryValue("False"));
        assertTrue(FacetLoadingProgress.showMemoryValue("true"));
        assertTrue(FacetLoadingProgress.showMemoryValue(""));
        assertTrue(FacetLoadingProgress.showMemoryValue("anything"));
        assertTrue(FacetLoadingProgress.showMemoryValue(null));
    }
}
