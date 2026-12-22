package org.soutalab.facet.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * A control-padded {@code gpu_device} value ({@code \u001cintegrated},
 * {@code discrete\u001d}) is not the canonical spelling: config/property
 * whitespace is ASCII, so it keeps its pad like an em-space pad instead of
 * landing through {@code String.trim}, and a control-only value is a
 * non-matching name rather than blank through {@code String.isBlank}.
 */
class EarlyGpuDevicePreferenceControlPaddedContractTest {

    @AfterEach
    void clearSeat() {
        EarlyGpuDevicePreference.install(null);
        System.clearProperty(EarlyGpuDevicePreference.PROPERTY);
    }

    @Test
    void controlPaddedValuesKeepTheirPad() {
        assertEquals("\u001cintegrated", EarlyGpuDevicePreference.parse(
                "{\"presentation\":{\"gpu_device\":\"\\u001cintegrated\"}}"));
        assertEquals("discrete\u001d", EarlyGpuDevicePreference.parse(
                "{\"presentation\":{\"gpu_device\":\"discrete\\u001d\"}}"));
        assertEquals("\u2003integrated", EarlyGpuDevicePreference.parse(
                "{\"presentation\":{\"gpu_device\":\"\\u2003integrated\"}}"));
        assertEquals("\u001c", EarlyGpuDevicePreference.parse(
                "{\"presentation\":{\"gpu_device\":\"\\u001c\"}}"));
        assertEquals("\u2003", EarlyGpuDevicePreference.parse(
                "{\"presentation\":{\"gpu_device\":\"\\u2003\"}}"));

        EarlyGpuDevicePreference.install("\u001cintegrated");
        assertEquals("\u001cintegrated", EarlyGpuDevicePreference.earlyPreference());
        EarlyGpuDevicePreference.install("discrete\u001f");
        assertEquals("discrete\u001f", EarlyGpuDevicePreference.earlyPreference());
        EarlyGpuDevicePreference.install("\u0001");
        assertEquals("\u0001", EarlyGpuDevicePreference.earlyPreference());

        EarlyGpuDevicePreference.install(null);
        System.setProperty(EarlyGpuDevicePreference.PROPERTY, "\u001cintegrated");
        assertEquals("\u001cintegrated", EarlyGpuDevicePreference.earlyPreference());
    }

    @Test
    void canonicalAnyCaseAndAsciiPaddedAreUnchanged() {
        assertEquals("integrated", EarlyGpuDevicePreference.parse(
                "{\"presentation\":{\"gpu_device\":\"integrated\"}}"));
        assertEquals("Integrated", EarlyGpuDevicePreference.parse(
                "{\"presentation\":{\"gpu_device\":\"Integrated\"}}"));
        assertEquals("integrated", EarlyGpuDevicePreference.parse(
                "{\"presentation\":{\"gpu_device\":\" integrated \"}}"));
        assertEquals("discrete", EarlyGpuDevicePreference.parse(
                "{\"presentation\":{\"gpu_device\":\"\\tdiscrete\\r\\n\"}}"));
        assertNull(EarlyGpuDevicePreference.parse(
                "{\"presentation\":{\"gpu_device\":\"  \"}}"));
        assertNull(EarlyGpuDevicePreference.parse(null));
        assertNull(EarlyGpuDevicePreference.parse("not json"));

        EarlyGpuDevicePreference.install("integrated");
        assertEquals("integrated", EarlyGpuDevicePreference.earlyPreference());
        EarlyGpuDevicePreference.install(" discrete ");
        assertEquals("discrete", EarlyGpuDevicePreference.earlyPreference());
        EarlyGpuDevicePreference.install("  ");
        assertNull(EarlyGpuDevicePreference.earlyPreference());
        EarlyGpuDevicePreference.install(null);
        assertNull(EarlyGpuDevicePreference.earlyPreference());
    }
}
