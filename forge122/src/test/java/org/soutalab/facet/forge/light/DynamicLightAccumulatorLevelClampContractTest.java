package org.soutalab.facet.forge.light;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/**
 * Dynamic-light accumulator level contract: levels live on vanilla's 0..15
 * scale, the clamp policy overrides and stackLight already apply. An
 * offered level past the scale must finish at 15, not light terrain far
 * past a level-15 source's reach.
 */
final class DynamicLightAccumulatorLevelClampContractTest {

    @Test
    void levelPastTheScaleClampsToFifteen() {
        DynamicLightAccumulator accumulator = new DynamicLightAccumulator();
        accumulator.begin(0.0D, 0.0D, 0.0D);
        accumulator.offer(1.0D, 0.0D, 0.0D, 100.0F);
        float[] out = new float[4];
        assertEquals(1, accumulator.finish(out));
        assertEquals(15.0F, out[3], 0.0F,
                "an offered level of 100 finishes at the scale's 15");
    }

    @Test
    void inScaleLevelFinishesVerbatim() {
        DynamicLightAccumulator accumulator = new DynamicLightAccumulator();
        accumulator.begin(0.0D, 0.0D, 0.0D);
        accumulator.offer(1.0D, 0.0D, 0.0D, 14.0F);
        float[] out = new float[4];
        assertEquals(1, accumulator.finish(out));
        assertEquals(14.0F, out[3], 0.0F);
    }
}
