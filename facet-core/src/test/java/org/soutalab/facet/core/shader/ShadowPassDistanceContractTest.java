package org.soutalab.facet.core.shader;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.util.List;

/**
 * Issue #442: the shadow distance multipliers' plan contract. The pass carries
 * the raw retained values; the cull distances are resolved against the frame's
 * base shadow distance at the consumption seats, and the undeclared state of
 * each multiplier resolves to NO gating - for {@code shadowDistanceRenderMul}
 * that is the -1 sentinel (not a declared 1.0, which culls at exactly the base
 * distance), and for {@code entityShadowDistanceMul} it is the neutral 1.0.
 */
class ShadowPassDistanceContractTest {

    private static PackExecutionPlan.OrderedPass.ShadowPass pass(
            float distanceRenderMul, boolean explicit, float entityShadowDistanceMul) {
        return new PackExecutionPlan.OrderedPass.ShadowPass("shadow",
                List.of(TerrainPassKind.SHADOW_SOLID), List.of(), List.of("shadowtex0"),
                PackExecutionPlan.BarrierSpec.NONE, true, true,
                distanceRenderMul, explicit, entityShadowDistanceMul);
    }

    @Test
    void declaredMultipliersScaleTheBaseDistance() {
        var pass = pass(0.5f, true, 0.25f);
        assertEquals(0.5f, pass.distanceRenderMul());
        assertTrue(pass.distanceRenderMulExplicit());
        assertEquals(0.25f, pass.entityShadowDistanceMul());
        // (a) the declared values reach the distance computation unchanged.
        assertEquals(80.0f, pass.terrainCullDistance(160.0f));
        assertEquals(40.0f, pass.entityCullDistance(160.0f));
        assertEquals(100.0f, pass.terrainCullDistance(200.0f));
        assertEquals(50.0f, pass.entityCullDistance(200.0f));
    }

    @Test
    void undeclaredMultipliersGateNothing() {
        // (b) the pre-directive shape: sentinel + not explicit + neutral entity
        // multiplier, and both resolutions stay off at any base distance.
        var pass = new PackExecutionPlan.OrderedPass.ShadowPass("shadow",
                List.of(TerrainPassKind.SHADOW_SOLID), List.of(), List.of("shadowtex0"),
                PackExecutionPlan.BarrierSpec.NONE);
        assertEquals(-1.0f, pass.distanceRenderMul());
        assertFalse(pass.distanceRenderMulExplicit());
        assertEquals(1.0f, pass.entityShadowDistanceMul());
        assertEquals(-1.0f, pass.terrainCullDistance(160.0f));
        assertEquals(-1.0f, pass.entityCullDistance(160.0f));
    }

    @Test
    void declaredOneIsNotTheUndeclaredState() {
        // A pack declaring shadowDistanceRenderMul = 1.0 turns distance culling
        // ON at exactly the base distance; only the undeclared sentinel is off.
        var pass = pass(1.0f, true, 1.0f);
        assertEquals(160.0f, pass.terrainCullDistance(160.0f));
        // The entity multiplier at its neutral 1.0 stays off either way.
        assertEquals(-1.0f, pass.entityCullDistance(160.0f));
    }

    @Test
    void declaredZeroKeepsTheTerrainGateOff() {
        // The directives' own rule: a nonzero value enables distance culling.
        var pass = pass(0.0f, true, 1.0f);
        assertEquals(-1.0f, pass.terrainCullDistance(160.0f));
    }

    @Test
    void theTwoGatesResolveIndependently() {
        // (c) the entity gate follows only the entity multiplier; the terrain
        // gate follows only its own - neither inherits the other's state.
        var entityOnly = pass(-1.0f, false, 0.5f);
        assertEquals(-1.0f, entityOnly.terrainCullDistance(160.0f));
        assertEquals(80.0f, entityOnly.entityCullDistance(160.0f));

        var terrainOnly = pass(0.5f, true, 1.0f);
        assertEquals(80.0f, terrainOnly.terrainCullDistance(160.0f));
        assertEquals(-1.0f, terrainOnly.entityCullDistance(160.0f));

        var widened = pass(0.5f, true, 2.0f);
        assertEquals(320.0f, widened.entityCullDistance(160.0f));
    }

    @Test
    void invalidEntityMultiplierResolvesToGateOff() {
        // Issue #3074: a negative or non-finite entity multiplier has no
        // meaning (neutral 1.0 is off, 0 is cull-all), so it must resolve to
        // the -1 gate-off sentinel like the terrain sibling, never to a
        // scaled negative or NaN/Infinity cull distance.
        for (float invalid : new float[]{-0.5f, -1.0f, Float.NaN,
                Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY}) {
            assertEquals(-1.0f, pass(-1.0f, false, invalid).entityCullDistance(160.0f),
                    "entityShadowDistanceMul=" + invalid);
        }
        // The valid edge states are unchanged: 0 culls everything, a value
        // above 1 widens past the base distance.
        assertEquals(0.0f, pass(-1.0f, false, 0.0f).entityCullDistance(160.0f));
        assertEquals(320.0f, pass(-1.0f, false, 2.0f).entityCullDistance(160.0f));
    }
}
