package org.soutalab.facet.core;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.frame.BakedGeometryStore;
import org.soutalab.facet.core.shader.PackExecutionPlan.BarrierSpec;
import org.soutalab.facet.core.shader.PackExecutionPlan.OrderedPass;
import org.soutalab.facet.core.shader.PackExecutionPlan.PassViewport;
import org.soutalab.facet.core.shader.PackExecutionPlan.RenderTargetSpec;
import org.soutalab.facet.core.shader.PackPlanOptimizer;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BugSweep1206CoreTest {

    private static final BarrierSpec NON_EMPTY_BARRIER = new BarrierSpec(1L, 1L, 1L, 1L);

    @Test
    void packPlanOptimizerKeepsBarrierOnMipmappedInputRawHazard() {
        OrderedPass writer = new OrderedPass.CompositePass(
                "composite", null,
                List.of(), List.of("colortex0"),
                NON_EMPTY_BARRIER, List.of(), PassViewport.FULL, null, List.of());
        OrderedPass mipReader = new OrderedPass.CompositePass(
                "composite1", null,
                List.of(), List.of("colortex1"),
                NON_EMPTY_BARRIER, List.of(), PassViewport.FULL, null, List.of("colortex0"));

        PackPlanOptimizer.Result result = PackPlanOptimizer.optimize(
                List.<RenderTargetSpec>of(), List.of(writer, mipReader));

        assertEquals(NON_EMPTY_BARRIER, result.passes().get(1).barrier(),
                "Barrier before a pass reading a mipmapped target written earlier must be preserved");
        assertFalse(result.eliminatedBarrierPassNames().contains("composite1"));
    }

    @Test
    void packPlanOptimizerKeepsBarrierOnFlipTargetHazard() {
        OrderedPass flipper = new OrderedPass.CompositePass(
                "composite", null,
                List.of(), List.of(),
                NON_EMPTY_BARRIER, List.of("colortex0"), PassViewport.FULL, null, List.of());
        OrderedPass reader = new OrderedPass.CompositePass(
                "composite1", null,
                List.of("colortex0"), List.of("colortex1"),
                NON_EMPTY_BARRIER, List.of(), PassViewport.FULL, null, List.of());

        PackPlanOptimizer.Result result = PackPlanOptimizer.optimize(
                List.<RenderTargetSpec>of(), List.of(flipper, reader));

        assertEquals(NON_EMPTY_BARRIER, result.passes().get(1).barrier(),
                "Barrier before a pass reading a target flipped earlier must be preserved");
        assertFalse(result.eliminatedBarrierPassNames().contains("composite1"));
    }

    @Test
    void bakedGeometryStoreClearSectionHandlesNegativeY() {
        BakedGeometryStore store = new BakedGeometryStore();
        store.putBaked(3, -5, 7, "chest", 12, "sig1");
        store.putBaked(3, 5, 7, "chest", 12, "sig2");

        assertTrue(store.hasBakedGeometry(3, -5, 7, "chest"));
        assertTrue(store.hasBakedGeometry(3, 5, 7, "chest"));

        store.clearSection(0, -1, 0);

        assertFalse(store.hasBakedGeometry(3, -5, 7, "chest"),
                "Entry at y=-5 belongs to sectionY=-1 and must be cleared");
        assertTrue(store.hasBakedGeometry(3, 5, 7, "chest"),
                "Entry at y=5 belongs to sectionY=0 and must remain");
    }
}
