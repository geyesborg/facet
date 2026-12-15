package org.soutalab.facet.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/**
 * Issue #1752, group 5 (smooth entity light): the entity brightness path raises the vanilla
 * answer by the fractional dynamic level at the entity's exact position, interpolated
 * through the light brightness table, instead of flooring to a whole level the way the
 * packed combined format forces {@code raiseCombinedLight} to. The raise is a maximum: it
 * never adds and never lowers.
 */
class FacetLightCacheSmoothEntityTest {

    /** A linear stand-in table: entry i is i/15, so brightness and level share a scale. */
    private static float[] linearTable() {
        float[] table = new float[16];
        for (int i = 0; i < 16; i++) {
            table[i] = i / 15.0F;
        }
        return table;
    }

    @Test
    void fractionalContributionIsLevelMinusDistance() {
        // Level 10, 2.1 blocks away: 7.9, not the floored 7. The delta cannot be tighter
        // than float precision: the source coordinates are float32, so 2.6F is stored as
        // 2.5999999046325684 and the exact contribution is 7.900000095367432, already
        // 9.54E-8 away from 7.9 before any arithmetic happens.
        double contribution = FacetLightCache.fractionalDynamicLevel(0.5, 0.5, 0.5,
                new float[]{0.5F, 0.5F, 2.6F, 10.0F}, 1);
        assertEquals(7.9, contribution, 1.0E-6);
    }

    @Test
    void entityBrightnessInterpolatesBetweenIntegerLevels() {
        float[] table = linearTable();
        float vanilla = table[4];
        // Level 10 at 5.3 blocks: contribution 4.7, between table entries 4 and 5.
        float raised = FacetLightCache.raiseEntityBrightnessFractional(vanilla, table,
                0.0, 0.0, 0.0, new float[]{5.3F, 0.0F, 0.0F, 10.0F}, 1);
        assertEquals(4.7F / 15.0F, raised, 1.0E-6F);
    }

    @Test
    void aWeakerContributionNeverLowersTheVanillaAnswer() {
        float[] table = linearTable();
        float vanilla = table[12];
        float raised = FacetLightCache.raiseEntityBrightnessFractional(vanilla, table,
                0.0, 0.0, 0.0, new float[]{1.0F, 0.0F, 0.0F, 10.0F}, 1);
        assertEquals(vanilla, raised);
    }

    @Test
    void noSourcesLeavesTheVanillaAnswerAlone() {
        float[] table = linearTable();
        float vanilla = table[3];
        assertEquals(vanilla, FacetLightCache.raiseEntityBrightnessFractional(
                vanilla, table, 0.0, 0.0, 0.0, new float[0], 0));
    }

    @Test
    void theRaiseCapsAtFullBrightness() {
        float[] table = linearTable();
        float raised = FacetLightCache.raiseEntityBrightnessFractional(table[0], table,
                0.0, 0.0, 0.0, new float[]{0.0F, 0.0F, 0.0F, 15.0F}, 1);
        assertEquals(table[15], raised);
    }
}
