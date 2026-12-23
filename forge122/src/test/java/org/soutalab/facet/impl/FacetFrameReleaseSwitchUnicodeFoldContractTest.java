package org.soutalab.facet.impl;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Case folding is ASCII-only: a long-s spelling of the texture CPU-data
 * release explicit-off value stays in auto mode, instead of blocking the
 * auto-release because {@code equalsIgnoreCase} folded U+017F to {@code s}.
 * Drives the pure helper the {@code RELEASE_EXPLICIT_OFF} flag reads through.
 */
class FacetFrameReleaseSwitchUnicodeFoldContractTest {

    @Test
    void longSSpellingStaysAuto() {
        assertFalse(FacetFrameRelease.releaseExplicitOff("fal\u017fe"));
        assertFalse(FacetFrameRelease.releaseExplicitOff("FAL\u017fE"));
    }

    @Test
    void canonicalAsciiAnyCaseSwitchIsUnchanged() {
        assertTrue(FacetFrameRelease.releaseExplicitOff("false"));
        assertTrue(FacetFrameRelease.releaseExplicitOff("FALSE"));
        assertTrue(FacetFrameRelease.releaseExplicitOff("False"));
        assertFalse(FacetFrameRelease.releaseExplicitOff("true"));
        assertFalse(FacetFrameRelease.releaseExplicitOff(""));
        assertFalse(FacetFrameRelease.releaseExplicitOff("anything"));
        assertFalse(FacetFrameRelease.releaseExplicitOff(null));
    }
}
