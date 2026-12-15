package org.soutalab.facet.forge.light;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.DynamicLightService;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Issue #1752, group 1 (reach): the gather follows the render distance up to the light
 * grid's coverage, keeps up to {@link DynamicLightService#MAX_LIGHTS} sources, and fades a
 * source's level out at the gather edge instead of switching it on at full level.
 */
class DynamicLightReachContractTest {

    @Test
    void reachFollowsRenderDistanceClampedToTheGrid() {
        assertEquals(DynamicLightService.GATHER_RADIUS,
                DynamicLightService.gatherRadiusForRenderDistance(2),
                "a short render distance keeps the historical minimum reach");
        assertEquals(64.0D, DynamicLightService.gatherRadiusForRenderDistance(4));
        assertEquals(DynamicLightService.MAX_GATHER_RADIUS,
                DynamicLightService.gatherRadiusForRenderDistance(12),
                "a long render distance is capped at the grid's 128-block half extent");
        assertEquals(DynamicLightService.MAX_GATHER_RADIUS,
                DynamicLightService.gatherRadiusForRenderDistance(32));
    }

    @Test
    void theGridCapMatchesLightGridBuilder() {
        assertEquals(org.soutalab.facet.vulkan.terrain.lane1.LightGridBuilder.MAX_LIGHTS,
                DynamicLightService.MAX_LIGHTS,
                "the gather cap and the grid cap are the same number");
    }

    @Test
    void verticalReachIsCappedAtTheGridHeight() {
        assertTrue(DynamicLightService.withinGatherRange(0.0, 64.0, 0.0, 128.0));
        assertFalse(DynamicLightService.withinGatherRange(0.0, 65.0, 0.0, 128.0));
        assertTrue(DynamicLightService.withinGatherRange(0.0, 32.0, 0.0, 32.0),
                "a short reach shrinks the vertical extent with it");
        assertFalse(DynamicLightService.withinGatherRange(0.0, 33.0, 0.0, 32.0));
    }

    @Test
    void sixtyFourSourcesAreKept() {
        DynamicLightAccumulator accumulator = new DynamicLightAccumulator();
        accumulator.begin(0.0, 0.0, 0.0, 128.0);
        for (int i = 0; i < 70; i++) {
            accumulator.offer(1.0 + i * 0.1, 0.0, 0.0, 15.0f);
        }
        assertEquals(DynamicLightService.MAX_LIGHTS, accumulator.count());
        assertEquals(64, DynamicLightService.MAX_LIGHTS);
    }

    @Test
    void levelsFadeOutAtTheGatherEdge() {
        DynamicLightAccumulator accumulator = new DynamicLightAccumulator();
        accumulator.begin(0.0, 0.0, 0.0, 128.0);
        accumulator.offer(0.0, 0.0, 0.0, 15.0f);
        // 8 blocks inside the edge: half-way through the 16-block fade band.
        accumulator.offer(120.0, 0.0, 0.0, 15.0f);
        float[] out = new float[DynamicLightService.MAX_LIGHTS * 4];
        int written = accumulator.finish(out);
        assertEquals(2, written);
        assertEquals(15.0f, out[3], 1.0E-6f, "a source at the camera keeps its full level");
        assertEquals(7.5f, out[7], 1.0E-6f, "a source in the fade band is scaled by it");
    }

    @Test
    void aSourceExactlyOnTheEdgeHasFadedToNothing() {
        DynamicLightAccumulator accumulator = new DynamicLightAccumulator();
        accumulator.begin(0.0, 0.0, 0.0, 128.0);
        accumulator.offer(128.0, 0.0, 0.0, 15.0f);
        assertEquals(1, accumulator.count(), "the boundary source is selected");
        float[] out = new float[DynamicLightService.MAX_LIGHTS * 4];
        assertEquals(0, accumulator.finish(out), "but it contributes nothing at the edge");
    }
}
