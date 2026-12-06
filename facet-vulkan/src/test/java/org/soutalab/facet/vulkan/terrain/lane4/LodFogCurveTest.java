package org.soutalab.facet.vulkan.terrain.lane4;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * q-facet-v040-0292: the LOD fog terminal point and attenuation must track the
 * LOD view distance for both the vanilla and pack fog curves, so the horizon
 * blends without a seam.
 */
class LodFogCurveTest {

    @Test
    void linearCurveStretchesProportionallyToLodFar() {
        // Vanilla RD12-style curve: start 144, end 192; LOD reaches 512.
        LodFogCurve.Effective eff = LodFogCurve.extend(1, 144.0f, 192.0f, 0.0f, 512.0f);
        assertEquals(1, eff.mode());
        assertEquals(512.0f, eff.end(), 0.001f);
        // Ratio preserved: start/end stays 0.75.
        assertEquals(384.0f, eff.start(), 0.001f);
    }

    @Test
    void linearCurveNeverShrinksBelowSourceEnd() {
        LodFogCurve.Effective eff = LodFogCurve.extend(1, 400.0f, 800.0f, 0.0f, 512.0f);
        assertEquals(800.0f, eff.end(), 0.001f);
        assertEquals(400.0f, eff.start(), 0.001f);
    }

    @Test
    void degenerateLinearCurveFallsBackToOuterHalfBlend() {
        LodFogCurve.Effective eff = LodFogCurve.extend(1, 100.0f, 100.0f, 0.0f, 512.0f);
        assertEquals(512.0f, eff.end(), 0.001f);
        assertTrue(eff.start() < eff.end());
    }

    @Test
    void expDensityRescalesSoWallSitsAtLodFar() {
        float density = 0.01f; // source wall (visibility e^-3) at 300 blocks
        LodFogCurve.Effective eff = LodFogCurve.extend(2, 0.0f, 0.0f, density, 1200.0f);
        assertEquals(2, eff.mode());
        double visibilityAtFar = Math.exp(-eff.density() * 1200.0);
        assertEquals(Math.exp(-3.0), visibilityAtFar, 0.002);
    }

    @Test
    void expDensityUntouchedWhenWallAlreadyBeyondLodFar() {
        LodFogCurve.Effective eff = LodFogCurve.extend(2, 0.0f, 0.0f, 0.001f, 1200.0f);
        assertEquals(0.001f, eff.density(), 0.0000001f);
    }

    @Test
    void exp2DensityRescalesSoWallSitsAtLodFar() {
        float density = 0.005f; // source wall at sqrt(3)/0.005 ~= 346 blocks
        LodFogCurve.Effective eff = LodFogCurve.extend(3, 0.0f, 0.0f, density, 1024.0f);
        assertEquals(3, eff.mode());
        double d = eff.density() * 1024.0;
        assertEquals(Math.exp(-3.0), Math.exp(-(d * d)), 0.002);
    }

    @Test
    void noFogSynthesizesLinearHorizonBlend() {
        LodFogCurve.Effective eff = LodFogCurve.extend(0, 0.0f, 0.0f, 0.0f, 512.0f);
        assertEquals(1, eff.mode());
        assertEquals(512.0f, eff.end(), 0.001f);
        assertTrue(eff.start() > 0.0f && eff.start() < eff.end());
    }

    @Test
    void invalidLodFarLeavesCurveUnchanged() {
        LodFogCurve.Effective eff = LodFogCurve.extend(1, 10.0f, 20.0f, 0.0f, 0.0f);
        assertEquals(20.0f, eff.end(), 0.001f);
        assertEquals(10.0f, eff.start(), 0.001f);
    }
}
