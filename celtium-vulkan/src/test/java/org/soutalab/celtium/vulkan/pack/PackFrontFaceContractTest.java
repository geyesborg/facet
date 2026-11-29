package org.soutalab.celtium.vulkan.pack;

import org.junit.jupiter.api.Test;
import org.soutalab.celtium.vulkan.VulkanCullState;
import org.soutalab.celtium.vulkan.terrain.lane1.Lane1TerrainFrontend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.lwjgl.vulkan.VK10.VK_FRONT_FACE_CLOCKWISE;
import static org.lwjgl.vulkan.VK10.VK_FRONT_FACE_COUNTER_CLOCKWISE;

/**
 * The pack half of the C-1 contract (Neon culling review, 2026-11-29): pack graphics
 * pipelines are built in the same frame convention as Lane 1's terrain pipelines -
 * OpenGL-wound geometry, the game's own matrices with no Y flip anywhere in the
 * transform chain, and the positive-height viewport {@code PackPipelineFactory}
 * itself binds in {@code bindGraphics} - so their front face is the same
 * {@code VK_FRONT_FACE_CLOCKWISE} the verified GL mapping selects. Declaring the
 * OpenGL value here culls the outward faces of every culled pack draw (the latent
 * twin of the Lane 1 defect, on the pack-ON path only).
 */
class PackFrontFaceContractTest {

    @Test
    void thePackFrontFaceIsTheVerifiedFramebufferMapping() {
        assertEquals(VK_FRONT_FACE_CLOCKWISE, PackPipelineFactory.FRONT_FACE,
                "GL counter-clockwise winding is Vulkan clockwise in this framebuffer");
        assertEquals(
                VulkanCullState.vkFrontFace(VulkanCullState.encode(true,
                        VulkanCullState.GL_BACK, VulkanCullState.GL_CCW)),
                PackPipelineFactory.FRONT_FACE,
                "the pack factory declares the same front face the GPU-verified GL"
                        + " mapping selects for GL's default pair"
                        + " (docs/evidence/cull-face-2026-11-03.md)");
        assertEquals(Lane1TerrainFrontend.FRONT_FACE, PackPipelineFactory.FRONT_FACE,
                "the two C-1 seats fixed together must stay the same value");
        assertTrue(PackPipelineFactory.FRONT_FACE != VK_FRONT_FACE_COUNTER_CLOCKWISE,
                "the pre-fix value is the defect this contract exists to keep out");
    }
}
