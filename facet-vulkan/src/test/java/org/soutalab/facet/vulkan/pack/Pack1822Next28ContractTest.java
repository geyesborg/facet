package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contracts for the #1822 next28 seat: the per-frame / per-pass enhanced-for
 * loops in {@code PackFrameExecutor} over plan-owned immutable lists
 * (pass input/output target lists, terrain-kind lists, fullscreen/compute
 * output lists, compiled-graph transition ops, render-target colour views,
 * shadow-pass lists, the Lane2 ledger input list and the executeFrame
 * prewarm pass list) each allocated one {@code List} iterator object per
 * invocation (next25 census ranks 2, 5-8, 11-16, 18, 22-24). They are now
 * indexed loops over the same lists, in the same order, with the same loop
 * bodies.
 *
 * <p>Indexed access is semantics-preserving here only because every
 * iterated list is immutable or treated read-only by the loop bodies:
 * {@code PackExecutionPlan} pass records defensively {@code List.copyOf}
 * their target/kind lists, {@code ActiveRenderTargets} copies its colour
 * attachments, and no converted loop body mutates the list it walks (the
 * bodies only read the current element and record transitions/draws).
 * These pins are structural: the loops themselves only run inside a live
 * frame, so the absence of the iterator-allocating forms in the converted
 * seats - and the presence of the indexed forms - is the load-bearing
 * half of this contract, in the style of the earlier census contracts:
 * here the code's shape itself is the contract, because the allocation
 * being removed exists only as that shape.
 */
class Pack1822Next28ContractTest {

    private static final Path EXECUTOR = Paths.get(
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackFrameExecutor.java");

    private static String source() throws IOException {
        Path p = EXECUTOR;
        if (!Files.exists(p)) {
            p = Paths.get("..").resolve(EXECUTOR);
        }
        return Files.readString(p);
    }

    @Test
    void convertedSeatsHaveNoEnhancedForOverPlanLists() throws IOException {
        String src = source();
        assertFalse(src.contains("for (String input : pass.inputTargets())"),
                "shadow/gbuffer/hand input transition loops must be indexed");
        assertFalse(src.contains("for (String output : pass.outputTargets())"),
                "shadow/gbuffer/hand output transition loops must be indexed");
        assertFalse(src.contains("for (TerrainPassKind kind : pass.terrainKinds())"),
                "terrain-kind transition/draw loops must be indexed");
        assertFalse(src.contains("for (String output : outputs)"),
                "fullscreen/compute/clear-colour output loops must be indexed");
        assertFalse(src.contains("for (String outputName : outputs)"),
                "optimizeFullscreenColorTargets output scan must be indexed");
        assertFalse(src.contains("for (CompiledPackGraph.TransitionOp op : ops)"),
                "transitionProgramInputsCompiled op loop must be indexed");
        assertFalse(src.contains(
                        "for (ActiveRenderTargets.RenderTargetView view : targets.colorAttachments())"),
                "colour-format scans must be indexed");
        assertFalse(src.contains(
                        "for (PackExecutionPlan.OrderedPass.ShadowPass shadowPass : shadowPasses)"),
                "shadow-pass preparation loops must be indexed");
        assertFalse(src.contains(": windows.session().ledger().inputs())"),
                "Lane2 ledger input demand loop must be indexed");
    }

    @Test
    void convertedSeatsUseIndexedAccessInSameOrder() throws IOException {
        String src = source();
        assertTrue(src.contains("pass.inputTargets().get(inputIdx)"));
        assertTrue(src.contains("pass.outputTargets().get(outputIdx)"));
        assertTrue(src.contains("pass.terrainKinds().get(kindIdx)"));
        assertTrue(src.contains("outputs.get(outputIdx)"));
        assertTrue(src.contains("ops.get(opIdx)"));
        assertTrue(src.contains("targets.colorAttachments().get(viewIdx)"));
        assertTrue(src.contains("shadowPasses.get(shadowPassIdx)"));
        assertTrue(src.contains("ledgerInputs.get(inputIdx)"));
        assertTrue(src.contains("prewarmPasses.get(passIdx2)"));
    }
}
