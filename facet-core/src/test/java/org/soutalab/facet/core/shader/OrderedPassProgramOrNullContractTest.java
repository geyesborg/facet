package org.soutalab.facet.core.shader;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.shader.PackExecutionPlan.BarrierSpec;
import org.soutalab.facet.core.shader.PackExecutionPlan.OrderedPass;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Issue #6618: {@link OrderedPass#programOrNull()} is the allocation-free
 * form of {@link OrderedPass#program()} the executor's per-frame pass loop
 * reads. Every record in the closed pass vocabulary must answer the same
 * bundle (or null) through both accessors, with or without a program.
 */
class OrderedPassProgramOrNullContractTest {

    private static SpirvModuleBundle bundle() {
        int[] words = {SpirvModuleBundle.SPIRV_MAGIC};
        return SpirvModuleBundle.of(words, words);
    }

    private static List<OrderedPass> allPassTypes(SpirvModuleBundle program) {
        return List.of(
                new OrderedPass.ComputePass("compute", program, List.of(), List.of(),
                        BarrierSpec.NONE, OrderedPass.ComputeStage.DEFERRED,
                        new OrderedPass.ComputeDispatch.Absolute(1, 1, 1)),
                new OrderedPass.ShadowPass("shadow", List.of(), List.of(), List.of(), BarrierSpec.NONE),
                new OrderedPass.BeginPass("begin", program, List.of(), List.of(), BarrierSpec.NONE),
                new OrderedPass.ShadowCompositePass("shadowcomp", program, List.of(), List.of(),
                        BarrierSpec.NONE),
                new OrderedPass.PreparePass("prepare", program, List.of(), List.of(), BarrierSpec.NONE),
                new OrderedPass.GBufferPass("gbuffers", List.of(), List.of(), List.of(),
                        BarrierSpec.NONE, false),
                new OrderedPass.HandPass("hand", List.of(), List.of(), BarrierSpec.NONE),
                new OrderedPass.DepthCopyPass("depthcopy", "depthtex0", "depthtex1", BarrierSpec.NONE),
                new OrderedPass.DeferredPass("deferred", program, List.of(), List.of(), BarrierSpec.NONE),
                new OrderedPass.CompositePass("composite", program, List.of(), List.of(),
                        BarrierSpec.NONE, List.of()),
                new OrderedPass.FinalPass("final", program, List.of(), BarrierSpec.NONE));
    }

    @Test
    void programOrNullEqualsProgramOrElseNullForEveryPassType() {
        SpirvModuleBundle bundle = bundle();
        List<OrderedPass> withProgram = allPassTypes(bundle);
        List<OrderedPass> withoutProgram = allPassTypes(null);
        assertEquals(11, withProgram.size(), "every OrderedPass record is covered");

        for (List<OrderedPass> passes : List.of(withProgram, withoutProgram)) {
            for (OrderedPass pass : passes) {
                String seat = pass.getClass().getSimpleName() + " " + pass.name();
                assertSame(pass.program().orElse(null), pass.programOrNull(), seat);
            }
        }

        long present = withProgram.stream().filter(pass -> pass.program().isPresent()).count();
        assertEquals(7, present, "the seven program-bearing pass kinds expose the bundle");
        for (OrderedPass pass : withProgram) {
            String seat = pass.getClass().getSimpleName() + " " + pass.name();
            if (pass.program().isPresent()) {
                assertSame(bundle, pass.programOrNull(), seat);
            } else {
                assertNull(pass.programOrNull(), seat);
            }
        }
        for (OrderedPass pass : withoutProgram) {
            String seat = pass.getClass().getSimpleName() + " " + pass.name();
            assertTrue(pass.program().isEmpty(), seat);
            assertNull(pass.programOrNull(), seat);
        }
    }
}
