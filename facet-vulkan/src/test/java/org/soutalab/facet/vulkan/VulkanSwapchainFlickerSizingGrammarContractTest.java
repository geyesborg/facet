package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The flicker sampler's sizing keys ({@code facet.debug.flickerFrom} /
 * {@code flickerPairs} / {@code flickerEvery}) resolve through the tree's
 * numeric-knob grammar: surrounding ASCII whitespace is ignored, so a padded
 * {@code " 64 "} is the pair count asked for instead of
 * {@code Integer.getInteger} silently resolving it to the default 1.
 * Drives the pure production parse; each key's shipped default is unchanged
 * and no clamping is added.
 */
class VulkanSwapchainFlickerSizingGrammarContractTest {

    @Test
    void asciiPaddedPropertyIsTheSizingAskedFor() {
        assertEquals(64, VulkanSwapchain.flickerSizing(" 64 ", 1));
        assertEquals(5, VulkanSwapchain.flickerSizing("\t5\r\n", 150));
        assertEquals(1, VulkanSwapchain.flickerSizing(" 1", 30));
        assertEquals(300, VulkanSwapchain.flickerSizing("300 ", 150));
    }

    @Test
    void canonicalValuesAndDecodeGrammarAreUnchanged() {
        assertEquals(150, VulkanSwapchain.flickerSizing("150", 150));
        assertEquals(1, VulkanSwapchain.flickerSizing("1", 1));
        assertEquals(0, VulkanSwapchain.flickerSizing("0", 30));
        assertEquals(-3, VulkanSwapchain.flickerSizing("-3", 30));
        assertEquals(16, VulkanSwapchain.flickerSizing("0x10", 1));
        assertEquals(8, VulkanSwapchain.flickerSizing("010", 1));
        assertEquals(12, VulkanSwapchain.flickerSizing("+12", 1));
    }

    @Test
    void unsetAndUnrecognisedKeepEachKeysDefault() {
        assertEquals(150, VulkanSwapchain.flickerSizing(null, 150));
        assertEquals(1, VulkanSwapchain.flickerSizing("", 1));
        assertEquals(30, VulkanSwapchain.flickerSizing("   ", 30));
        assertEquals(1, VulkanSwapchain.flickerSizing("garbage", 1));
        assertEquals(150, VulkanSwapchain.flickerSizing("\u20035", 150));
        assertEquals(30, VulkanSwapchain.flickerSizing("1\u001c", 30));
        assertEquals(1, VulkanSwapchain.flickerSizing("9999999999", 1));
    }
}
