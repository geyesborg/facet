package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.lwjgl.vulkan.VK10.VK_CULL_MODE_NONE;

/**
 * The three {@link VulkanCullState} decoders must agree on every slot value, not only the ones
 * {@code encode} produces: {@code culls} answers from the mode bits {@code vkCullMode} and
 * {@code describe} read, so the winding bit alone - which selects {@code VK_CULL_MODE_NONE} and
 * describes as {@code "off"} - does not read as culling.
 */
class VulkanCullStateCullsContractTest {

    @Test
    void theWindingBitAloneDoesNotCull() {
        int windingOnly = VulkanCullState.FRONT_FACE_CW;
        assertEquals(VK_CULL_MODE_NONE, VulkanCullState.vkCullMode(windingOnly));
        assertEquals("off", VulkanCullState.describe(windingOnly));
        assertFalse(VulkanCullState.culls(windingOnly),
                "a state selecting no cull mode and describing as off must not read as culling");
    }

    @Test
    void cullsAgreesWithTheSelectedModeForEverySlotValue() {
        for (int state = -16; state <= 32; state++) {
            assertEquals(VulkanCullState.vkCullMode(state) != VK_CULL_MODE_NONE,
                    VulkanCullState.culls(state),
                    "state " + state + ": culls and vkCullMode must not disagree");
            assertEquals("off".equals(VulkanCullState.describe(state)),
                    !VulkanCullState.culls(state),
                    "state " + state + ": culls and describe must not disagree");
        }
    }

    @Test
    void everyEncodedStateKeepsItsAnswer() {
        assertFalse(VulkanCullState.culls(
                VulkanCullState.encode(false, VulkanCullState.GL_FRONT_AND_BACK, VulkanCullState.GL_CW)));
        for (int face : new int[] {VulkanCullState.GL_FRONT, VulkanCullState.GL_BACK,
                VulkanCullState.GL_FRONT_AND_BACK}) {
            for (int winding : new int[] {VulkanCullState.GL_CCW, VulkanCullState.GL_CW}) {
                assertTrue(VulkanCullState.culls(VulkanCullState.encode(true, face, winding)),
                        "an enabled cull still culls, face 0x" + Integer.toHexString(face));
            }
        }
    }
}
