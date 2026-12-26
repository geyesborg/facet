package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.NativePassRegistry.PassState;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.lwjgl.vulkan.VK10.VK_COMPARE_OP_ALWAYS;

/**
 * {@link PassState} froze its push-constant byte count with only a sign
 * check: the count reaches {@code VkPushConstantRange.size} raw in
 * {@code FullscreenPassPipeline}, where Vulkan requires the size to be a
 * multiple of 4, so a count like 6 only failed (or was undefined) at
 * pipeline-layout creation instead of where the state is frozen.
 */
class NativePassPushBytesContractTest {

    private static PassState state(int pushBytes) {
        return new PassState(VulkanColorBlendState.legacy(), false, false,
                VK_COMPARE_OP_ALWAYS, VulkanCullState.NONE, pushBytes);
    }

    @Test
    void pushBytesNotAMultipleOfFourIsRefused() {
        for (int pushBytes : new int[] {1, 2, 3, 5, 6, 7, 127, 129, 255}) {
            assertThrows(IllegalArgumentException.class, () -> state(pushBytes),
                    "pushBytes " + pushBytes);
        }
    }

    @Test
    void negativePushBytesIsStillRefused() {
        assertThrows(IllegalArgumentException.class, () -> state(-4));
    }

    @Test
    void alignedPushBytesFreezeUnchanged() {
        for (int pushBytes : new int[] {0, 4, 16, 128, 256}) {
            assertEquals(pushBytes, state(pushBytes).pushBytes());
        }
        assertEquals(0, PassState.opaqueFullscreen().pushBytes());
        assertEquals(0, PassState.alphaBlendFullscreen().pushBytes());
    }
}
