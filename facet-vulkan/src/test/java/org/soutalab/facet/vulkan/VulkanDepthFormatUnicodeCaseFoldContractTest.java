package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.lwjgl.vulkan.VK10.VK_FORMAT_D16_UNORM;
import static org.lwjgl.vulkan.VK10.VK_FORMAT_D32_SFLOAT;
import static org.lwjgl.vulkan.VK10.VK_FORMAT_D32_SFLOAT_S8_UINT;
import static org.lwjgl.vulkan.VK10.VK_FORMAT_UNDEFINED;

/**
 * Format names are ASCII: a Unicode case-fold spelling of a
 * {@code facet.vulkan.depthFormat} override refuses like any mistyped
 * name, instead of landing as the canonical format because
 * {@code String.equalsIgnoreCase} folded it. ASCII case still resolves.
 */
class VulkanDepthFormatUnicodeCaseFoldContractTest {

    @Test
    void unicodeCaseFoldSpellingsRefuse() {
        assertEquals(VK_FORMAT_UNDEFINED, VulkanDepthFormat.formatNamed("D32_\u017fFLOAT"));
        assertEquals(VK_FORMAT_UNDEFINED, VulkanDepthFormat.formatNamed("D32_SFLOAT_S8_U\u0131NT"));
        assertEquals(VK_FORMAT_UNDEFINED, VulkanDepthFormat.overrideNamed("D32_\u017fFLOAT_S8_UINT"));
        assertEquals(VK_FORMAT_UNDEFINED, VulkanDepthFormat.overrideNamed(" d24_unorm_\u017f8_uint "));
    }

    @Test
    void asciiCaseStillResolves() {
        assertEquals(VK_FORMAT_D32_SFLOAT, VulkanDepthFormat.formatNamed("D32_SFLOAT"));
        assertEquals(VK_FORMAT_D32_SFLOAT, VulkanDepthFormat.formatNamed("d32_sfloat"));
        assertEquals(VK_FORMAT_D16_UNORM, VulkanDepthFormat.formatNamed("D16_Unorm"));
        assertEquals(VK_FORMAT_D32_SFLOAT_S8_UINT,
                VulkanDepthFormat.overrideNamed("\tD32_SFLOAT_S8_UINT\n"));
    }

    @Test
    void paddedBogusAndNullStillRefuse() {
        assertEquals(VK_FORMAT_UNDEFINED, VulkanDepthFormat.formatNamed(" D32_SFLOAT"));
        assertEquals(VK_FORMAT_UNDEFINED, VulkanDepthFormat.formatNamed("D32_SFLOAT "));
        assertEquals(VK_FORMAT_UNDEFINED, VulkanDepthFormat.formatNamed("D32"));
        assertEquals(VK_FORMAT_UNDEFINED, VulkanDepthFormat.formatNamed(""));
        assertEquals(VK_FORMAT_UNDEFINED, VulkanDepthFormat.formatNamed(null));
        assertEquals(VK_FORMAT_UNDEFINED, VulkanDepthFormat.overrideNamed(null));
    }
}
