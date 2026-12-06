package org.soutalab.facet.core.shader;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.shader.PackExecutionPlan.BarrierSpec;
import org.soutalab.facet.core.shader.PackExecutionPlan.OrderedPass;
import org.soutalab.facet.core.shader.PackExecutionPlan.RenderTargetSpec;

/**
 * The load-time RenderGraph optimizer (q-facet-v040-0195, stage 1): lifetime
 * derivation, dead-target pruning restricted to names outside the executor's fixed
 * vocabulary, and barrier elimination only where no declared target hazard crosses
 * the edge.
 */
class PackPlanOptimizerTest {

    private static final BarrierSpec BARRIER = new BarrierSpec(1L, 2L, 4L, 8L);

    private static RenderTargetSpec target(String name) {
        return new RenderTargetSpec(name, RenderTargetSpec.Kind.COLOR_TEXTURE, 0, 1.0f,
                false, new float[4]);
    }

    private static OrderedPass deferred(String name, List<String> inputs, List<String> outputs,
            BarrierSpec barrier) {
        return new OrderedPass.DeferredPass(name, null, inputs, outputs, barrier);
    }

    private static OrderedPass composite(String name, List<String> inputs, List<String> outputs,
            BarrierSpec barrier) {
        return new OrderedPass.CompositePass(name, null, inputs, outputs, barrier, false);
    }

    private static OrderedPass compute(String name, List<String> inputs, List<String> outputs) {
        return new OrderedPass.ComputePass(name, null, inputs, outputs, BARRIER,
                OrderedPass.ComputeStage.DEFERRED, new OrderedPass.ComputeDispatch.Absolute(1, 1, 1));
    }

    @Test
    void lifetimesTrackFirstAndLastReadAndWrite() {
        List<OrderedPass> passes = List.of(
                deferred("deferred", List.of("colortex0"), List.of("colortex1"), BARRIER),
                composite("composite", List.of("colortex1"), List.of("colortex0"), BARRIER),
                composite("composite2", List.of("colortex1"), List.of("colortex0"), BARRIER));

        PackPlanOptimizer.Result result = PackPlanOptimizer.optimize(
                List.of(target("colortex0"), target("colortex1")), passes);

        PackPlanOptimizer.TargetLifetime color1 = result.lifetimes().get("colortex1");
        assertEquals(0, color1.firstWrite());
        assertEquals(0, color1.lastWrite());
        assertEquals(1, color1.firstRead());
        assertEquals(2, color1.lastRead());
        PackPlanOptimizer.TargetLifetime color0 = result.lifetimes().get("colortex0");
        assertEquals(1, color0.firstWrite());
        assertEquals(2, color0.lastWrite());
        assertEquals(0, color0.firstRead());
        assertEquals(0, color0.lastRead());
        assertTrue(result.prunedTargetNames().isEmpty());
    }

    @Test
    void deadCustomTargetIsPrunedButExecutorVocabularyIsKept() {
        List<OrderedPass> passes = List.of(
                deferred("deferred", List.of("colortex0"), List.of("colortex0"), BARRIER));

        PackPlanOptimizer.Result result = PackPlanOptimizer.optimize(List.of(
                target("colortex0"),
                target("colortex7"),
                target("myUnusedBuffer")), passes);

        assertEquals(List.of("myUnusedBuffer"), result.prunedTargetNames());
        assertEquals(List.of("colortex0", "colortex7"),
                result.renderTargets().stream().map(RenderTargetSpec::name).toList());
    }

    @Test
    void barrierFallsWhenNoHazardCrossesTheEdge() {
        List<OrderedPass> passes = List.of(
                deferred("deferred", List.of("colortex0"), List.of("colortex1"), BARRIER),
                // Reads and writes only targets no earlier pass touched.
                composite("independent", List.of("colortex5"), List.of("colortex6"), BARRIER));

        PackPlanOptimizer.Result result = PackPlanOptimizer.optimize(
                List.of(target("colortex0"), target("colortex1"), target("colortex5"),
                        target("colortex6")),
                passes);

        assertEquals(List.of("independent"), result.eliminatedBarrierPassNames());
        assertEquals(BARRIER, result.passes().get(0).barrier());
        assertEquals(BarrierSpec.NONE, result.passes().get(1).barrier());
    }

