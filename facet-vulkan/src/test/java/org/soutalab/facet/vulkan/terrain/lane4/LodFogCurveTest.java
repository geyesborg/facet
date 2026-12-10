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
    void shortRangeLinearCurveIsMediumFogAndNeverStretches() {
        // Linear form of the item 28 seat D1 medium-fog exclusion: an effect
        // curve ending inside the near scene (here 0..5) must pass through
        // verbatim, not stretch to the LOD far edge and erase the effect.
        LodFogCurve.Effective eff = LodFogCurve.extend(1, 0.0f, 5.0f, 0.0f, 2048.0f);
        assertEquals(1, eff.mode());
        assertEquals(0.0f, eff.start(), 0.001f);
        assertEquals(5.0f, eff.end(), 0.001f);
        // Boundary: the shortest vanilla horizon curve (RD2 far plane, end
        // 32) is horizon fog and still stretches.
        LodFogCurve.Effective horizon = LodFogCurve.extend(1, 24.0f, 32.0f, 0.0f, 2048.0f);
        assertEquals(2048.0f, horizon.end(), 0.001f);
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
    void mediumExpFogIsNotStretchedToLodFar() {
        // Item 28 seat D1 (q-facet-v040-1121): underwater EXP density 0.1 has
        // its wall at 30 blocks. Stretching it to a 128-chunk LOD far edge
        // thinned it to 0.00146 and erased the underwater fog.
        LodFogCurve.Effective eff = LodFogCurve.extend(2, 0.0f, 0.0f, 0.1f, 2048.0f);
        assertEquals(2, eff.mode());
        assertEquals(0.1f, eff.density(), 0.0000001f);
    }

    @Test
    void mediumExp2FogIsNotStretchedToLodFar() {
        // EXP2 density 0.05: wall at sqrt(3)/0.05 ~= 35 blocks, medium fog.
        LodFogCurve.Effective eff = LodFogCurve.extend(3, 0.0f, 0.0f, 0.05f, 2048.0f);
        assertEquals(3, eff.mode());
        assertEquals(0.05f, eff.density(), 0.0000001f);
    }

    @Test
    void expWallAtMediumBoundaryStillStretches() {
        // Wall exactly at the 256-block medium/horizon boundary is horizon
        // fog and keeps the stretch (density 3/256 -> 3/2048).
        float density = (float) (3.0 / 256.0);
        LodFogCurve.Effective eff = LodFogCurve.extend(2, 0.0f, 0.0f, density, 2048.0f);
        assertEquals((float) (3.0 / 2048.0), eff.density(), 0.0000001f);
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
