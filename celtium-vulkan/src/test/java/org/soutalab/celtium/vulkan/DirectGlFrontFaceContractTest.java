package org.soutalab.celtium.vulkan;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;
import org.lwjgl.vulkan.VK10;

/**
 * The DirectGL sink's front-face translation (glprobe seat 2): Facet presents GL's
 * Y-up row-major geometry into a Vulkan framebuffer whose Y axis runs the other way,
 * so GL counter-clockwise fronts are CLOCKWISE fronts there - the convention
 * VulkanCullState, VulkanTerrainPipeline, Lane1TerrainFrontend and PackPipelineFactory
 * all follow. Lane 3 alone had the pair swapped, which, under the CULL_BACK the state
 * sync carried in, culled every front-facing converted draw.
 */
class DirectGlFrontFaceContractTest {

    @Test
    void glCcwFrontsReadAsClockwiseInTheFlippedFramebuffer() {
        assertEquals(VK10.VK_FRONT_FACE_CLOCKWISE, VulkanDirectGlSink.frontFaceOf(true),
                "frontFaceCcw (GL_CCW) must map to VK_FRONT_FACE_CLOCKWISE");
        assertEquals(VK10.VK_FRONT_FACE_COUNTER_CLOCKWISE, VulkanDirectGlSink.frontFaceOf(false),
                "frontFaceCcw = false (GL_CW) must map to VK_FRONT_FACE_COUNTER_CLOCKWISE");
    }
}
