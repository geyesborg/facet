package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.lwjgl.vulkan.VK10.VK_FORMAT_D16_UNORM;
import static org.lwjgl.vulkan.VK10.VK_FORMAT_D32_SFLOAT;
import static org.lwjgl.vulkan.VK10.VK_FORMAT_D32_SFLOAT_S8_UINT;
import static org.lwjgl.vulkan.VK10.VK_FORMAT_UNDEFINED;

/**
 * Property whitespace is ASCII: a control-padded
 * {@code facet.vulkan.depthFormat} override refuses like an em-space pad
 * already does, instead of landing as the canonical format because
 * {@code String.trim} removed the pad.
 */
class VulkanDepthFormatControlPaddedOverrideContractTest {

    @Test
    void controlPaddedOverridesRefuse() {
        assertEquals(VK_FORMAT_UNDEFINED, VulkanDepthFormat.formatNamed("\u001cD32_SFLOAT"));
        assertEquals(VK_FORMAT_UNDEFINED, VulkanDepthFormat.formatNamed("D16_UNORM\u001d"));
        assertEquals(VK_FORMAT_UNDEFINED, VulkanDepthFormat.formatNamed("\u0001D32_SFLOAT_S8_UINT"));
        assertEquals(VK_FORMAT_UNDEFINED, VulkanDepthFormat.formatNamed("\u007fD32_SFLOAT"));
    }

    @Test
    void unicodePaddedOverridesStillRefuse() {
        assertEquals(VK_FORMAT_UNDEFINED, VulkanDepthFormat.formatNamed("\u2003D32_SFLOAT"));
        assertEquals(VK_FORMAT_UNDEFINED, VulkanDepthFormat.formatNamed("D32_SFLOAT\u2003"));
    }

    @Test
    void canonicalAnyCaseAndAsciiPaddedAreUnchanged() {
        assertEquals(VK_FORMAT_D32_SFLOAT, VulkanDepthFormat.formatNamed("D32_SFLOAT"));
        assertEquals(VK_FORMAT_D16_UNORM, VulkanDepthFormat.formatNamed(" d16_unorm "));
        assertEquals(VK_FORMAT_D32_SFLOAT_S8_UINT,
                VulkanDepthFormat.formatNamed("\tD32_SFLOAT_S8_UINT\n"));
        assertEquals(VK_FORMAT_UNDEFINED, VulkanDepthFormat.formatNamed("D32"));
        assertEquals(VK_FORMAT_UNDEFINED, VulkanDepthFormat.formatNamed(""));
        assertEquals(VK_FORMAT_UNDEFINED, VulkanDepthFormat.formatNamed(null));
    }
}
