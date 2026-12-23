package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Case folding is ASCII-only: a long-s spelling of the
 * {@code facet.vulkan.pipelineCache} opt-out leaves the pipeline cache
 * enabled, instead of disabling it because {@code equalsIgnoreCase}
 * folded U+017F to {@code s}. Drives the pure helper the static switch
 * initialiser reads through, since the switch itself is latched at
 * class load.
 */
class PipelineCacheSwitchUnicodeFoldContractTest {

    @Test
    void longSSpellingStaysEnabled() {
        assertFalse(VulkanContext.pipelineCacheDisabled("fal\u017fe"));
        assertFalse(VulkanContext.pipelineCacheDisabled("FAL\u017fE"));
    }

    @Test
    void canonicalAsciiAnyCaseSwitchIsUnchanged() {
        assertTrue(VulkanContext.pipelineCacheDisabled("false"));
        assertTrue(VulkanContext.pipelineCacheDisabled("FALSE"));
        assertTrue(VulkanContext.pipelineCacheDisabled("False"));
        assertFalse(VulkanContext.pipelineCacheDisabled("true"));
        assertFalse(VulkanContext.pipelineCacheDisabled("anything"));
        assertFalse(VulkanContext.pipelineCacheDisabled(null));
    }
}
