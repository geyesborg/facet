package org.soutalab.facet.vulkan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Config whitespace is ASCII, so a control-padded {@code gpu_device}
 * preference must miss like an em-space pad instead of matching as the
 * canonical spelling through {@code String.trim} (which removes every
 * control at or below space).
 */
class DeviceSelectionControlPaddedContractTest {

    private static final DeviceSelection.Candidate IGPU =
            new DeviceSelection.Candidate("AMD Radeon(TM) Graphics", "uuid-igpu",
                    DeviceSelection.TYPE_INTEGRATED);
    private static final DeviceSelection.Candidate DGPU =
            new DeviceSelection.Candidate("NVIDIA GeForce RTX 4080", "uuid-dgpu",
                    DeviceSelection.TYPE_DISCRETE);
    private static final List<DeviceSelection.Candidate> BOTH = List.of(DGPU, IGPU);

    @Test
    void controlPaddedTypeKeywordsMiss() {
        assertFalse(DeviceSelection.preferenceMatched("\u001cintegrated", BOTH));
        assertFalse(DeviceSelection.preferenceMatched("discrete\u001d", BOTH));
        assertFalse(DeviceSelection.preferenceMatched("\u0001integrated\u001f", BOTH));
        assertEquals(DGPU, DeviceSelection.rank("\u001cintegrated", BOTH).get(0));
    }

    @Test
    void controlPaddedNameAndUuidMiss() {
        assertFalse(DeviceSelection.preferenceMatched("\u001cradeon", BOTH));
        assertFalse(DeviceSelection.preferenceMatched("uuid-igpu\u001d", BOTH));
        assertFalse(DeviceSelection.preferenceMatched("\u0003", BOTH));
    }

    @Test
    void canonicalAnyCaseAndAsciiPaddedFormsStillMatch() {
        assertTrue(DeviceSelection.preferenceMatched("integrated", BOTH));
        assertTrue(DeviceSelection.preferenceMatched("INTEGRATED", BOTH));
        assertTrue(DeviceSelection.preferenceMatched(" integrated ", BOTH));
        assertTrue(DeviceSelection.preferenceMatched("\t\n\u000b\fdiscrete\r", BOTH));
        assertTrue(DeviceSelection.preferenceMatched(" radeon ", BOTH));
        assertTrue(DeviceSelection.preferenceMatched("UUID-IGPU", BOTH));
        assertEquals(IGPU, DeviceSelection.rank(" integrated ", BOTH).get(0));
    }

    @Test
    void autoBlankNullAndEmSpaceFormsUnchanged() {
        assertFalse(DeviceSelection.preferenceMatched("auto", BOTH));
        assertFalse(DeviceSelection.preferenceMatched(" AUTO ", BOTH));
        assertFalse(DeviceSelection.preferenceMatched("", BOTH));
        assertFalse(DeviceSelection.preferenceMatched("  \t ", BOTH));
        assertFalse(DeviceSelection.preferenceMatched(null, BOTH));
        assertFalse(DeviceSelection.preferenceMatched("\u2003integrated", BOTH));
        assertFalse(DeviceSelection.preferenceMatched("no-such-gpu", BOTH));
    }
}
