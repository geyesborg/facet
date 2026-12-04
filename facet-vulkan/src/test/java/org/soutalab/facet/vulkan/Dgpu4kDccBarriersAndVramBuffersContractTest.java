package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;
import org.lwjgl.vulkan.KHRSwapchain;
import org.lwjgl.vulkan.VK10;
import org.soutalab.facet.vulkan.hal.VulkanMemoryProfile;
import org.soutalab.facet.vulkan.terrain.lane1.Lane1TerrainFrontend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract tests for PR #2 (dGPU 4K DCC/CCS colour attachment layout, narrowed present/acquire
 * pipeline barriers, and DEVICE_LOCAL VRAM placement for Lane 1 GPU-only cull/atlas buffers).
 */
final class Dgpu4kDccBarriersAndVramBuffersContractTest {

    @Test
    void mainColorRenderLayoutUsesColorAttachmentOptimalWhileOffTargetStaysGeneral() {
        assertEquals(VK10.VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL,
                GllessFrameTarget.MAIN_COLOR_RENDER_LAYOUT,
                "main frame colour image must stay in COLOR_ATTACHMENT_OPTIMAL so hardware DCC/CCS remains active");
        assertEquals(VK10.VK_IMAGE_LAYOUT_GENERAL,
                GllessFrameTarget.COLOR_RENDER_LAYOUT,
                "off-target pairs keep GENERAL for copy/sampling interop");
    }

    @Test
    void presentTransitionSlotAndMasksSupportColorAttachmentOptimalWithoutAllCommandsStall() {
        assertEquals(0, VulkanSwapchain.facet$presentTransitionSlot(VK10.VK_IMAGE_LAYOUT_UNDEFINED));
        assertEquals(1, VulkanSwapchain.facet$presentTransitionSlot(VK10.VK_IMAGE_LAYOUT_GENERAL));
        assertEquals(2, VulkanSwapchain.facet$presentTransitionSlot(KHRSwapchain.VK_IMAGE_LAYOUT_PRESENT_SRC_KHR));
        assertEquals(3, VulkanSwapchain.facet$presentTransitionSlot(VK10.VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL));
        assertEquals(-1, VulkanSwapchain.facet$presentTransitionSlot(VK10.VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL));

        int[] colorOptimalMasks = VulkanSwapchain.facet$presentTransitionMasks(
                VK10.VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);
        assertEquals(VK10.VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT, colorOptimalMasks[0],
                "COLOR_ATTACHMENT_OPTIMAL -> PRESENT_SRC_KHR flushes only colour-attachment writes");
        assertEquals(VK10.VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT, colorOptimalMasks[1],
                "COLOR_ATTACHMENT_OPTIMAL -> PRESENT_SRC_KHR must not stall ALL_COMMANDS_BIT");

        int[] undefinedMasks = VulkanSwapchain.facet$presentTransitionMasks(VK10.VK_IMAGE_LAYOUT_UNDEFINED);
        assertEquals(0, undefinedMasks[0]);
        assertEquals(VK10.VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT, undefinedMasks[1],
                "UNDEFINED -> PRESENT_SRC_KHR aligns with narrowed COLOR_ATTACHMENT_OUTPUT_BIT acquire wait");
    }

    @Test
    void lane1GpuOnlyBuffersUseDeviceLocalOnDiscreteGpusOnly() {
        assertTrue(Lane1TerrainFrontend.shouldUseDeviceLocalBuffer(VulkanMemoryProfile.DGPU_STAGED, false));
        assertTrue(Lane1TerrainFrontend.shouldUseDeviceLocalBuffer(VulkanMemoryProfile.DGPU_REBAR, false));
        assertFalse(Lane1TerrainFrontend.shouldUseDeviceLocalBuffer(VulkanMemoryProfile.UMA_ZERO_COPY, false));
        assertFalse(Lane1TerrainFrontend.shouldUseDeviceLocalBuffer(null, false));

        // Debug census readback forces host-mapped placement even on dGPUs.
        assertFalse(Lane1TerrainFrontend.shouldUseDeviceLocalBuffer(VulkanMemoryProfile.DGPU_STAGED, true));
        assertFalse(Lane1TerrainFrontend.shouldUseDeviceLocalBuffer(VulkanMemoryProfile.DGPU_REBAR, true));
    }
}
