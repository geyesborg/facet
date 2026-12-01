package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;
import org.lwjgl.vulkan.VK13;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The mip-generation blit's filter (Complementary audit EXE-11): colour
 * chains downsample linearly, depth chains with nearest - a linear blend of
 * two depth values is a depth that exists nowhere in the scene, and the
 * packs read the depth chain as geometry (depth of field, SSAO), not as
 * colour. Before the fix the blit filtered every target linearly.
 */
class PackAttachmentsMipFilterTest {

    @Test
    void depthChainsBlitWithNearest() {
        assertEquals(VK13.VK_FILTER_NEAREST, PackAttachments.mipFilterFor(true));
    }

    @Test
    void colourChainsBlitWithLinear() {
        assertEquals(VK13.VK_FILTER_LINEAR, PackAttachments.mipFilterFor(false));
    }
}
