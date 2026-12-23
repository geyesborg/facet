package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Preference whitespace is ASCII: a control-padded {@code auto} (or a lone
 * control) is not the automatic choice, so the unmatched-preference warning
 * still fires instead of {@code String.trim} canonicalising it to
 * auto/blank while {@link DeviceSelection} matches nothing. Drives the pure
 * seat the warning gate reads.
 */
class GpuPreferenceAutoControlPaddedContractTest {

    @Test
    void controlPaddedAutoIsNotAutomatic() {
        assertFalse(DeviceSelection.isAutoOrBlank("\u001Cauto"));
        assertFalse(DeviceSelection.isAutoOrBlank("auto\u001F"));
        assertFalse(DeviceSelection.isAutoOrBlank("\u0000auto\u0000"));
        assertFalse(DeviceSelection.isAutoOrBlank("\u001C"));
        assertFalse(DeviceSelection.isAutoOrBlank("\u2003auto"));
    }

    @Test
    void canonicalAutoAndBlankAreUnchanged() {
        assertTrue(DeviceSelection.isAutoOrBlank("auto"));
        assertTrue(DeviceSelection.isAutoOrBlank("AUTO"));
        assertTrue(DeviceSelection.isAutoOrBlank(" Auto "));
        assertTrue(DeviceSelection.isAutoOrBlank("\tAUTO\r\n"));
        assertTrue(DeviceSelection.isAutoOrBlank(""));
        assertTrue(DeviceSelection.isAutoOrBlank(" \t "));
        assertTrue(DeviceSelection.isAutoOrBlank(null));
        assertFalse(DeviceSelection.isAutoOrBlank("discrete"));
        assertFalse(DeviceSelection.isAutoOrBlank("automatic"));
    }
}
