package org.soutalab.facet.forge.light;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.DynamicLightService;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * DS-perf appends P-6 premise: the gather loop in {@code MinecraftDynamicLightService}
 * now runs the radius test before the light-level descent, mirroring the drop rule
 * {@link DynamicLightAccumulator#offer} itself applies - a source is dropped exactly
 * when its squared distance from the camera exceeds the squared gather radius, and
 * kept at the boundary. These pins hold the accumulator's rule to that shape, so the
 * pre-check and the accumulator cannot drift apart.
 */
class DynamicLightAccumulatorRadiusContractTest {

    @Test
    void offerKeepsSourcesAtAndInsideTheGatherRadiusAndDropsBeyond() {
        double radius = DynamicLightService.GATHER_RADIUS;
        DynamicLightAccumulator accumulator = new DynamicLightAccumulator();
        accumulator.begin(0.0, 0.0, 0.0);
        accumulator.offer(radius, 0.0, 0.0, 15.0f);
        assertEquals(1, accumulator.count(), "a source exactly at the radius is kept");
        accumulator.offer(radius + 1.0, 0.0, 0.0, 15.0f);
        assertEquals(1, accumulator.count(), "a source beyond the radius is dropped");
        accumulator.offer(0.0, 0.0, 0.0, 15.0f);
        assertEquals(2, accumulator.count(), "a source at the camera is kept");
    }

    @Test
    void offerRefusesNonFiniteLevels() {
        DynamicLightAccumulator accumulator = new DynamicLightAccumulator();
        accumulator.begin(0.0, 0.0, 0.0);
        accumulator.offer(0.0, 0.0, 0.0, Float.NaN);
        assertEquals(0, accumulator.count(), "a NaN level must not consume a slot");
        accumulator.offer(0.0, 0.0, 0.0, Float.POSITIVE_INFINITY);
        assertEquals(0, accumulator.count(), "an infinite level must not consume a slot");
        accumulator.offer(0.0, 0.0, 0.0, 15.0f);
        assertEquals(1, accumulator.count(), "a finite level is still kept");
        float[] out = new float[4];
        assertEquals(1, accumulator.finish(out));
        assertEquals(15.0f, out[3], 1e-6f);
    }

    @Test
    void offerMeasuresDistanceFromTheGatherCamera() {
        double radius = DynamicLightService.GATHER_RADIUS;
        DynamicLightAccumulator accumulator = new DynamicLightAccumulator();
        accumulator.begin(100.0, 64.0, -100.0);
        accumulator.offer(100.0 + radius, 64.0, -100.0, 10.0f);
        assertEquals(1, accumulator.count());
        accumulator.offer(0.0, 64.0, -100.0, 10.0f);
        assertEquals(1, accumulator.count(), "distance is camera-relative, not origin-relative");
    }
}
