package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.lwjgl.vulkan.VK10.VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL;
import static org.lwjgl.vulkan.VK10.VK_IMAGE_LAYOUT_DEPTH_STENCIL_ATTACHMENT_OPTIMAL;
import static org.lwjgl.vulkan.VK10.VK_IMAGE_LAYOUT_GENERAL;
import static org.lwjgl.vulkan.VK10.VK_IMAGE_LAYOUT_PREINITIALIZED;
import static org.lwjgl.vulkan.VK10.VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL;
import static org.lwjgl.vulkan.VK10.VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL;
import static org.lwjgl.vulkan.VK10.VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL;
import static org.lwjgl.vulkan.VK10.VK_IMAGE_LAYOUT_UNDEFINED;

/**
 * #1879: the readback restore-layout contract. On the gvcr3 validation leg the
 * frame colour image was read (the splash probe, and the routed reads that
 * resolve through {@code TextureCopyService.facet$readRestingLayout}) while
 * its owner's tracked layout was still UNDEFINED - the state the image is
 * born in, before the first acquire notes the render layout. The read's
 * restore barrier named that value as its newLayout, which is
 * VUID-VkImageMemoryBarrier-newLayout-01198, and the image was left tracked
 * as UNDEFINED for the next descriptor expecting the render layout
 * (VUID-vkCmdDraw-None-09600). The fix refuses such reads at the copy
 * service, the one sink every routed read passes through.
 *
 * <p>The decision itself is a device-free pure extraction and is executed
 * directly here, per AGENTS.md. The refusal's effect on a live frame (no
 * 01198 / 09600 on the splash presents) is a validation-leg measurement,
 * not something this test claims.
 */
class ReadbackRestoreLayoutContractTest {

    @Test
    void undefinedAndPreinitializedRestingLayoutsAreRefused() {
        assertFalse(TextureCopyService.facet$readbackRestoreLayoutUsable(VK_IMAGE_LAYOUT_UNDEFINED),
                "UNDEFINED names no defined content and is an illegal barrier newLayout (01198)");
        assertFalse(TextureCopyService.facet$readbackRestoreLayoutUsable(VK_IMAGE_LAYOUT_PREINITIALIZED),
                "PREINITIALIZED is the other layout 01198 forbids as a newLayout");
    }

    @Test
    void everyRealRestingLayoutStaysReadable() {
        assertTrue(TextureCopyService.facet$readbackRestoreLayoutUsable(VK_IMAGE_LAYOUT_GENERAL),
                "chain pairs and texture mirrors rest in GENERAL");
        assertTrue(TextureCopyService.facet$readbackRestoreLayoutUsable(
                        VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL),
                "the frame colour image rests in the render layout after its first acquire");
        assertTrue(TextureCopyService.facet$readbackRestoreLayoutUsable(
                        VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL),
                "the shadow map rests in SHADER_READ_ONLY_OPTIMAL (the depth read's caller-named form)");
        assertTrue(TextureCopyService.facet$readbackRestoreLayoutUsable(
                        VK_IMAGE_LAYOUT_DEPTH_STENCIL_ATTACHMENT_OPTIMAL),
                "a depth image resting in its attachment layout stays readable");
        assertTrue(TextureCopyService.facet$readbackRestoreLayoutUsable(
                        VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL),
                "a transfer-source resting layout is a real layout with defined content");
        assertTrue(TextureCopyService.facet$readbackRestoreLayoutUsable(
                        VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL),
                "a transfer-destination resting layout is a real layout with defined content");
    }

    @Test
    void theFrameImagesBirthLayoutIsTheRefusedOne() throws Exception {
        // The seat in one line: a freshly allocated frame target reports
        // UNDEFINED for its colour image, and that is exactly the value the
        // splash read passes as the resting layout before the first acquire.
        GllessFrameTarget target = TestInstances.allocate(GllessFrameTarget.class);
        target.noteColorImageLayout(VK_IMAGE_LAYOUT_UNDEFINED);
        assertFalse(TextureCopyService.facet$readbackRestoreLayoutUsable(target.colorImageLayout()),
                "a frame image that has never been acquired must not be read back");
        target.noteColorImageLayout(GllessFrameTarget.COLOR_RENDER_LAYOUT);
        assertTrue(TextureCopyService.facet$readbackRestoreLayoutUsable(target.colorImageLayout()),
                "once the first acquire notes the render layout, the same read is usable");
    }
}
