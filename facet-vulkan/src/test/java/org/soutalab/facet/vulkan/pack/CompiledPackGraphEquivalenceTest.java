package org.soutalab.facet.vulkan.pack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.shader.DescriptorBindingPlan;
import org.soutalab.facet.vulkan.pack.CompiledPackGraph.TransitionOp;
import org.soutalab.facet.vulkan.pack.PackDescriptorManager.LayoutBinding;

import static org.lwjgl.vulkan.VK10.VK_SHADER_STAGE_FRAGMENT_BIT;
import static org.lwjgl.vulkan.VK10.VK_SHADER_STAGE_VERTEX_BIT;

/**
 * The equivalence contract of the compiled pack graph (final-form Step 7,
 * NEON-FINALFORM-2026-12-08): the graph may only ever serve what the legacy
 * per-frame derivation would have produced.
 *
 * <p>The transition half pins {@link CompiledPackGraph#buildTransitionOps}
 * against the legacy walk's semantics, derived here from the walk's own
 * rules: layout bindings in declaration order; a binding with no recorded
 * name, or a name the attachment tracker does not own, is skipped; only the
 * storage-image and sampled kinds transition; the consumer stage mask folds
 * from the binding's shader stage mask; the mip answer follows the same
 * helper the walk consults (shadow targets always, a pass's declared list
 * otherwise, an unregistered pass answering true).
 *
 * <p>The variant half pins the seat table: a variant is found by its exact
 * U-2 stamp and by nothing else, and the per-seat budget admits exactly
 * {@link CompiledPackGraph#MAX_VARIANTS_PER_SEAT} variants before the seat
 * degrades to the legacy shared-set path.
 *
 * <p>The source half pins the executor's wiring, because the bind and
 * transition seats themselves need a live device: the graph is consulted
 * only under its default-off probe, variant sets come from the manager's
 * graph pool, and a retire-generation move retires that pool (UO-2).
 */
class CompiledPackGraphEquivalenceTest {

    private static final String ROOT = "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/";
    private static final String EXECUTOR = ROOT + "pack/PackFrameExecutor.java";
    private static final String MANAGER = ROOT + "pack/PackDescriptorManager.java";

    @Test
    void transitionOpsFollowTheLegacyWalk() {
        List<LayoutBinding> bindings = List.of(
                new LayoutBinding(0, DescriptorBindingPlan.Kind.COMBINED_IMAGE_SAMPLER,
                        VK_SHADER_STAGE_FRAGMENT_BIT, 1),
                new LayoutBinding(1, DescriptorBindingPlan.Kind.SAMPLED_IMAGE,
                        VK_SHADER_STAGE_FRAGMENT_BIT, 1),
                new LayoutBinding(2, DescriptorBindingPlan.Kind.STORAGE_IMAGE,
                        VK_SHADER_STAGE_FRAGMENT_BIT, 1),
                new LayoutBinding(3, DescriptorBindingPlan.Kind.UNIFORM_BUFFER,
                        VK_SHADER_STAGE_VERTEX_BIT, 1),
                new LayoutBinding(4, DescriptorBindingPlan.Kind.SAMPLED_IMAGE,
                        VK_SHADER_STAGE_FRAGMENT_BIT, 1),
                new LayoutBinding(5, DescriptorBindingPlan.Kind.COMBINED_IMAGE_SAMPLER,
                        VK_SHADER_STAGE_FRAGMENT_BIT, 1),
                new LayoutBinding(6, DescriptorBindingPlan.Kind.SAMPLED_IMAGE,
                        VK_SHADER_STAGE_FRAGMENT_BIT, 1));
        Map<Integer, String> names = new HashMap<>();
        names.put(0, "colortex0");
        names.put(1, "colortex1");
        names.put(2, "colortex2");
        names.put(3, "ubo");
        // Binding 4 records no name; binding 5 names no live attachment.
        names.put(5, "notanattachment");
        names.put(6, "shadowtex0");
        Map<String, List<String>> mipmapped = Map.of("progA", List.of("colortex1"));

        List<TransitionOp> ops = CompiledPackGraph.buildTransitionOps(
                bindings, names, name -> !name.equals("notanattachment"),
                "progA", mipmapped);

        assertEquals(4, ops.size(), "only named, live, transitioning bindings become ops");
        assertEquals("colortex0", ops.get(0).name());
        assertEquals(DescriptorBindingPlan.Kind.COMBINED_IMAGE_SAMPLER, ops.get(0).kind());
        assertFalse(ops.get(0).mipNeeded(),
                "colortex0 is not in progA's declared mip list");
        assertEquals("colortex1", ops.get(1).name());
        assertTrue(ops.get(1).mipNeeded(), "colortex1 is progA's declared mip input");
        assertEquals("colortex2", ops.get(2).name());
        assertEquals(DescriptorBindingPlan.Kind.STORAGE_IMAGE, ops.get(2).kind());
        assertEquals("shadowtex0", ops.get(3).name());
        assertTrue(ops.get(3).mipNeeded(), "shadow targets always keep their mip chain");
        for (TransitionOp op : ops) {
            assertEquals(
                    PackAttachments.pipelineStageMaskForShaderStages(VK_SHADER_STAGE_FRAGMENT_BIT),
                    op.consumerStages(), "the consumer mask folds from the binding's stage mask");
        }
    }

