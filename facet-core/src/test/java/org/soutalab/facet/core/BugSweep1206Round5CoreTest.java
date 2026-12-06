package org.soutalab.facet.core;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.shader.BlendStateSpec;
import org.soutalab.facet.core.shader.PackExecutionPlan;
import org.soutalab.facet.core.shader.PackExecutionPlan.BarrierSpec;
import org.soutalab.facet.core.shader.PackExecutionPlan.OrderedPass;
import org.soutalab.facet.core.shader.PackExecutionPlan.PassViewport;
import org.soutalab.facet.core.shader.PackExecutionPlan.RenderTargetSpec;
import org.soutalab.facet.core.shader.PackPlanOptimizer;
import org.soutalab.facet.core.shader.SpirvModuleBundle;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BugSweep1206Round5CoreTest {

    @Test
    void deadOutputMarkingDoesNotDropWriteWhenLaterPassFlipsTarget() {
        RenderTargetSpec ct0 = new RenderTargetSpec(
                "colortex0", RenderTargetSpec.Kind.COLOR_TEXTURE, 37,
                1.0f, true, new float[]{0, 0, 0, 1});
        RenderTargetSpec ct1 = new RenderTargetSpec(
                "colortex1", RenderTargetSpec.Kind.COLOR_TEXTURE, 37,
                1.0f, true, new float[]{0, 0, 0, 1});
        SpirvModuleBundle dummy = SpirvModuleBundle.of(
                new int[]{0x07230203, 0x10000, 0, 1, 0},
                new int[]{0x07230203, 0x10000, 0, 1, 0});
        // Pass 0 writes and flips colortex0; Pass 1 writes colortex1 and flips colortex0 without
        // reading or writing colortex0. Marking Pass 0's colortex0 output dead would strip its flip
        // and invert ping-pong parity!
        OrderedPass p0 = new OrderedPass.CompositePass(
                "composite", dummy, List.of(), List.of("colortex0"),
                BarrierSpec.NONE, List.of("colortex0"), PassViewport.FULL,
                BlendStateSpec.opaque(1), List.of());
        OrderedPass p1 = new OrderedPass.CompositePass(
                "composite1", dummy, List.of(), List.of("colortex1"),
                BarrierSpec.NONE, List.of("colortex0"), PassViewport.FULL,
                BlendStateSpec.opaque(1), List.of());

        PackPlanOptimizer.Result res = PackPlanOptimizer.optimize(List.of(ct0, ct1), List.of(p0, p1));
        assertFalse(res.deadOutputsByPass().containsKey("composite"),
                "Pass followed by a flip on the same target must not be marked dead");
        assertTrue(res.passes().size() == 2);
    }
}
