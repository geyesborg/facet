package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The mip chain length a mipmapped render target is created with
 * (NEON-PACK-DIAGNOSIS T1-3): {@code colortexNMipmapEnabled} targets carry a
 * full chain down to 1x1 - floor(log2(max extent)) + 1 levels - so the
 * executor's blit generation and the sampled view span exactly the levels
 * the image was allocated with.
 */
class PackAttachmentsMipChainTest {

    @Test
    void chainLengthIsTheFullBlitDepth() {
        assertEquals(1, PackAttachments.mipLevelsFor(1, 1));
        assertEquals(2, PackAttachments.mipLevelsFor(2, 1));
        assertEquals(8, PackAttachments.mipLevelsFor(128, 128));
        assertEquals(9, PackAttachments.mipLevelsFor(256, 128), "the larger axis decides");
        assertEquals(11, PackAttachments.mipLevelsFor(1920, 1080));
        assertEquals(12, PackAttachments.mipLevelsFor(3840, 2160));
    }
}
