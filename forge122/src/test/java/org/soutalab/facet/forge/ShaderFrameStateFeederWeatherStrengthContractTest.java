package org.soutalab.facet.forge;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Weather strength supply: the feeder stored the world's rain/thunder
 * strengths raw, so a modded provider past vanilla's [0, 1] cap (or a NaN)
 * fed the packs out-of-range {@code rainStrength} / {@code thunderStrength}
 * values, negative clear-sky weights and a wetness target past full. The
 * Custom Sky evaluator already clamps its own read; the uniform seat now
 * clamps the same way.
 */
class ShaderFrameStateFeederWeatherStrengthContractTest {

    @Test
    void strengthsClampToThePackRange() {
        assertEquals(1.0f, ShaderFrameStateFeeder.clampWeatherStrength(2.0f), 1e-6f);
        assertEquals(1.0f, ShaderFrameStateFeeder.clampWeatherStrength(Float.POSITIVE_INFINITY), 1e-6f);
        assertEquals(0.0f, ShaderFrameStateFeeder.clampWeatherStrength(-0.5f), 1e-6f);
        assertEquals(0.0f, ShaderFrameStateFeeder.clampWeatherStrength(Float.NaN), 1e-6f);
    }

    @Test
    void ordinaryStrengthsLandAsGiven() {
        assertEquals(0.0f, ShaderFrameStateFeeder.clampWeatherStrength(0.0f), 1e-6f);
        assertEquals(0.3f, ShaderFrameStateFeeder.clampWeatherStrength(0.3f), 1e-6f);
        assertEquals(1.0f, ShaderFrameStateFeeder.clampWeatherStrength(1.0f), 1e-6f);
    }
}
