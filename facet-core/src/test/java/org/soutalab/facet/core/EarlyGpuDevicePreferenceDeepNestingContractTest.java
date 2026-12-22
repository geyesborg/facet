package org.soutalab.facet.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

/**
 * The early gpu_device parse resolves anything malformed to null
 * (automatic ranking), never to a launch failure. Deeply nested values
 * in another section used to overflow the scanner's recursion and throw
 * StackOverflowError out of parse() instead.
 */
class EarlyGpuDevicePreferenceDeepNestingContractTest {

    @Test
    void deeplyNestedArrayResolvesToNull() {
        String config = "{\"quality\":{\"x\":" + "[".repeat(100_000) + "]".repeat(100_000)
                + "},\"presentation\":{\"gpu_device\":\"integrated\"}}";

        assertNull(EarlyGpuDevicePreference.parse(config));
    }

    @Test
    void deeplyNestedObjectResolvesToNull() {
        String config = "{\"quality\":" + "{\"x\":".repeat(100_000) + "1" + "}".repeat(100_000)
                + ",\"presentation\":{\"gpu_device\":\"integrated\"}}";

        assertNull(EarlyGpuDevicePreference.parse(config));
    }

    @Test
    void ordinaryNestingIsUnchanged() {
        String config = "{\"shaders\":{\"shader_pack_option_overrides\":{\"Pack\":{\"A\":\"1\"}}},"
                + "\"elements\":{\"entity_max_distance_by_type\":{\"minecraft:zombie\":32.0}},"
                + "\"presentation\":{\"gpu_device\":\"integrated\"}}";

        assertEquals("integrated", EarlyGpuDevicePreference.parse(config));
    }
}
