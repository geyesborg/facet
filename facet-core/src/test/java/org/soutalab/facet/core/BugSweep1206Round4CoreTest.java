package org.soutalab.facet.core;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.cem.CemSmoother;
import org.soutalab.facet.core.mcpatcher.Colormap;
import org.soutalab.facet.core.mcpatcher.McPatcherProperties;
import org.soutalab.facet.core.mcpatcher.SkyEvaluator;
import org.soutalab.facet.core.mcpatcher.SkyLayer;
import org.soutalab.facet.core.mcpatcher.SkySmoothState;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BugSweep1206Round4CoreTest {

    @Test
    void cemSmootherDoesNotPoisonStateOnNaNInputs() {
        CemSmoother smoother = new CemSmoother();
        assertEquals(1.0f, smoother.smooth(1, 1.0f, 1.0f, 1.0f, 10.0));
        // NaN target / timestamp must preserve existing state
        assertEquals(1.0f, smoother.smooth(1, Float.NaN, 1.0f, 1.0f, 11.0));
        assertEquals(1.0f, smoother.smooth(1, 2.0f, 1.0f, 1.0f, Double.NaN));
        // NaN fadeSec must snap cleanly instead of producing NaN
        assertEquals(3.0f, smoother.smooth(1, 3.0f, Float.NaN, 1.0f, 12.0));
        assertTrue(Float.isFinite(smoother.smooth(1, 2.0f, 1.0f, Float.NaN, 13.0)));
    }

    @Test
    void skySmoothStateDoesNotPoisonStateOnNaNInputs() {
        SkySmoothState state = new SkySmoothState();
        assertEquals(0.5f, state.update(0.5f, 1.0f, 10.0));
        assertEquals(0.5f, state.update(Float.NaN, 1.0f, 11.0));
        assertEquals(0.5f, state.update(1.0f, 1.0f, Double.NaN));
        assertEquals(1.0f, state.update(1.0f, Float.NaN, 12.0));
        assertTrue(Float.isFinite(state.currentValue()));
    }

    @Test
    void skyEvaluatorClamp01RejectsNaNWeather() {
        SkyLayer layer = SkyLayer.parse(
                McPatcherProperties.parse("fade=false\n"),
                "assets/minecraft/mcpatcher/sky/world0/sky1.properties",
                SkyLayer.Profile.MCPATCHER).layer();
        float w = SkyEvaluator.weatherWeight(layer, Float.NaN, Float.NaN);
        assertTrue(Float.isFinite(w) && w >= 0.0f && w <= 1.0f);
    }

    @Test
    void colormapHandlesNaNClimateWithoutCrashing() {
        Colormap map = new Colormap(new int[]{0x112233, 0x445566, 0x778899, 0xAABBCC}, 2, 2);
        int rgb = map.colorAt(Double.NaN, Double.NaN);
        assertEquals(0xAABBCC, rgb);
    }
}
