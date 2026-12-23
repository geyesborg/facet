package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;
import org.lwjgl.vulkan.KHRDriverProperties;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Case folding is ASCII-only: a long-s spelling of the
 * {@code facet.vulkan.presentTransferOnly} opt-out reads as unrecognised and
 * leaves the automatic AMD-proprietary-driver rule in charge, instead of
 * forcing the direct shape because {@code equalsIgnoreCase} folded U+017F
 * to {@code s}.
 */
class PresentTransferOnlySwitchUnicodeFoldContractTest {

    @Test
    void longSSpellingLeavesTheAutomaticRuleInCharge() {
        int amdProprietary = KHRDriverProperties.VK_DRIVER_ID_AMD_PROPRIETARY_KHR;
        int radv = KHRDriverProperties.VK_DRIVER_ID_MESA_RADV_KHR;
        assertTrue(VulkanSwapchain.presentTransferOnlyFor("fal\u017fe", amdProprietary));
        assertTrue(VulkanSwapchain.presentTransferOnlyFor("FAL\u017fE", amdProprietary));
        assertFalse(VulkanSwapchain.presentTransferOnlyFor("fal\u017fe", radv));
    }

    @Test
    void canonicalAsciiAnyCaseSwitchIsUnchanged() {
        int amdProprietary = KHRDriverProperties.VK_DRIVER_ID_AMD_PROPRIETARY_KHR;
        int radv = KHRDriverProperties.VK_DRIVER_ID_MESA_RADV_KHR;
        assertFalse(VulkanSwapchain.presentTransferOnlyFor("false", amdProprietary));
        assertFalse(VulkanSwapchain.presentTransferOnlyFor("FALSE", amdProprietary));
        assertTrue(VulkanSwapchain.presentTransferOnlyFor("true", radv));
        assertTrue(VulkanSwapchain.presentTransferOnlyFor("TRUE", radv));
        assertTrue(VulkanSwapchain.presentTransferOnlyFor(null, amdProprietary));
        assertFalse(VulkanSwapchain.presentTransferOnlyFor("auto", radv));
    }
}