    @Test
    void barrierStaysForReadAfterWriteHazard() {
        List<OrderedPass> passes = List.of(
                deferred("deferred", List.of("colortex0"), List.of("colortex1"), BARRIER),
                composite("reader", List.of("colortex1"), List.of("colortex2"), BARRIER));

        PackPlanOptimizer.Result result = PackPlanOptimizer.optimize(
                List.of(target("colortex0"), target("colortex1"), target("colortex2")), passes);

        assertTrue(result.eliminatedBarrierPassNames().isEmpty());
        assertEquals(BARRIER, result.passes().get(1).barrier());
    }

    @Test
    void barrierStaysForWriteAfterReadHazard() {
        List<OrderedPass> passes = List.of(
                deferred("reader", List.of("colortex3"), List.of("colortex1"), BARRIER),
                composite("writer", List.of("colortex0"), List.of("colortex3"), BARRIER));

        PackPlanOptimizer.Result result = PackPlanOptimizer.optimize(
                List.of(target("colortex0"), target("colortex1"), target("colortex3")), passes);

        assertTrue(result.eliminatedBarrierPassNames().isEmpty());
        assertEquals(BARRIER, result.passes().get(1).barrier());
    }

    @Test
    void barrierStaysWhileAComputeEdgeIsPending() {
        List<OrderedPass> passes = List.of(
                compute("setupish", List.of(), List.of("colortex4")),
                // No target hazard of its own, but the compute pass ahead of it may
                // have written SSBO state this pass samples: its barrier is the edge
                // that orders the compute work, so it is kept.
                deferred("afterCompute", List.of("colortex5"), List.of("colortex6"), BARRIER),
                // The kept barrier above consumed the compute edge, so elimination
                // resumes for a later hazard-free pass.
                composite("independent", List.of("colortex7"), List.of("colortex8"), BARRIER));

        PackPlanOptimizer.Result result = PackPlanOptimizer.optimize(
                List.of(target("colortex4"), target("colortex5"), target("colortex6"),
                        target("colortex7"), target("colortex8")),
                passes);

        assertEquals(List.of("independent"), result.eliminatedBarrierPassNames());
        assertEquals(BARRIER, result.passes().get(1).barrier());
        assertEquals(BarrierSpec.NONE, result.passes().get(2).barrier());
    }

    @Test
    void terrainPassesAreNeverBarrierEliminated() {
        OrderedPass gbuffer = new OrderedPass.GBufferPass("gbuffers", List.of(),
                List.of("colortex5"), List.of("colortex6"), BARRIER, false);
        List<OrderedPass> passes = List.of(
                deferred("deferred", List.of("colortex0"), List.of("colortex1"), BARRIER),
                gbuffer);

        PackPlanOptimizer.Result result = PackPlanOptimizer.optimize(
                List.of(target("colortex0"), target("colortex1"), target("colortex5"),
                        target("colortex6")),
                passes);

        assertTrue(result.eliminatedBarrierPassNames().isEmpty());
        assertEquals(BARRIER, result.passes().get(1).barrier());
        assertTrue(result.lifetimes().get("colortex6").referenced());
    }

