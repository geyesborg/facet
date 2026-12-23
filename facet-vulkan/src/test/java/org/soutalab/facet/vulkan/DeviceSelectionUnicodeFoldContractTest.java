/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Case folding is ASCII-only: a kelvin-sign GPU device preference
 * matches nothing, instead of selecting a device by name substring
 * because Unicode lowercasing folded U+212A to {@code k}.
 */
class DeviceSelectionUnicodeFoldContractTest {

    private static final DeviceSelection.Candidate BLACKWELL =
            new DeviceSelection.Candidate("NVIDIA Blackwell", "abc-123", DeviceSelection.TYPE_DISCRETE);
    private static final DeviceSelection.Candidate RADEON =
            new DeviceSelection.Candidate("AMD Radeon RX", "def-456", DeviceSelection.TYPE_INTEGRATED);

    @Test
    void kelvinSpelledNameSubstringMatchesNothing() {
        assertFalse(DeviceSelection.preferenceMatches("blac\u212Awell", BLACKWELL));
        assertFalse(DeviceSelection.preferenceMatches("BLAC\u212AWELL", BLACKWELL));
        assertFalse(DeviceSelection.preferenceMatches("ab\u212A-123", BLACKWELL));
    }

    @Test
    void canonicalAsciiAnyCaseMatchingIsUnchanged() {
        assertTrue(DeviceSelection.preferenceMatches("blackwell", BLACKWELL));
        assertTrue(DeviceSelection.preferenceMatches("BLACKWELL", BLACKWELL));
        assertTrue(DeviceSelection.preferenceMatches(" Radeon ", RADEON));
        assertTrue(DeviceSelection.preferenceMatches("ABC-123", BLACKWELL));
        assertTrue(DeviceSelection.preferenceMatches("discrete", BLACKWELL));
        assertTrue(DeviceSelection.preferenceMatches("DISCRETE", BLACKWELL));
        assertTrue(DeviceSelection.preferenceMatches("Integrated", RADEON));
        assertFalse(DeviceSelection.preferenceMatches("discrete", RADEON));
        assertFalse(DeviceSelection.preferenceMatches("auto", BLACKWELL));
        assertFalse(DeviceSelection.preferenceMatches("", BLACKWELL));
        assertFalse(DeviceSelection.preferenceMatches(null, BLACKWELL));
        assertFalse(DeviceSelection.preferenceMatches("di\u017fcrete", BLACKWELL));
    }

    @Test
    void controlPaddedPreferenceStillMatchesNothing() {
        assertFalse(DeviceSelection.preferenceMatches("\u001cblackwell", BLACKWELL));
        assertFalse(DeviceSelection.preferenceMatches("blackwell\u001d", BLACKWELL));
    }
}
