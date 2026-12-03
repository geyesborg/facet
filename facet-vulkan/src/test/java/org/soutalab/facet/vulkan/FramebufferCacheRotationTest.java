package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryStack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.lwjgl.vulkan.VK10.VK_FORMAT_D32_SFLOAT;

/** Every window uses its current swapchain view, including when the view rotates back. */
class FramebufferCacheRotationTest {
    @Test
    void successiveWindowsUseTheSuppliedViewsAndExtent() {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            for (long view : new long[] {11, 12, 13, 11}) {
                int width = 800 + (int) view;
                var info = Lane2ImmediateRecorder.facet$windowRenderingInfo(stack,
                        stack.longs(view), view + 100, VK_FORMAT_D32_SFLOAT, width, 600, false);
                assertEquals(view, info.pColorAttachments().get(0).imageView());
                assertEquals(view + 100, info.pDepthAttachment().imageView());
                assertEquals(width, info.renderArea().extent().width());
                assertEquals(600, info.renderArea().extent().height());
            }
        }
    }
}