    /**
     * Builds a minimal valid SPIR-V fragment module implementing:
     * {@code out0 = texelFetch(samplerName, ivec2(gl_FragCoord.xy), lodValue)}.
     */
    private static int[] buildIdentityCopyFragmentSpirv(String samplerName, int lodValue,
                                                        boolean includeDiscard,
                                                        boolean includeImageWrite) {
        java.util.List<Integer> w = new java.util.ArrayList<>();
        // Header: magic, version 1.0, generator 0, bound 32, schema 0
        w.add(0x07230203);
        w.add(0x00010000);
        w.add(0);
        w.add(32);
        w.add(0);
        // OpEntryPoint Fragment %1 "main" %10 %11
        addInst(w, 15, 4, 1, 0x6E69616D, 0, 10, 11);
        // OpName %12 samplerName
        int[] nameWords = encodeSpirvString(samplerName);
        int[] opNameArgs = new int[1 + nameWords.length];
        opNameArgs[0] = 12;
        System.arraycopy(nameWords, 0, opNameArgs, 1, nameWords.length);
        addInst(w, 5, opNameArgs);
        // OpDecorate %10 BuiltIn FragCoord (15)
        addInst(w, 71, 10, 11, 15);
        // OpDecorate %11 Location 0
        addInst(w, 71, 11, 30, 0);
        // OpConstant %2 %20 lodValue
        addInst(w, 43, 2, 20, lodValue);
        // OpVariable %ptr %10 Input (1)  -> gl_FragCoord
        addInst(w, 59, 3, 10, 1);
        // OpVariable %ptr %11 Output (3) -> location 0
        addInst(w, 59, 4, 11, 3);
        // OpVariable %ptr %12 UniformConstant (0) -> sampler
        addInst(w, 59, 5, 12, 0);
        // %13 = OpLoad %v4float %10
        addInst(w, 61, 6, 13, 10);
        // %14 = OpVectorShuffle %v2float %13 %13 0 1
        addInst(w, 79, 7, 14, 13, 13, 0, 1);
        // %15 = OpConvertFToS %v2int %14
        addInst(w, 110, 8, 15, 14);
        // %16 = OpLoad %sampledImg %12
        addInst(w, 61, 9, 16, 12);
        // %17 = OpImage %img %16
        addInst(w, 100, 18, 17, 16);
        // %19 = OpImageFetch %v4float %17 %15 Lod(0x2) %20
        addInst(w, 95, 6, 19, 17, 15, 0x2, 20);
        if (includeDiscard) {
            addInst(w, 252); // OpKill
        }
        if (includeImageWrite) {
            addInst(w, 99, 17, 15, 19); // OpImageWrite
        }
        // OpStore %11 %19
        addInst(w, 62, 11, 19);
        int[] out = new int[w.size()];
        for (int i = 0; i < w.size(); i++) {
            out[i] = w.get(i);
        }
        return out;
    }

    private static void addInst(java.util.List<Integer> w, int opcode, int... operands) {
        int count = 1 + operands.length;
        w.add((count << 16) | (opcode & 0xFFFF));
        for (int op : operands) {
            w.add(op);
        }
    }

    private static int[] encodeSpirvString(String s) {
        byte[] bytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        int wordCount = (bytes.length + 4) / 4;
        int[] words = new int[wordCount];
        for (int i = 0; i < bytes.length; i++) {
            words[i / 4] |= (bytes[i] & 0xFF) << ((i % 4) * 8);
        }
        return words;
    }

    @Test
    void identityCopyPassIsRemovedAndBarrierPropagated() {
        int[] identityWords = buildIdentityCopyFragmentSpirv("colortex0", 0, false, false);
        int[] nonZeroLodWords = buildIdentityCopyFragmentSpirv("colortex0", 1, false, false);
        int[] discardWords = buildIdentityCopyFragmentSpirv("colortex0", 0, true, false);
        int[] sideEffectWords = buildIdentityCopyFragmentSpirv("colortex0", 0, false, true);

        assertTrue(PackPlanOptimizer.isIdentityCopyFragment(identityWords, "colortex0"));
        assertTrue(!PackPlanOptimizer.isIdentityCopyFragment(identityWords, "colortex1"));
        assertTrue(!PackPlanOptimizer.isIdentityCopyFragment(nonZeroLodWords, "colortex0"));
        assertTrue(!PackPlanOptimizer.isIdentityCopyFragment(discardWords, "colortex0"));
        assertTrue(!PackPlanOptimizer.isIdentityCopyFragment(sideEffectWords, "colortex0"));

        SpirvModuleBundle idBundle = new SpirvModuleBundle(new int[]{0x07230203, 0, 0, 1, 0},
                identityWords, null);
        OrderedPass producer = new OrderedPass.DeferredPass("deferred", null,
                List.of(), List.of("colortex0"), BarrierSpec.NONE);
        OrderedPass noOp = new OrderedPass.CompositePass("composite3", idBundle,
                List.of("colortex0"), List.of("colortex0"), BARRIER,
                List.of("colortex0"), PackExecutionPlan.PassViewport.FULL,
                BlendStateSpec.opaque(1), List.of());
        OrderedPass fin = new OrderedPass.FinalPass("final", null,
                List.of("colortex0"), BarrierSpec.NONE);

        PackPlanOptimizer.Result result = PackPlanOptimizer.optimize(
                List.of(target("colortex0")), List.of(producer, noOp, fin));

        assertEquals(List.of("composite3"), result.removedNoOpPassNames());
        assertEquals(List.of("deferred", "final"),
                result.passes().stream().map(OrderedPass::name).toList());
        assertEquals(BARRIER, result.passes().get(1).barrier(),
                "non-empty barrier from removed no-op pass must propagate to next pass");
    }

