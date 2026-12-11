package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The title-screen panorama's sampler reach (2026-12-11): the cube faces record GL_NEAREST and the
 * 256x256 viewport texture records GL_LINEAR as their minification filters, which in GL sample the
 * base level only. The mirrors kept the default reach of 1, so the generated mip 1 was blended into
 * the menu background and it presented darker, desaturated and blurrier than vanilla. The reach the
 * recorded parameters justify is a pure function, driven here without a device.
 */
class SamplerReachMinFilterContractTest {

    @Test
    void aNonMipmapMinFilterForcesBaseLevelOnly() {
        assertEquals(0, VulkanGlTexture.desiredSamplerReach(1, true, false, -1, 9, false),
                "GL_NEAREST/GL_LINEAR minification reads level 0 only, whatever chain the mirror generated");
        assertEquals(0, VulkanGlTexture.desiredSamplerReach(4, true, true, 4, 11, false),
                "the non-mipmap filter wins over a recorded GL_TEXTURE_MAX_LEVEL");
    }

    @Test
    void aRecordedMaxLevelCapsTheReachAtTheGamesChain() {
        assertEquals(4, VulkanGlTexture.desiredSamplerReach(1, false, true, 4, 11, false),
                "the block atlas records MAX_LEVEL 4 and keeps exactly that reach");
        assertEquals(0, VulkanGlTexture.desiredSamplerReach(1, false, true, 0, 9, false),
                "a level-0-only allocation records MAX_LEVEL 0");
        assertEquals(2, VulkanGlTexture.desiredSamplerReach(1, false, true, 4, 3, false),
                "the reach never exceeds the levels the mirror image actually has");
    }

    @Test
    void aLaterMipmapFilterRestoresTheDefaultReach() {
        assertEquals(1, VulkanGlTexture.desiredSamplerReach(0, false, false, -1, 9, true),
                "when the filter that forced 0 becomes a mipmap filter, the default reach returns");
        assertEquals(4, VulkanGlTexture.desiredSamplerReach(0, false, true, 4, 11, true),
                "a recorded MAX_LEVEL is the restored reach when the game stated one");
    }

    @Test
    void nothingRecordedKeepsTheCurrentReach() {
        assertEquals(1, VulkanGlTexture.desiredSamplerReach(1, false, false, -1, 9, false),
                "a texture whose parameters were never recorded keeps its historical sampler");
        assertEquals(3, VulkanGlTexture.desiredSamplerReach(3, false, false, -1, 9, false),
                "a reach raised by game-written content is not lowered by silence");
    }
}
