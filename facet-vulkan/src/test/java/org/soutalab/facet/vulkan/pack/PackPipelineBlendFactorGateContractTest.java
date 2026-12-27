package org.soutalab.facet.vulkan.pack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.lwjgl.vulkan.VK10.VK_BLEND_FACTOR_ONE;
import static org.lwjgl.vulkan.VK10.VK_BLEND_FACTOR_ONE_MINUS_SRC1_ALPHA;
import static org.lwjgl.vulkan.VK10.VK_BLEND_FACTOR_ONE_MINUS_SRC1_COLOR;
import static org.lwjgl.vulkan.VK10.VK_BLEND_FACTOR_ONE_MINUS_SRC_ALPHA;
import static org.lwjgl.vulkan.VK10.VK_BLEND_FACTOR_SRC1_ALPHA;
import static org.lwjgl.vulkan.VK10.VK_BLEND_FACTOR_SRC1_COLOR;
import static org.lwjgl.vulkan.VK10.VK_BLEND_FACTOR_SRC_ALPHA;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.shader.BlendFactor;

/**
 * Contract for the pack pipeline blend-factor gate: Vulkan SRC1 factors are only legal
 * in a pipeline when the device enabled dualSrcBlend, so the pack factory degrades them
 * to ONE on a device without the feature and keeps the classic factors unchanged.
 */
class PackPipelineBlendFactorGateContractTest {

    private static final BlendFactor[] DUAL_SOURCE = {
            BlendFactor.SRC1_COLOR,
            BlendFactor.ONE_MINUS_SRC1_COLOR,
            BlendFactor.SRC1_ALPHA,
            BlendFactor.ONE_MINUS_SRC1_ALPHA,
    };

    @Test
    void dualSourceFactorsPassThroughWhenEnabled() {
        assertEquals(VK_BLEND_FACTOR_SRC1_COLOR, PackPipelineFactory.blendFactor(BlendFactor.SRC1_COLOR, true));
        assertEquals(VK_BLEND_FACTOR_ONE_MINUS_SRC1_COLOR,
                PackPipelineFactory.blendFactor(BlendFactor.ONE_MINUS_SRC1_COLOR, true));
        assertEquals(VK_BLEND_FACTOR_SRC1_ALPHA, PackPipelineFactory.blendFactor(BlendFactor.SRC1_ALPHA, true));
        assertEquals(VK_BLEND_FACTOR_ONE_MINUS_SRC1_ALPHA,
                PackPipelineFactory.blendFactor(BlendFactor.ONE_MINUS_SRC1_ALPHA, true));
    }

    @Test
    void dualSourceFactorsDegradeToOnesWithoutFeature() {
        for (BlendFactor factor : DUAL_SOURCE) {
            assertEquals(VK_BLEND_FACTOR_ONE, PackPipelineFactory.blendFactor(factor, false));
        }
    }

    @Test
    void classicFactorsIgnoreTheGate() {
        assertEquals(VK_BLEND_FACTOR_SRC_ALPHA,
                PackPipelineFactory.blendFactor(BlendFactor.SRC_ALPHA, false));
        assertEquals(VK_BLEND_FACTOR_ONE_MINUS_SRC_ALPHA,
                PackPipelineFactory.blendFactor(BlendFactor.ONE_MINUS_SRC_ALPHA, false));
    }
}
