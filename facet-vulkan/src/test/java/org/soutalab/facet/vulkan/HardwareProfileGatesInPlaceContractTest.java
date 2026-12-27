package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.soutalab.facet.vulkan.HardwareProfileGates.GatedFeature;

/**
 * Pins the recorded-profile matching ruling the in-place search must keep: the OS substring
 * ({@code win}) matches case-insensitively anywhere in the name, exactly as the lowered-copy
 * {@code contains} it replaces ruled, and a non-ASCII name keeps that original ruling whole.
 * These assertions describe the pre-change behaviour, so they hold on the original too.
 */
class HardwareProfileGatesInPlaceContractTest {

    @Test
    void theRecordedSubstringMatchesInAnyCaseAnywhere() {
        assertTrue(HardwareProfileGates.gated(GatedFeature.ASYNC_PRESENT, "win", null));
        assertTrue(HardwareProfileGates.gated(GatedFeature.ASYNC_PRESENT, "WIN", null));
        assertTrue(HardwareProfileGates.gated(GatedFeature.ASYNC_PRESENT, "Windows 11", null));
        assertTrue(HardwareProfileGates.gated(GatedFeature.ASYNC_PRESENT, "wInDoWs", null));
        assertTrue(HardwareProfileGates.gated(GatedFeature.ASYNC_PRESENT, "Darwin", null),
                "substring matching, not a word match, as the lowered contains ruled");
        assertTrue(HardwareProfileGates.gated(GatedFeature.ASYNC_PRESENT, "xWINx", null));
        assertNotNull(HardwareProfileGates.citation(GatedFeature.ASYNC_PRESENT, "WIN", null));
    }

    @Test
    void nearMissesAndUnknownNamesGateNothing() {
        assertFalse(HardwareProfileGates.gated(GatedFeature.ASYNC_PRESENT, null, null));
        assertFalse(HardwareProfileGates.gated(GatedFeature.ASYNC_PRESENT, "", null));
        assertFalse(HardwareProfileGates.gated(GatedFeature.ASYNC_PRESENT, "wi", null));
        assertFalse(HardwareProfileGates.gated(GatedFeature.ASYNC_PRESENT, "W i n", null));
        assertFalse(HardwareProfileGates.gated(GatedFeature.ASYNC_PRESENT, "Wim", null));
        assertFalse(HardwareProfileGates.gated(GatedFeature.ASYNC_PRESENT, "Linux", null));
        assertFalse(HardwareProfileGates.gated(GatedFeature.ASYNC_PRESENT, "Mac OS X", null));
        assertNull(HardwareProfileGates.citation(GatedFeature.ASYNC_PRESENT, "Linux", null));
    }

    @Test
    void aNonAsciiNameKeepsTheOriginalLoweringRuling() {
        // Fullwidth letters lower-case to fullwidth small letters, never to the ASCII substring.
        assertFalse(HardwareProfileGates.gated(GatedFeature.ASYNC_PRESENT, "ＷＩＮ", null));
        // U+0130 lower-cases to i plus a combining dot, so the substring is broken, as before.
        assertFalse(HardwareProfileGates.gated(GatedFeature.ASYNC_PRESENT, "Wİn", null));
        // A non-ASCII character elsewhere does not stop the ASCII substring matching.
        assertTrue(HardwareProfileGates.gated(GatedFeature.ASYNC_PRESENT, "Windows é", null));
    }
}
