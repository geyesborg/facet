package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;
import org.lwjgl.vulkan.KHRDriverProperties;
import org.soutalab.facet.vulkan.hal.PresentEngine;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins the current-architecture form of the issue #422 (a) remainder: the transfer-only
 * swapchain default, scoped to the driver the finding names.
 * <ul>
 *   <li>Automatically (property unset or unrecognised), {@link VulkanSwapchain#presentTransferOnlyFor}
 *       answers transfer-only only for the AMD proprietary driver - the RDNA3 displayable-DCC
 *       seat. RADV, Intel, NVIDIA and an unidentified driver keep the direct shape, whose
 *       colour-attachment usage the direct present requires.</li>
 *   <li>The {@code facet.vulkan.presentTransferOnly} property overrides the automatic rule in
 *       both directions, on any driver.</li>
 *   <li>{@link PresentEngine#usageAllowsBorrow} refuses to lend a transfer-only generation's
 *       images as render targets, so the frames of such a generation take the composed present
 *       (the borrow gate in {@code PresentSwapchain} consults it).</li>
 * </ul>
 */
class SwapchainRdna3TransferOnlyDefaultTest {

    @Test
    void automaticRuleDefaultsTransferOnlyOnlyOnAmdProprietary() {
        int amdProprietary = KHRDriverProperties.VK_DRIVER_ID_AMD_PROPRIETARY_KHR;
        assertTrue(VulkanSwapchain.presentTransferOnlyFor(null, amdProprietary));
        assertFalse(VulkanSwapchain.presentTransferOnlyFor(null,
                KHRDriverProperties.VK_DRIVER_ID_MESA_RADV_KHR));
        assertFalse(VulkanSwapchain.presentTransferOnlyFor(null,
                KHRDriverProperties.VK_DRIVER_ID_AMD_OPEN_SOURCE_KHR));
        assertFalse(VulkanSwapchain.presentTransferOnlyFor(null,
                KHRDriverProperties.VK_DRIVER_ID_INTEL_OPEN_SOURCE_MESA_KHR));
        assertFalse(VulkanSwapchain.presentTransferOnlyFor(null,
                KHRDriverProperties.VK_DRIVER_ID_NVIDIA_PROPRIETARY_KHR));
        // No device contract has run yet: an unidentified driver is not the named seat.
        assertFalse(VulkanSwapchain.presentTransferOnlyFor(null, -1));
    }

    @Test
    void unrecognisedPropertyValuesLeaveTheAutomaticRuleInCharge() {
        int amdProprietary = KHRDriverProperties.VK_DRIVER_ID_AMD_PROPRIETARY_KHR;
        assertTrue(VulkanSwapchain.presentTransferOnlyFor("auto", amdProprietary));
        assertFalse(VulkanSwapchain.presentTransferOnlyFor("auto",
                KHRDriverProperties.VK_DRIVER_ID_MESA_RADV_KHR));
        assertFalse(VulkanSwapchain.presentTransferOnlyFor("",
                KHRDriverProperties.VK_DRIVER_ID_MESA_RADV_KHR));
    }

    @Test
    void explicitPropertyOverridesTheAutomaticRuleBothWays() {
        int amdProprietary = KHRDriverProperties.VK_DRIVER_ID_AMD_PROPRIETARY_KHR;
        int radv = KHRDriverProperties.VK_DRIVER_ID_MESA_RADV_KHR;
        assertTrue(VulkanSwapchain.presentTransferOnlyFor("true", radv));
        assertTrue(VulkanSwapchain.presentTransferOnlyFor("TRUE", -1));
        assertFalse(VulkanSwapchain.presentTransferOnlyFor("false", amdProprietary));
        assertFalse(VulkanSwapchain.presentTransferOnlyFor("False", radv));
    }

    @Test
    void transferOnlyGenerationsAreNeverBorrowed() {
        assertFalse(PresentEngine.usageAllowsBorrow(
                SwapchainCreateArguments.USAGE_TRANSFER_DST
                        | SwapchainCreateArguments.USAGE_TRANSFER_SRC));
        assertTrue(PresentEngine.usageAllowsBorrow(
                SwapchainCreateArguments.USAGE_COLOR_ATTACHMENT
                        | SwapchainCreateArguments.USAGE_TRANSFER_DST
                        | SwapchainCreateArguments.USAGE_TRANSFER_SRC));
        assertTrue(PresentEngine.usageAllowsBorrow(SwapchainCreateArguments.USAGE_COLOR_ATTACHMENT));
    }
}
