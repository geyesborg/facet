package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.vulkan.VK10;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * #1822: Lane2 mapped GL_CONSTANT_COLOR/ALPHA onto the Vulkan constant blend
 * factors but never issued the colour - no immediate pipeline declared
 * VK_DYNAMIC_STATE_BLEND_CONSTANTS, the group capture carried no colour, and
 * glBlendColor's value lived only in the GLSM/Lane3 tracker, so such a batch
 * blended against the calloc (0,0,0,0). These cases pin the seats the fix
 * stands on: the raster ledger the capture reads, the factor predicate the
 * merge split gates on, and the batch-state equivalence the segment/offload
 * issuers key on.
 */
class Lane2BlendConstantsContractTest {

    @AfterEach
    void restoreBlendColour() {
        NativeRasterState.current().blendColor(0.0f, 0.0f, 0.0f, 0.0f);
    }

    @Test
    void ledgerStartsAtGlInitialAndTracksWrites() {
        NativeRasterState raster = NativeRasterState.current();
        raster.blendColor(0.0f, 0.0f, 0.0f, 0.0f);
        assertEquals(0.0f, raster.blendColorR());
        assertEquals(0.0f, raster.blendColorA());

        long version = raster.version();
        raster.blendColor(0.25f, 0.5f, 0.75f, 1.0f);
        assertEquals(0.25f, raster.blendColorR());
        assertEquals(0.5f, raster.blendColorG());
        assertEquals(0.75f, raster.blendColorB());
        assertEquals(1.0f, raster.blendColorA());
        assertTrue(raster.version() > version, "a moved colour bumps the capture version");

        long settled = raster.version();
        raster.blendColor(0.25f, 0.5f, 0.75f, 1.0f);
        assertEquals(settled, raster.version(), "an unchanged colour is not a state change");
    }

    @Test
    void rawGlBlendColorDoorReachesTheLedger() {
        NativeRasterState.glBlendColor(0.1f, 0.2f, 0.3f, 0.4f);
        NativeRasterState raster = NativeRasterState.current();
        assertEquals(0.1f, raster.blendColorR());
        assertEquals(0.2f, raster.blendColorG());
        assertEquals(0.3f, raster.blendColorB());
        assertEquals(0.4f, raster.blendColorA());
        NativeRasterState.glBlendColor(0.0f, 0.0f, 0.0f, 0.0f);
    }

    @Test
    void onlyConstantFactorsReadTheColour() {
        assertTrue(Lane2ImmediateRecorder.facet$blendFactorUsesConstant(
                VK10.VK_BLEND_FACTOR_CONSTANT_COLOR));
        assertTrue(Lane2ImmediateRecorder.facet$blendFactorUsesConstant(
                VK10.VK_BLEND_FACTOR_ONE_MINUS_CONSTANT_COLOR));
        assertTrue(Lane2ImmediateRecorder.facet$blendFactorUsesConstant(
                VK10.VK_BLEND_FACTOR_CONSTANT_ALPHA));
        assertTrue(Lane2ImmediateRecorder.facet$blendFactorUsesConstant(
                VK10.VK_BLEND_FACTOR_ONE_MINUS_CONSTANT_ALPHA));
        assertFalse(Lane2ImmediateRecorder.facet$blendFactorUsesConstant(
                VK10.VK_BLEND_FACTOR_SRC_ALPHA));
        assertFalse(Lane2ImmediateRecorder.facet$blendFactorUsesConstant(
                VK10.VK_BLEND_FACTOR_ONE_MINUS_SRC_ALPHA));
        assertFalse(Lane2ImmediateRecorder.facet$blendFactorUsesConstant(
                VK10.VK_BLEND_FACTOR_ONE));
        assertFalse(Lane2ImmediateRecorder.facet$blendFactorUsesConstant(
                VK10.VK_BLEND_FACTOR_ZERO));
    }

    @Test
    void batchStateEquivalenceDiscriminatesBlendColour() {
        ImmediateGroup a = group();
        ImmediateGroup b = group();
        assertTrue(Lane2ImmediateRecorder.facet$sameBatchState(a, b),
                "identical command state shares a batch state key");

        b.blendColorR = 0.5f;
        assertFalse(Lane2ImmediateRecorder.facet$sameBatchState(a, b),
                "a moved blend colour must not share the key bindState issues from");
        b.blendColorR = 0.0f;
        b.blendColorA = 0.5f;
        assertFalse(Lane2ImmediateRecorder.facet$sameBatchState(a, b));
    }

    private static ImmediateGroup group() {
        // Blend on, blending against the constant colour: the colour is live
        // command state for this group, so the equivalence must discriminate it.
        // (The gated-off cases live in SameBatchStateNormalizationContractTest.)
        int[] state = new int[16];
        state[0] = 1;
        state[1] = VK10.VK_BLEND_FACTOR_CONSTANT_COLOR;
        state[2] = VK10.VK_BLEND_FACTOR_ONE_MINUS_SRC_ALPHA;
        state[9] = VK10.VK_BLEND_FACTOR_ONE;
        state[10] = VK10.VK_BLEND_FACTOR_ONE_MINUS_SRC_ALPHA;
        return ImmediateGroup.obtain(null, new float[16], new float[16],
                VulkanImmediateFormats.POSITION_COLOR, 0, 0L, state, 0L);
    }
}
