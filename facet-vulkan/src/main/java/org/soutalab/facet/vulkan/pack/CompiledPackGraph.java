/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.vulkan.pack;

import org.soutalab.facet.core.shader.DescriptorBindingPlan;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * The compiled, immutable half of the final-form pack frame graph (design
 * NEON-FINALFORM-2026-12-08 Step 7): everything {@code PackFrameExecutor}
 * used to re-derive on every frame or every pass, precomputed once from
 * registration-time data that cannot change for the executor's lifetime.
 *
 * <p>Two artefacts live here:
 *
 * <ul>
 *   <li><b>Transition plans</b> ({@link TransitionOp}): the per-program input
 *       transition walk of {@code transitionProgramInputs}, flattened at
 *       build time. The legacy walk consulted four registration-time
 *       structures per binding per pass (the layout binding list, the
 *       binding-name map, the attachment tracker's target set, the
 *       mipmapped-input map); all four are fixed once registration ends, so
 *       the flattened op list is exactly the walk's result, in the walk's
 *       order. The one per-call input - the early-Z read-only depth target -
 *       stays a per-call comparison against the op's name.</li>
 *   <li><b>Pre-bound descriptor variants</b> ({@link Variant}): one
 *       dedicated {@code VkDescriptorSet} per distinct U-2 resolution stamp
 *       a (program, slot, slice) seat actually observes, written once with
 *       the full resolved write list and then only bound. The U-2 stamp is
 *       the variant key by design: the stamp's own soundness contract (an
 *       equal stamp means resolution would reproduce the same writes) is
 *       precisely the statement that the variant's writes are the writes
 *       resolution would produce, so a ping-pong flip back to a previously
 *       seen stamp is served by the set bound for it instead of a fresh
 *       resolution plus a diffed {@code vkUpdateDescriptorSets} into the
 *       shared set.</li>
 * </ul>
 *
 * <p>Variants belong to a descriptor pool generation owned by
 * {@link PackDescriptorManager}: when the context's image-view retire
 * generation moves, every variant may name a retired view or sampler, so
 * the executor drops the whole table and the manager retires the pool
 * through the retire queue (UO-2: destruction only after the GPU timeline
 * has passed the frames that recorded the binds).
 */
final class CompiledPackGraph {

    /** One precomputed input transition of one program, in legacy walk order. */
    record TransitionOp(String name, DescriptorBindingPlan.Kind kind,
                        long consumerStages, boolean mipNeeded) {
    }

    /**
     * Flattens one program's input transitions exactly as the legacy
     * per-call walk derives them: layout bindings in declaration order,
     * bindings with no recorded name or no live attachment skipped, the
     * consumer stage mask folded from the binding's shader stage mask, and
     * the mip answer taken from the same helper the walk consults.
     * Attachment existence is a build-time predicate because the tracker's
     * target set is fixed at construction.
     */
    static List<TransitionOp> buildTransitionOps(
            List<PackDescriptorManager.LayoutBinding> bindings,
            Map<Integer, String> nameByBinding,
            Predicate<String> attachmentExists,
            String programKey,
            Map<String, List<String>> mipmappedInputsByProgram) {
        ArrayList<TransitionOp> ops = new ArrayList<>(bindings.size());
        for (PackDescriptorManager.LayoutBinding binding : bindings) {
            String name = nameByBinding.get(binding.binding());
            if (name == null || !attachmentExists.test(name)) {
                continue;
            }
            switch (binding.kind()) {
                case STORAGE_IMAGE, SAMPLED_IMAGE, COMBINED_IMAGE_SAMPLER -> ops.add(
                        new TransitionOp(name, binding.kind(),
                                PackAttachments.pipelineStageMaskForShaderStages(
                                        binding.stageMask()),
                                PackFrameExecutor.isMipRequested(
                                        mipmappedInputsByProgram, programKey, name)));
                default -> {
                }
            }
        }
        return List.copyOf(ops);
    }

    /**
     * One pre-bound descriptor variant of one (program, slot, slice) seat:
     * the set written for one resolution stamp, plus the fallback-census
     * notes its resolution recorded (K-13: a variant hit replays them, so
     * the census keeps counting one fall per bind resolution, exactly as a
     * U-2 stamp hit does).
     */
    static final class Variant {
        long stamp;
        long set;
        List<PackTextures.FallbackReason> fallbackNotes;
    }

    /**
     * The per-seat variant budget. A seat's distinct stamps are its
     * ping-pong read combinations - a handful in every real pack - and the
     * budget exists so a pathological oscillation degrades to the legacy
     * shared-set path instead of exhausting the variant pool. Variants are
     * never evicted individually (a pool frees sets only whole), so an
     * over-budget seat simply stops admitting new ones.
     */
    static final int MAX_VARIANTS_PER_SEAT = 4;

    /** The index of the variant carrying exactly {@code stamp}, or -1. */
    static int indexOfStamp(Variant[] variants, int count, long stamp) {
        for (int i = 0; i < count; i++) {
            if (variants[i].stamp == stamp) {
                return i;
            }
        }
        return -1;
    }

    /** Whether a seat holding {@code count} variants may admit one more. */
    static boolean admitsVariant(int count) {
        return count < MAX_VARIANTS_PER_SEAT;
    }

    private CompiledPackGraph() {
    }
}
