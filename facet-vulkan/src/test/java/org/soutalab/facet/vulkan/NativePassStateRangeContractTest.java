package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.NativePassRegistry.PassState;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.lwjgl.vulkan.VK10.VK_COMPARE_OP_ALWAYS;
import static org.lwjgl.vulkan.VK10.VK_COMPARE_OP_LESS_OR_EQUAL;
import static org.lwjgl.vulkan.VK10.VK_COMPARE_OP_NEVER;

/**
 * {@link PassState} froze its depth compare op and cull encoding unchecked:
 * the compare op reaches {@code VkPipelineDepthStencilStateCreateInfo} raw,
 * so an out-of-range value only failed (or was undefined) at pipeline
 * creation, and cull bits outside the {@link VulkanCullState} encoding were
 * masked away downstream, silently aliasing another state.
 */
class NativePassStateRangeContractTest {

    private static PassState state(int depthCompareOp, int cull) {
        return new PassState(VulkanColorBlendState.legacy(), true, false, depthCompareOp, cull, 0);
    }

    @Test
    void compareOpOutsideVkCompareOpRangeIsRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> state(VK_COMPARE_OP_NEVER - 1, VulkanCullState.NONE));
        assertThrows(IllegalArgumentException.class,
                () -> state(VK_COMPARE_OP_ALWAYS + 1, VulkanCullState.NONE));
    }

    @Test
    void cullOutsideTheEncodingIsRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> state(VK_COMPARE_OP_ALWAYS, -1));
        assertThrows(IllegalArgumentException.class,
                () -> state(VK_COMPARE_OP_ALWAYS,
                        (VulkanCullState.FRONT_AND_BACK | VulkanCullState.FRONT_FACE_CW) + 1));
        // The winding bit alone: encode() discards the winding when culling
        // is off, so this value is no encoding it produces; culls() would
        // read it as culling while vkCullMode selects no cull mode.
        assertThrows(IllegalArgumentException.class,
                () -> state(VK_COMPARE_OP_ALWAYS, VulkanCullState.FRONT_FACE_CW));
    }

    @Test
    void everyValidCompareOpAndCullEncodingStillFreezes() {
        for (int op = VK_COMPARE_OP_NEVER; op <= VK_COMPARE_OP_ALWAYS; op++) {
            assertEquals(op, state(op, VulkanCullState.NONE).depthCompareOp());
        }
        int[] culls = {
                VulkanCullState.NONE,
                VulkanCullState.BACK,
                VulkanCullState.FRONT,
                VulkanCullState.FRONT_AND_BACK,
                VulkanCullState.BACK | VulkanCullState.FRONT_FACE_CW,
                VulkanCullState.FRONT | VulkanCullState.FRONT_FACE_CW,
                VulkanCullState.FRONT_AND_BACK | VulkanCullState.FRONT_FACE_CW,
        };
        for (int cull : culls) {
            assertEquals(cull, state(VK_COMPARE_OP_LESS_OR_EQUAL, cull).cull());
        }
        assertEquals(VK_COMPARE_OP_ALWAYS, PassState.opaqueFullscreen().depthCompareOp());
        assertEquals(VulkanCullState.NONE, PassState.opaqueFullscreen().cull());
        assertEquals(VK_COMPARE_OP_ALWAYS, PassState.alphaBlendFullscreen().depthCompareOp());
        assertEquals(VulkanCullState.NONE, PassState.alphaBlendFullscreen().cull());
    }
}
