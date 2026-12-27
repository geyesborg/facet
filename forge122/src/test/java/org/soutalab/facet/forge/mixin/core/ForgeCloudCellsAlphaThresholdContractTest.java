package org.soutalab.facet.forge.mixin.core;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The cloud-cell mask keeps exactly the texels Forge's cloud alpha test keeps. Forge draws cloud
 * vertices at alpha 0.8 and runs {@code GL_ALPHA_TEST} with {@code GL_GREATER} 0.1, so a texel of
 * 8-bit alpha {@code a} survives when {@code (a / 255f) * 0.8f > 0.1f}: alpha 32 passes
 * ({@code 32 / 255f * 0.8f = 0.100392}) and alpha 31 fails ({@code 0.097255}). The mask predicate
 * compared with {@code >} against the constant 32 and dropped the first kept alpha. Drives the
 * pure helper by reflection because a mixin's {@code @Unique} methods must be private (the mixin
 * visibility contract).
 */
class ForgeCloudCellsAlphaThresholdContractTest {

    private static boolean texelPresent(int alpha) throws Exception {
        Method method = ForgeCloudCellsMixin.class.getDeclaredMethod("facet$texelPresent", int.class);
        method.setAccessible(true);
        return (Boolean) method.invoke(null, alpha);
    }

    @Test
    void thresholdBoundaryIsInclusiveAt32() throws Exception {
        assertFalse(texelPresent(31), "31/255*0.8 = 0.0973 is below Forge's 0.1 alpha test");
        assertTrue(texelPresent(32), "32/255*0.8 = 0.1004 passes Forge's 0.1 alpha test");
        assertTrue(texelPresent(33));
    }

    @Test
    void predicateMatchesForgeAlphaTestFormulaForEveryAlpha() throws Exception {
        for (int alpha = 0; alpha <= 255; alpha++) {
            boolean expected = (alpha / 255f) * 0.8f > 0.1f;
            assertEquals(expected, texelPresent(alpha),
                    "mask predicate disagrees with Forge's alpha test at alpha=" + alpha);
        }
    }
}
