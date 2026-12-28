package org.soutalab.facet.vulkan.terrain.lane1;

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
 * Contract for the lane 1 terrain blend-factor gate: Vulkan SRC1 factors are only legal
 * in a pipeline when the device enabled dualSrcBlend, so the terrain frontend degrades
 * them to ONE on a device without the feature and keeps classic factors unchanged.
 */
class Lane1TerrainBlendFactorGateContractTest {

    private static final BlendFactor[] DUAL_SOURCE = {
            BlendFactor.SRC1_COLOR,
            BlendFactor.ONE_MINUS_SRC1_COLOR,
            BlendFactor.SRC1_ALPHA,
            BlendFactor.ONE_MINUS_SRC1_ALPHA,
    };

    @Test
    void dualSourceFactorsPassThroughWhenEnabled() {
        assertEquals(VK_BLEND_FACTOR_SRC1_COLOR,
                Lane1TerrainFrontend.blendFactor(BlendFactor.SRC1_COLOR, true));
        assertEquals(VK_BLEND_FACTOR_ONE_MINUS_SRC1_COLOR,
                Lane1TerrainFrontend.blendFactor(BlendFactor.ONE_MINUS_SRC1_COLOR, true));
        assertEquals(VK_BLEND_FACTOR_SRC1_ALPHA,
                Lane1TerrainFrontend.blendFactor(BlendFactor.SRC1_ALPHA, true));
        assertEquals(VK_BLEND_FACTOR_ONE_MINUS_SRC1_ALPHA,
                Lane1TerrainFrontend.blendFactor(BlendFactor.ONE_MINUS_SRC1_ALPHA, true));
    }

    @Test
    void dualSourceFactorsDegradeToOnesWithoutFeature() {
        for (BlendFactor factor : DUAL_SOURCE) {
            assertEquals(VK_BLEND_FACTOR_ONE, Lane1TerrainFrontend.blendFactor(factor, false));
        }
    }

    @Test
    void classicFactorsIgnoreTheGate() {
        assertEquals(VK_BLEND_FACTOR_SRC_ALPHA,
                Lane1TerrainFrontend.blendFactor(BlendFactor.SRC_ALPHA, false));
        assertEquals(VK_BLEND_FACTOR_ONE_MINUS_SRC_ALPHA,
                Lane1TerrainFrontend.blendFactor(BlendFactor.ONE_MINUS_SRC_ALPHA, false));
    }
}
