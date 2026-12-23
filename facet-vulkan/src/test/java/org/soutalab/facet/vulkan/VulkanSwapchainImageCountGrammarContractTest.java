package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * {@code facet.vulkan.swapchainImages} resolves through the tree's
 * numeric-knob grammar: surrounding ASCII whitespace is ignored, so a
 * padded {@code " 2 "} is the count asked for instead of
 * {@code Integer.getInteger} silently resolving it to the default three
 * while the named property still blocks the settings override. Drives the
 * pure two-input production parse, like the vsync override above it.
 */
class VulkanSwapchainImageCountGrammarContractTest {

    @Test
    void asciiPaddedPropertyIsTheCountAskedFor() {
        assertEquals(2, VulkanSwapchain.desiredImageCount(" 2 ", null));
        assertEquals(2, VulkanSwapchain.desiredImageCount("\t2\r\n", Integer.valueOf(4)));
        assertEquals(1, VulkanSwapchain.desiredImageCount(" 1", null));
    }

    @Test
    void canonicalValuesAndClampAreUnchanged() {
        assertEquals(1, VulkanSwapchain.desiredImageCount("1", null));
        assertEquals(4, VulkanSwapchain.desiredImageCount("4", null));
        assertEquals(4, VulkanSwapchain.desiredImageCount("9", null));
        assertEquals(1, VulkanSwapchain.desiredImageCount("0", null));
        assertEquals(1, VulkanSwapchain.desiredImageCount("-2", null));
        assertEquals(2, VulkanSwapchain.desiredImageCount("0x2", null));
        assertEquals(2, VulkanSwapchain.desiredImageCount("+2", null));
    }

    @Test
    void namedUnrecognisedPropertyStillResolvesToThreeOverTheOverride() {
        assertEquals(3, VulkanSwapchain.desiredImageCount("garbage", Integer.valueOf(2)));
        assertEquals(3, VulkanSwapchain.desiredImageCount("", null));
        assertEquals(3, VulkanSwapchain.desiredImageCount("\u20032", null));
        assertEquals(3, VulkanSwapchain.desiredImageCount("2\u001c", null));
        assertEquals(3, VulkanSwapchain.desiredImageCount("9999999999", null));
    }

    @Test
    void unsetPropertyKeepsOverrideThenShippedThree() {
        assertEquals(2, VulkanSwapchain.desiredImageCount(null, Integer.valueOf(2)));
        assertEquals(4, VulkanSwapchain.desiredImageCount(null, Integer.valueOf(9)));
        assertEquals(1, VulkanSwapchain.desiredImageCount(null, Integer.valueOf(0)));
        assertEquals(3, VulkanSwapchain.desiredImageCount(null, null));
    }
}
