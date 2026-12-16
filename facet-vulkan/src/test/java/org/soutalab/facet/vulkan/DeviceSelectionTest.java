package org.soutalab.facet.vulkan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Contract for the deterministic GL-less device ranking of issue #1881: the chosen device
 * must be a pure function of the candidate set and the user's preference, never of the
 * order the Vulkan loader enumerated the devices in.
 */
class DeviceSelectionTest {

    private static final DeviceSelection.Candidate IGPU =
            new DeviceSelection.Candidate("AMD Radeon(TM) Graphics", "uuid-igpu",
                    DeviceSelection.TYPE_INTEGRATED);
    private static final DeviceSelection.Candidate DGPU =
            new DeviceSelection.Candidate("NVIDIA GeForce RTX 4080", "uuid-dgpu",
                    DeviceSelection.TYPE_DISCRETE);

    @Test
    void discreteWinsRegardlessOfEnumerationOrder() {
        assertEquals(DGPU, DeviceSelection.rank("auto", List.of(IGPU, DGPU)).get(0));
        assertEquals(DGPU, DeviceSelection.rank("auto", List.of(DGPU, IGPU)).get(0));
        assertEquals(DGPU, DeviceSelection.rank(null, List.of(IGPU, DGPU)).get(0));
    }

    @Test
    void explicitTypePreferenceBeatsAutomaticRanking() {
        assertEquals(IGPU, DeviceSelection.rank("integrated", List.of(DGPU, IGPU)).get(0));
        assertEquals(DGPU, DeviceSelection.rank("discrete", List.of(IGPU, DGPU)).get(0));
    }

    @Test
    void nameAndUuidPreferencesMatch() {
        assertEquals(IGPU, DeviceSelection.rank("radeon", List.of(DGPU, IGPU)).get(0));
        assertEquals(IGPU, DeviceSelection.rank("UUID-IGPU", List.of(DGPU, IGPU)).get(0));
        assertTrue(DeviceSelection.preferenceMatched("radeon", List.of(DGPU, IGPU)));
    }

    @Test
    void unmatchedPreferenceFallsBackToAutomaticRanking() {
        assertFalse(DeviceSelection.preferenceMatched("no-such-gpu", List.of(DGPU, IGPU)));
        assertEquals(DGPU, DeviceSelection.rank("no-such-gpu", List.of(IGPU, DGPU)).get(0));
    }

    @Test
    void sameTypeTiesBreakOnNameThenUuid() {
        DeviceSelection.Candidate b = new DeviceSelection.Candidate("B GPU", "uuid-2",
                DeviceSelection.TYPE_DISCRETE);
        DeviceSelection.Candidate a = new DeviceSelection.Candidate("A GPU", "uuid-1",
                DeviceSelection.TYPE_DISCRETE);
        assertEquals(List.of(a, b), DeviceSelection.rank("auto", List.of(b, a)));
        assertEquals(List.of(a, b), DeviceSelection.rank("auto", List.of(a, b)));
    }
}