    @Test
    void identityCopyPassIsKeptWhenFirstWriterOfClearingTargetOrBlended() {
        int[] identityWords = buildIdentityCopyFragmentSpirv("colortex0", 0, false, false);
        SpirvModuleBundle idBundle = new SpirvModuleBundle(new int[]{0x07230203, 0, 0, 1, 0},
                identityWords, null);
        // First writer of clearing colortex0 -> must NOT be removed (needs frame-head clear).
        OrderedPass firstNoOp = new OrderedPass.CompositePass("composite0", idBundle,
                List.of("colortex0"), List.of("colortex0"), BarrierSpec.NONE,
                List.of("colortex0"), PackExecutionPlan.PassViewport.FULL,
                BlendStateSpec.opaque(1), List.of());
        OrderedPass fin = new OrderedPass.FinalPass("final", null,
                List.of("colortex0"), BarrierSpec.NONE);

        PackPlanOptimizer.Result firstResult = PackPlanOptimizer.optimize(
                List.of(target("colortex0")), List.of(firstNoOp, fin));
        assertTrue(firstResult.removedNoOpPassNames().isEmpty(),
                "must not remove first writer of a clearing target");

        // Blended pass -> must NOT be removed even after earlier writer.
        OrderedPass producer = new OrderedPass.DeferredPass("deferred", null,
                List.of(), List.of("colortex0"), BarrierSpec.NONE);
        BlendStateSpec blended = new BlendStateSpec(List.of(AttachmentBlendSpec.alphaBlend()));
        OrderedPass blendedNoOp = new OrderedPass.CompositePass("composite3", idBundle,
                List.of("colortex0"), List.of("colortex0"), BarrierSpec.NONE,
                List.of("colortex0"), PackExecutionPlan.PassViewport.FULL,
                blended, List.of());
        PackPlanOptimizer.Result blendResult = PackPlanOptimizer.optimize(
                List.of(target("colortex0")), List.of(producer, blendedNoOp, fin));
        assertTrue(blendResult.removedNoOpPassNames().isEmpty(),
                "must not remove blended pass");
    }

    @Test
    void deadOutputLivenessMarksUnreadClearingOutputsAndPreservesHistoryBuffers() {
        RenderTargetSpec clearingLive = target("colortex0");
        RenderTargetSpec clearingDead = target("colortex1");
        RenderTargetSpec historyTarget = new RenderTargetSpec("colortex2",
                RenderTargetSpec.Kind.COLOR_TEXTURE, 0, 1.0f, false, new float[4],
                false, false, 1.0f, 0, 0, false, false, true);

        OrderedPass comp = new OrderedPass.CompositePass("composite", null,
                List.of("colortex0"), List.of("colortex0", "colortex1", "colortex2"),
                BarrierSpec.NONE, List.of("colortex0", "colortex1", "colortex2"),
                PackExecutionPlan.PassViewport.FULL);
        OrderedPass fin = new OrderedPass.FinalPass("final", null,
                List.of("colortex0"), BarrierSpec.NONE);

        PackPlanOptimizer.Result result = PackPlanOptimizer.optimize(
                List.of(clearingLive, clearingDead, historyTarget), List.of(comp, fin));

        OrderedPass.CompositePass optComp = (OrderedPass.CompositePass) result.passes().get(0);
        assertEquals(List.of("colortex1"), optComp.deadOutputs(),
                "unread clearing colortex1 must be marked dead; live colortex0 and history colortex2 kept");
        assertEquals(List.of("colortex0", "colortex2"), optComp.flipTargets(),
                "dead output colortex1 must be removed from flipTargets");
        assertEquals(List.of("colortex1"), result.deadOutputsByPass().get("composite"));
    }
}
