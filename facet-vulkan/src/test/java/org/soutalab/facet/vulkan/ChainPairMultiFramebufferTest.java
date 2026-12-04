package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryStack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.lwjgl.vulkan.VK10.*;

class ChainPairMultiFramebufferTest {
    @Test
    void chainWindowsDeclareEveryLiveColorViewInSlotOrder() {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            var views = stack.longs(100, 101, 102, 103, 104, 105, 106, 107);
            for (int count = 1; count <= 8; count++) {
                var info = Lane2ImmediateRecorder.facet$windowRenderingInfo(stack,
                        views.limit(count), 200, VK_FORMAT_D32_SFLOAT_S8_UINT, 256, 128, true);
                assertEquals(count, info.colorAttachmentCount());
                assertEquals(256, info.renderArea().extent().width());
                assertEquals(128, info.renderArea().extent().height());
                for (int slot = 0; slot < count; slot++) {
                    var color = info.pColorAttachments().get(slot);
                    assertEquals(100L + slot, color.imageView());
                    assertEquals(VulkanTerrainPipeline.COLOR_ATTACHMENT_LAYOUT, color.imageLayout());
                    assertEquals(VK_ATTACHMENT_LOAD_OP_LOAD, color.loadOp());
                    assertEquals(VK_ATTACHMENT_STORE_OP_STORE, color.storeOp());
                }
                assertEquals(200, info.pDepthAttachment().imageView());
            }
        }
    }

    @Test
    void pairWindowsDeclareThePairLayoutForEverySlot() {
        // The production begin site passes the attached image's own layout: a chain-pair window's images
        // rest in GENERAL, and declaring the frame layout for them is VUID-vkCmdBeginRendering-09592.
        try (MemoryStack stack = MemoryStack.stackPush()) {
            var views = stack.longs(100, 101, 102);
            var info = Lane2ImmediateRecorder.facet$windowRenderingInfo(stack,
                    views.limit(3), 200, VK_FORMAT_D32_SFLOAT_S8_UINT, 256, 128, true, false,
                    VK_IMAGE_LAYOUT_GENERAL);
            assertEquals(3, info.colorAttachmentCount());
            for (int slot = 0; slot < 3; slot++) {
                assertEquals(VK_IMAGE_LAYOUT_GENERAL, info.pColorAttachments().get(slot).imageLayout());
            }
        }
    }
}
