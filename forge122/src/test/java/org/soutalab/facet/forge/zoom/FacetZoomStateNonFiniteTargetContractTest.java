package org.soutalab.facet.forge.zoom;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A non-finite zoom target must not poison the state machine. The dt seat
 * already refuses to let a NaN frame time in, and {@code clampFactor} (used
 * by config load and scroll zoom) already maps a non-finite factor to the
 * default; {@code update} was the one seat still running the target through
 * the plain min/max clamp, which passes NaN straight through. Once
 * {@code currentZoom} was NaN the FOV and sensitivity answers were NaN too,
 * and smoothing could never decay back because every later clamp of NaN
 * is NaN.
 */
class FacetZoomStateNonFiniteTargetContractTest {

    @Test
    void nonFiniteTargetTakesTheDefaultInsteadOfPoisoningTheState() {
        for (float target : new float[] {
                Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY}) {
            FacetZoomState state = new FacetZoomState();
            float zoom = state.update(true, true, true, false, true, target, false, 0.016f);
            assertEquals(FacetZoomState.DEFAULT_ZOOM_FACTOR, zoom, 1e-6f,
                    "non-finite target " + target + " must take the clampFactor default");
            assertTrue(Float.isFinite(state.applyFov(70.0f, true)),
                    "FOV answer must stay finite for target " + target);
            assertTrue(Float.isFinite(state.sensitivityMultiplier()),
                    "sensitivity answer must stay finite for target " + target);
        }
    }

    @Test
    void smoothZoomRecoversAfterANonFiniteTarget() {
        FacetZoomState state = new FacetZoomState();
        state.update(true, true, true, false, true, Float.NaN, true, 0.016f);
        float zoom = state.update(true, true, true, false, true, 4.0f, true, 0.016f);
        assertTrue(Float.isFinite(zoom) && zoom >= FacetZoomState.MIN_ZOOM_FACTOR
                        && zoom <= FacetZoomState.MAX_ZOOM_FACTOR,
                "smooth zoom must stay finite and in range after a NaN target, got " + zoom);
    }

    @Test
    void finiteTargetsStillClampToTheRange() {
        FacetZoomState state = new FacetZoomState();
        assertEquals(FacetZoomState.MAX_ZOOM_FACTOR,
                state.update(true, true, true, false, true, 99.0f, false, 0.016f), 1e-6f);
        assertEquals(FacetZoomState.MIN_ZOOM_FACTOR,
                state.update(true, true, true, false, true, 0.2f, false, 0.016f), 1e-6f);
        assertEquals(4.0f,
                state.update(true, true, true, false, true, 4.0f, false, 0.016f), 1e-6f);
    }
}
