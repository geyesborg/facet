package org.soutalab.facet.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * ASCII-padded splash booleans land as canonical, like the numeric
 * {@code config/splash.properties} values in the same reader:
 * {@code Properties.load} keeps a trailing pad, so {@code rotate=true }
 * used to stay unrotated and {@code showMemory=false } kept the memory
 * bar shown. A control or Unicode pad keeps its pad and stays at the
 * default, and the long-s spelling stays unrecognised.
 */
class FacetLoadingProgressSplashBooleanPadContractTest {

    @Test
    void asciiPaddedRotateTurnsOn() {
        assertTrue(FacetLoadingProgress.rotateValue("true "));
        assertTrue(FacetLoadingProgress.rotateValue(" true"));
        assertTrue(FacetLoadingProgress.rotateValue(" TRUE "));
        assertTrue(FacetLoadingProgress.rotateValue("\tTrue\n"));
        assertTrue(FacetLoadingProgress.rotateValue("\u000btrue\f"));
    }

    @Test
    void asciiPaddedShowMemoryFalseHidesTheBar() {
        assertFalse(FacetLoadingProgress.showMemoryValue("false "));
        assertFalse(FacetLoadingProgress.showMemoryValue(" false"));
        assertFalse(FacetLoadingProgress.showMemoryValue(" FALSE "));
        assertFalse(FacetLoadingProgress.showMemoryValue("\tFalse\r\n"));
    }

    @Test
    void canonicalAndDefaultsAreUnchanged() {
        assertTrue(FacetLoadingProgress.rotateValue("true"));
        assertTrue(FacetLoadingProgress.rotateValue("TRUE"));
        assertFalse(FacetLoadingProgress.rotateValue("false"));
        assertFalse(FacetLoadingProgress.rotateValue(""));
        assertFalse(FacetLoadingProgress.rotateValue("1"));
        assertFalse(FacetLoadingProgress.rotateValue("yes"));
        assertFalse(FacetLoadingProgress.rotateValue(null));
        assertFalse(FacetLoadingProgress.showMemoryValue("false"));
        assertFalse(FacetLoadingProgress.showMemoryValue("FALSE"));
        assertTrue(FacetLoadingProgress.showMemoryValue("true"));
        assertTrue(FacetLoadingProgress.showMemoryValue(""));
        assertTrue(FacetLoadingProgress.showMemoryValue("anything"));
        assertTrue(FacetLoadingProgress.showMemoryValue(null));
    }

    @Test
    void controlUnicodePadAndLongSStayAtDefaults() {
        assertFalse(FacetLoadingProgress.rotateValue("\u0001true"));
        assertFalse(FacetLoadingProgress.rotateValue("true\u001d"));
        assertFalse(FacetLoadingProgress.rotateValue("\u2003true"));
        assertFalse(FacetLoadingProgress.rotateValue("true\u2003"));
        assertTrue(FacetLoadingProgress.showMemoryValue("\u0001false"));
        assertTrue(FacetLoadingProgress.showMemoryValue("false\u001d"));
        assertTrue(FacetLoadingProgress.showMemoryValue("\u2003false"));
        assertTrue(FacetLoadingProgress.showMemoryValue("false\u2003"));
        assertTrue(FacetLoadingProgress.showMemoryValue("fal\u017fe"));
    }
}