    @Test
    void transitionOpsKeepDeclarationOrderAndSkipSilently() {
        List<LayoutBinding> bindings = List.of(
                new LayoutBinding(7, DescriptorBindingPlan.Kind.SAMPLER,
                        VK_SHADER_STAGE_FRAGMENT_BIT, 1),
                new LayoutBinding(8, DescriptorBindingPlan.Kind.STORAGE_BUFFER,
                        VK_SHADER_STAGE_FRAGMENT_BIT, 1));
        List<TransitionOp> ops = CompiledPackGraph.buildTransitionOps(
                bindings, Map.of(7, "sampler0", 8, "buffer0"), name -> true,
                "progB", Map.of());
        assertTrue(ops.isEmpty(),
                "sampler-only and storage-buffer bindings never transition, as in the walk");
    }

    @Test
    void variantIndexMatchesOnlyTheExactStamp() {
        CompiledPackGraph.Variant[] variants =
                new CompiledPackGraph.Variant[CompiledPackGraph.MAX_VARIANTS_PER_SEAT];
        for (int i = 0; i < variants.length; i++) {
            variants[i] = new CompiledPackGraph.Variant();
        }
        variants[0].stamp = 111L;
        variants[1].stamp = 222L;
        assertEquals(0, CompiledPackGraph.indexOfStamp(variants, 2, 111L));
        assertEquals(1, CompiledPackGraph.indexOfStamp(variants, 2, 222L));
        assertEquals(-1, CompiledPackGraph.indexOfStamp(variants, 2, 333L),
                "an unseen stamp must miss, never alias a neighbour's variant");
        assertEquals(-1, CompiledPackGraph.indexOfStamp(variants, 1, 222L),
                "entries past the seat's live count are not variants yet");
        assertEquals(-1, CompiledPackGraph.indexOfStamp(variants, 0, 111L));
    }

    @Test
    void variantBudgetAdmitsExactlyTheCap() {
        for (int count = 0; count < CompiledPackGraph.MAX_VARIANTS_PER_SEAT; count++) {
            assertTrue(CompiledPackGraph.admitsVariant(count));
        }
        assertFalse(CompiledPackGraph.admitsVariant(CompiledPackGraph.MAX_VARIANTS_PER_SEAT),
                "an over-budget seat degrades to the legacy path instead of evicting");
    }

    @Test
    void executorConsultsTheGraphOnlyUnderItsDefaultOnProbe() throws IOException {
        String executor = read(EXECUTOR);
        assertTrue(executor.contains("probeBool(\"facet.pack.compiledGraph\", true)"),
                "the compiled graph is gated by its own probe token, default on since Step 1");
        assertFalse(executor.contains("probeBool(\"facet.pack.compiledGraph\")"),
                "the probe's default is the explicit on form, not the bare opt-in form");
        String bindSet = methodBody(executor, "private void bindSet(");
        assertTrue(bindSet.contains("tryGraphBind("),
                "bindSet consults the graph before the legacy stamp path");
        String graphBind = methodBody(executor, "private boolean tryGraphBind(");
        assertTrue(graphBind.contains("resolutionStamp(info, slot, env)"),
                "the variant key is the U-2 resolution stamp itself");
        assertTrue(graphBind.contains("descriptors.graphSet(programKey)"),
                "variants are allocated from the graph pool");
        assertTrue(graphBind.contains("descriptors.writeSet(graphSet, resolved)"),
                "a variant is written once, in full, at its first bind");
        assertTrue(graphBind.contains("context.imageViewRetireGeneration()")
                        && graphBind.contains("descriptors.retireGraphPool()"),
                "a retire-generation move drops the whole variant table (UO-2)");
    }

    @Test
    void transitionWalkReplaysTheCompiledPlan() throws IOException {
        String executor = read(EXECUTOR);
        String walk = methodBody(executor,
                "private void transitionProgramInputs(VkCommandBuffer cmd, String programKey,");
        assertTrue(walk.contains("transitionProgramInputsCompiled("),
                "the walk consults the compiled plan under the probe");
        String compiled = methodBody(executor,
                "private void transitionProgramInputsCompiled(");
        assertTrue(compiled.contains("CompiledPackGraph.buildTransitionOps("),
                "the plan is built by the graph's flattening");
        assertTrue(compiled.contains("readOnlyDepthTarget.equals(op.name())"),
                "the early-Z read-only target stays a per-call comparison (PC-1 seat)");
    }

    @Test
    void graphPoolRetiresThroughTheRetireQueue() throws IOException {
        String manager = read(MANAGER);
        assertTrue(manager.contains("void retireGraphPool()"),
                "the manager owns the variant pool's retirement");
        assertTrue(manager.contains("VulkanRetireQueue.retire("),
                "pool destruction is deferred until the GPU timeline passes (UO-2)");
        String close = methodBody(manager, "public void close()");
        assertTrue(close.contains("graphPool"),
                "close destroys the live graph pool with the other pools");
    }

    // ------------------------------------------------------------ source helpers

    private static String read(String repoRelative) throws IOException {
        Path path = Paths.get(repoRelative);
        for (int i = 0; i < 6 && !Files.exists(path); i++) {
            path = Paths.get("..").resolve(path);
        }
        assertTrue(Files.exists(path), "missing source file: " + repoRelative);
        return Files.readString(path);
    }

    /** The body of the first method whose declaration starts with {@code signaturePrefix}. */
    private static String methodBody(String source, String signaturePrefix) {
        int start = source.indexOf(signaturePrefix);
        assertTrue(start >= 0, "method not found: " + signaturePrefix);
        int brace = source.indexOf('{', start);
        int depth = 0;
        for (int i = brace; i < source.length(); i++) {
            char c = source.charAt(i);
            if (c == '{') {
                depth++;
            } else if (c == '}' && --depth == 0) {
                return source.substring(brace, i + 1);
            }
        }
        throw new AssertionError("unterminated method: " + signaturePrefix);
    }
}
