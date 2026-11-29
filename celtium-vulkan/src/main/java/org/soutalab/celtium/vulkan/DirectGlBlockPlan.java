package org.soutalab.celtium.vulkan;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import org.soutalab.celtium.core.glcompat.DirectGlVulkanSink.BlockDesc;

/**
 * The descriptor plan for one converted program's named blocks: which bindings the
 * program's own set-0 layout must declare alongside the packed block at binding 0, and
 * the signature two programs must share to share one layout. Pure computation over the
 * registered block table - no device state - so the contract is unit-testable as-is.
 * <p>
 * The sink's layout has exactly two sets: set 0 (the packed uniform block plus, now, the
 * program's guest blocks) and set 1 (samplers). A block the translator seated outside
 * set 0, a block claiming binding 0 (the packed block's seat, which the translator
 * already refuses to hand out on the direct route), a duplicate binding, or a table
 * past the per-program cap makes the plan unsupported: the sink then refuses the
 * program's draws under the refusal census instead of drawing them with silently
 * missing blocks. Guest blocks an ordinary 1.12.2 mod declares - Colored Lux's light
 * buffers are the measured shape - carry no set at all in source and are always
 * assigned set 0 by the translator, so the supported form is the common one.
 */
final class DirectGlBlockPlan {

    /** Most blocks one program's layout declares; past this the plan is unsupported. */
    static final int MAX_BLOCKS = 32;

    /** One block binding of the plan: its set-0 binding and whether it is storage. */
    record Binding(int binding, boolean storage) {
    }

    /**
     * The plan for one block table: {@code signature} identifies the layout shape (the
     * empty string for a program with no blocks, which keeps the shared layout),
     * {@code bindings} are sorted by binding for deterministic layout construction, and
     * {@code unsupportedReason} is non-null exactly when the plan cannot be served.
     */
    record Plan(String signature, List<Binding> bindings, String unsupportedReason) {

        boolean supported() {
            return this.unsupportedReason == null;
        }

        boolean hasBlocks() {
            return !this.bindings.isEmpty();
        }
    }

    private static final Plan NO_BLOCKS = new Plan("", List.of(), null);

    static Plan plan(BlockDesc[] blocks) {
        if (blocks == null || blocks.length == 0) {
            return NO_BLOCKS;
        }
        if (blocks.length > MAX_BLOCKS) {
            return new Plan("", List.of(),
                    "program declares " + blocks.length + " blocks, past the layout cap of " + MAX_BLOCKS);
        }
        List<Binding> bindings = new ArrayList<>(blocks.length);
        for (BlockDesc block : blocks) {
            if (block.set() != 0) {
                return new Plan("", List.of(), "block " + block.name() + " is seated at set "
                        + block.set() + "; the converter layout serves guest blocks in set 0 only");
            }
            if (block.binding() == 0) {
                return new Plan("", List.of(), "block " + block.name()
                        + " claims set 0 binding 0, the packed uniform block's seat");
            }
            for (Binding existing : bindings) {
                if (existing.binding() == block.binding()) {
                    return new Plan("", List.of(), "block " + block.name()
                            + " duplicates binding " + block.binding() + " in set 0");
                }
            }
            bindings.add(new Binding(block.binding(), block.storage()));
        }
        bindings.sort(Comparator.comparingInt(Binding::binding));
        StringBuilder signature = new StringBuilder();
        for (Binding binding : bindings) {
            if (signature.length() > 0) {
                signature.append(',');
            }
            signature.append(binding.binding()).append(binding.storage() ? 'S' : 'U');
        }
        return new Plan(signature.toString(), List.copyOf(bindings), null);
    }

    private DirectGlBlockPlan() {
    }
}
