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
 * {@code String.trim} removed the pad. The trim lives in
 * {@code overrideNamed}; {@code formatNamed} itself stays exact.
 */
class VulkanDepthFormatControlPaddedOverrideContractTest {

    @Test
    void controlPaddedOverridesRefuse() {
        assertEquals(VK_FORMAT_UNDEFINED, VulkanDepthFormat.overrideNamed("\u001cD32_SFLOAT"));
        assertEquals(VK_FORMAT_UNDEFINED, VulkanDepthFormat.overrideNamed("D16_UNORM\u001d"));
        assertEquals(VK_FORMAT_UNDEFINED, VulkanDepthFormat.overrideNamed("\u0001D32_SFLOAT_S8_UINT"));
        assertEquals(VK_FORMAT_UNDEFINED, VulkanDepthFormat.overrideNamed("\u007fD32_SFLOAT"));
    }

    @Test
    void unicodePaddedOverridesStillRefuse() {
        assertEquals(VK_FORMAT_UNDEFINED, VulkanDepthFormat.overrideNamed("\u2003D32_SFLOAT"));
        assertEquals(VK_FORMAT_UNDEFINED, VulkanDepthFormat.overrideNamed("D32_SFLOAT\u2003"));
    }

    @Test
    void canonicalAnyCaseAndAsciiPaddedAreUnchanged() {
        assertEquals(VK_FORMAT_D32_SFLOAT, VulkanDepthFormat.overrideNamed("D32_SFLOAT"));
        assertEquals(VK_FORMAT_D16_UNORM, VulkanDepthFormat.overrideNamed(" d16_unorm "));
        assertEquals(VK_FORMAT_D32_SFLOAT_S8_UINT,
                VulkanDepthFormat.overrideNamed("\tD32_SFLOAT_S8_UINT\n"));
        assertEquals(VK_FORMAT_UNDEFINED, VulkanDepthFormat.overrideNamed("D32"));
        assertEquals(VK_FORMAT_UNDEFINED, VulkanDepthFormat.overrideNamed(""));
        assertEquals(VK_FORMAT_UNDEFINED, VulkanDepthFormat.overrideNamed(null));
    }

    @Test
    void formatNamedStaysExact() {
        assertEquals(VK_FORMAT_D32_SFLOAT, VulkanDepthFormat.formatNamed("D32_SFLOAT"));
        assertEquals(VK_FORMAT_UNDEFINED, VulkanDepthFormat.formatNamed(" D32_SFLOAT"));
        assertEquals(VK_FORMAT_UNDEFINED, VulkanDepthFormat.formatNamed("D32_SFLOAT "));
        assertEquals(VK_FORMAT_UNDEFINED, VulkanDepthFormat.formatNamed(null));
    }
}
