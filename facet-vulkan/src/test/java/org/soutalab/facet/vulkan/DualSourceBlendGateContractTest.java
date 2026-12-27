package org.soutalab.facet.vulkan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.lwjgl.vulkan.VK10.VK_BLEND_FACTOR_ONE;
import static org.lwjgl.vulkan.VK10.VK_BLEND_FACTOR_ONE_MINUS_SRC1_ALPHA;
import static org.lwjgl.vulkan.VK10.VK_BLEND_FACTOR_ONE_MINUS_SRC1_COLOR;
import static org.lwjgl.vulkan.VK10.VK_BLEND_FACTOR_ONE_MINUS_SRC_ALPHA;
import static org.lwjgl.vulkan.VK10.VK_BLEND_FACTOR_SRC1_ALPHA;
import static org.lwjgl.vulkan.VK10.VK_BLEND_FACTOR_SRC1_COLOR;
import static org.lwjgl.vulkan.VK10.VK_BLEND_FACTOR_SRC_ALPHA;

import org.junit.jupiter.api.Test;

/**
 * Contract for SRC1 pipeline blend factors: Vulkan only permits them in a pipeline
 * when the device was created with {@code dualSrcBlend}, so the sink must degrade
 * them to ONE on a device without that feature and pass them through where enabled.
 */
class DualSourceBlendGateContractTest {

    private static final int[] DUAL_SOURCE_FACTORS = {
            VK_BLEND_FACTOR_SRC1_COLOR,
            VK_BLEND_FACTOR_ONE_MINUS_SRC1_COLOR,
            VK_BLEND_FACTOR_SRC1_ALPHA,
            VK_BLEND_FACTOR_ONE_MINUS_SRC1_ALPHA,
    };

    @Test
    void dualSourceFactorsPassThroughWhenFeatureIsEnabled() {
        for (int factor : DUAL_SOURCE_FACTORS) {
            assertEquals(factor, VulkanDirectGlSink.blendFactorForDevice(factor, true));
        }
    }

    @Test
    void dualSourceFactorsDegradeToOnesWithoutTheFeature() {
        for (int factor : DUAL_SOURCE_FACTORS) {
            assertEquals(VK_BLEND_FACTOR_ONE, VulkanDirectGlSink.blendFactorForDevice(factor, false));
        }
    }

    @Test
    void classicFactorsAreUnaffectedByTheFeatureGate() {
        assertEquals(VK_BLEND_FACTOR_SRC_ALPHA,
                VulkanDirectGlSink.blendFactorForDevice(VK_BLEND_FACTOR_SRC_ALPHA, false));
        assertEquals(VK_BLEND_FACTOR_ONE_MINUS_SRC_ALPHA,
                VulkanDirectGlSink.blendFactorForDevice(VK_BLEND_FACTOR_ONE_MINUS_SRC_ALPHA, false));
    }
}
