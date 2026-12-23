package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Case folding is ASCII-only: a long-s spelling of the
 * {@code facet.vulkan.vsync} opt-out forces vsync on like any other
 * unrecognised value, instead of forcing it off because
 * {@code equalsIgnoreCase} folded U+017F to {@code s}. Drives the pure
 * two-input production parse, for both the direct property and the
 * probes-token fallback.
 */
class VsyncOverrideUnicodeFoldContractTest {

    @Test
    void longSSpellingForcesOn() {
        assertEquals(Boolean.TRUE, VulkanSwapchain.parseVsyncOverride("fal\u017fe", null));
        assertEquals(Boolean.TRUE, VulkanSwapchain.parseVsyncOverride("FAL\u017fE", null));
        assertEquals(Boolean.TRUE, VulkanSwapchain.parseVsyncOverride(null, "fal\u017fe"));
    }

    @Test
    void canonicalAsciiAnyCaseOverrideIsUnchanged() {
        assertEquals(Boolean.FALSE, VulkanSwapchain.parseVsyncOverride("false", null));
        assertEquals(Boolean.FALSE, VulkanSwapchain.parseVsyncOverride("FALSE", null));
        assertEquals(Boolean.FALSE, VulkanSwapchain.parseVsyncOverride("False", null));
        assertEquals(Boolean.TRUE, VulkanSwapchain.parseVsyncOverride("true", null));
        assertEquals(Boolean.TRUE, VulkanSwapchain.parseVsyncOverride("anything", null));
        assertNull(VulkanSwapchain.parseVsyncOverride(null, null));
    }
}
