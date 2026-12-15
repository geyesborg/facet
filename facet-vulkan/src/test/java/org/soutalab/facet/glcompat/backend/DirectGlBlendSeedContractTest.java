package org.soutalab.facet.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;
import org.lwjgl.vulkan.VK10;
import org.soutalab.facet.vulkan.NativeRasterState;
import org.soutalab.facet.vulkan.lane2.Lane2ImmediateState;

/**
 * The C-7 seed path's blend leg: {@code syncFromRegister} seeds this tracker's blend
 * fields from the household ledger ({@link NativeRasterState}), and the tracker's
 * translator switches on GL enum values. These tests pin the two ends together - the
 * household defaults the seed actually delivers must translate to the factors they name,
 * not to the switch's default. With the old ordinal defaults (SRC_ALPHA as 2) every seed
 * before the game's first blend call landed on VK_BLEND_FACTOR_ONE for both factors.
 */
final class DirectGlBlendSeedContractTest {

    @Test
    void householdDefaultsTranslateToTheFactorsTheyName() {
        // GL's initial ONE, ZERO (#1822).
        NativeRasterState household = new NativeRasterState();
        assertEquals(VK10.VK_BLEND_FACTOR_ONE,
                DirectGlStateTracker.blendFactor(household.blendSrcRgb()));
        assertEquals(VK10.VK_BLEND_FACTOR_ZERO,
                DirectGlStateTracker.blendFactor(household.blendDstRgb()));
        assertEquals(VK10.VK_BLEND_FACTOR_ONE,
                DirectGlStateTracker.blendFactor(household.blendSrcAlpha()));
        assertEquals(VK10.VK_BLEND_FACTOR_ZERO,
                DirectGlStateTracker.blendFactor(household.blendDstAlpha()));
    }

    /** GL's initial ONE, ZERO would also pass a translator that knew only those two. */
    @Test
    void householdFactorConstantsTranslateToTheFactorsTheyName() {
        assertEquals(VK10.VK_BLEND_FACTOR_SRC_ALPHA,
                DirectGlStateTracker.blendFactor(Lane2ImmediateState.BLEND_SRC_ALPHA));
        assertEquals(VK10.VK_BLEND_FACTOR_ONE_MINUS_SRC_ALPHA,
                DirectGlStateTracker.blendFactor(Lane2ImmediateState.BLEND_ONE_MINUS_SRC_ALPHA));
    }
}
