package org.soutalab.facet.shader.compiler;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Word-level tests for {@link SpirvRelaxedPrecision}: a synthetic fragment
 * module with one colour chain (must be decorated), one depth-derived chain
 * (must stay protected through the sample and the arithmetic on it), one
 * loop-carried accumulator (protected), and one plain branch phi (decorated).
 */
class SpirvRelaxedPrecisionTest {

    // Opcodes used by the fixture (SPIR-V grammar numbering).
    private static final int OP_EXT_INST_IMPORT = 11;
    private static final int OP_MEMORY_MODEL = 14;
    private static final int OP_ENTRY_POINT = 15;
    private static final int OP_CAPABILITY = 17;
    private static final int OP_TYPE_VOID = 19;
    private static final int OP_TYPE_BOOL = 20;
    private static final int OP_TYPE_FLOAT = 22;
    private static final int OP_TYPE_VECTOR = 23;
    private static final int OP_TYPE_IMAGE = 25;
    private static final int OP_TYPE_SAMPLER = 26;
    private static final int OP_TYPE_SAMPLED_IMAGE = 27;
    private static final int OP_TYPE_FUNCTION = 33;
    private static final int OP_TYPE_POINTER = 32;
    private static final int OP_CONSTANT = 43;
    private static final int OP_FUNCTION = 54;
    private static final int OP_FUNCTION_END = 56;
    private static final int OP_VARIABLE = 59;
    private static final int OP_LOAD = 61;
    private static final int OP_STORE = 62;
    private static final int OP_DECORATE = 71;
    private static final int OP_SAMPLED_IMAGE = 86;
    private static final int OP_IMAGE_SAMPLE_IMPLICIT_LOD = 87;
    private static final int OP_F_ADD = 128;
    private static final int OP_F_MUL = 130;
    private static final int OP_SELECT = 169;
    private static final int OP_PHI = 245;
    private static final int OP_LOOP_MERGE = 246;
    private static final int OP_LABEL = 248;
    private static final int OP_BRANCH = 249;
    private static final int OP_RETURN = 253;

    private static int insn(List<Integer> out, int opcode, int... operands) {
        out.add(((operands.length + 1) << 16) | opcode);
        for (int operand : operands) {
            out.add(operand);
        }
        return out.size();
    }

    /**
     * Builds a minimal fragment module.
     *
     * <pre>
     * %1 void, %2 bool, %3 float32, %4 vec4f, %5 image, %6 sampler,
     * %7 sampled image, %8 ptr UniformConstant->sampled image,
     * %9 ptr Output->vec4f, %10 ptr Input->vec4f, %11 function type
     * %20 depth sampler var (binding 0), %21 colour out var, %22 colour in var
     * main:
     *   %30 = load %20; %31 = sampledImage %30,%30(image side, folded for brevity)
     *   %32 = sample %31 -> depth-derived, %33 = %32 + %32 (protected chain)
     *   %40 = load %22; %41 = %40 * %40 (colour chain, decorated)
     *   header: %50 = phi(%41, entry; %52, latch)  (loop-carried, protected)
     *           %51 = %50 + %41 (protected: consumes the accumulator)
     *   latch:  %52 = %51 * %51 (protected), branch header
     *   merge:  %60 = phi(%41, entry2; %41, latch) (plain merge phi, decorated)
     *           %61 = select(bool, %60, %41) (decorated)
     *   store %21, %61; store %21, %33 (the depth chain also reaches an output)
     * </pre>
     */
    private static int[] module() {
        List<Integer> w = new ArrayList<>();
        // header
        w.add(0x07230203); w.add(0x00010000); w.add(0); w.add(200); w.add(0);
        insn(w, OP_CAPABILITY, 1);                       // Shader
        insn(w, OP_EXT_INST_IMPORT, 90, 0);              // (placeholder id, unused)
        insn(w, OP_MEMORY_MODEL, 0, 1);
        insn(w, OP_ENTRY_POINT, 4, 100, 0, 21, 22);      // Fragment, main=%100
        insn(w, OP_DECORATE, 20, 34, 0);                 // %20 DescriptorSet 0
        insn(w, OP_DECORATE, 20, 33, 0);                 // %20 Binding 0
        insn(w, OP_DECORATE, 21, 30, 0);                 // %21 Location 0
        insn(w, OP_DECORATE, 22, 30, 1);                 // %22 Location 1
        insn(w, OP_TYPE_VOID, 1);
        insn(w, OP_TYPE_BOOL, 2);
        insn(w, OP_TYPE_FLOAT, 3, 32);
        insn(w, OP_TYPE_VECTOR, 4, 3, 4);
        insn(w, OP_TYPE_IMAGE, 5, 3, 1, 0, 0, 0, 1, 0);
        insn(w, OP_TYPE_SAMPLER, 6);
        insn(w, OP_TYPE_SAMPLED_IMAGE, 7, 5);
        insn(w, OP_TYPE_POINTER, 8, 2, 7);               // UniformConstant
        insn(w, OP_TYPE_POINTER, 9, 3, 4);               // Output
        insn(w, OP_TYPE_POINTER, 10, 1, 4);              // Input
        insn(w, OP_TYPE_FUNCTION, 11, 1);
        insn(w, OP_CONSTANT, 3, 70, 0x3F800000);         // 1.0f
        insn(w, OP_VARIABLE, 8, 20, 2);
        insn(w, OP_VARIABLE, 9, 21, 3);
        insn(w, OP_VARIABLE, 10, 22, 1);
        insn(w, OP_FUNCTION, 1, 100, 0, 11);
        insn(w, OP_LABEL, 101);
        insn(w, OP_LOAD, 7, 30, 20);
        insn(w, OP_SAMPLED_IMAGE, 7, 31, 30, 30);
        insn(w, OP_IMAGE_SAMPLE_IMPLICIT_LOD, 4, 32, 31, 70);
        insn(w, OP_F_ADD, 4, 33, 32, 32);
        insn(w, OP_LOAD, 4, 40, 22);
        insn(w, OP_F_MUL, 4, 41, 40, 40);
        insn(w, OP_BRANCH, 102);
        insn(w, OP_LABEL, 102);
        insn(w, OP_PHI, 4, 50, 41, 101, 52, 103);
        insn(w, OP_F_ADD, 4, 51, 50, 41);
        insn(w, OP_LOOP_MERGE, 104, 103, 0);
        insn(w, OP_BRANCH, 103);
        insn(w, OP_LABEL, 103);
        insn(w, OP_F_MUL, 4, 52, 51, 51);
        insn(w, OP_BRANCH, 102);
        insn(w, OP_LABEL, 104);
        insn(w, OP_PHI, 4, 60, 41, 101, 41, 103);
        insn(w, OP_SELECT, 4, 61, 71, 60, 41);
        insn(w, OP_STORE, 21, 61);
        insn(w, OP_STORE, 21, 33);
        insn(w, OP_RETURN);
        insn(w, OP_FUNCTION_END);
        int[] words = new int[w.size()];
        for (int i = 0; i < w.size(); i++) {
            words[i] = w.get(i);
        }
        words[3] = 200;
        return words;
    }

    private static Set<Integer> relaxedTargets(int[] words) {
        Set<Integer> targets = new java.util.HashSet<>();
        for (int i = 5; i < words.length;) {
            int wc = words[i] >>> 16;
            int opcode = words[i] & 0xFFFF;
            if (opcode == OP_DECORATE && wc >= 3 && words[i + 2] == 31) {
                targets.add(words[i + 1]);
            }
            i += wc;
        }
        return targets;
    }

    @Test
    void decoratesColourArithmeticOnly() {
        SpirvRelaxedPrecision.Result result =
                SpirvRelaxedPrecision.relaxFragment(module(), Set.of(0));
        Set<Integer> relaxed = relaxedTargets(result.words());
        // Colour chain and the plain merge phi / select are relaxed.
        assertTrue(relaxed.contains(41), "colour FMul must be relaxed: " + relaxed);
        assertTrue(relaxed.contains(60), "merge phi must be relaxed: " + relaxed);
        assertTrue(relaxed.contains(61), "select must be relaxed: " + relaxed);
        // Depth-derived chain stays protected end to end.
        assertTrue(!relaxed.contains(32), "depth sample must not be relaxed");
        assertTrue(!relaxed.contains(33), "depth-derived FAdd must not be relaxed");
        // Loop accumulator and its update chain stay protected.
        assertTrue(!relaxed.contains(50), "loop phi must not be relaxed");
        assertTrue(!relaxed.contains(51), "accumulator update must not be relaxed");
        assertTrue(!relaxed.contains(52), "loop body on accumulator must not be relaxed");
        assertEquals(3, result.decorated());
    }

    @Test
    void withoutDepthBindingTheSampleChainIsColour() {
        // With no depth binding declared, the same sample chain is ordinary
        // colour data flow and its arithmetic is relaxed — the binding set is
        // what carries the protection, not the sampler shape.
        SpirvRelaxedPrecision.Result result =
                SpirvRelaxedPrecision.relaxFragment(module(), Set.of());
        Set<Integer> relaxed = relaxedTargets(result.words());
        assertTrue(relaxed.contains(33), "sample-derived FAdd relaxed without depth binding");
    }

    @Test
    void moduleWithoutEligibleArithmeticIsUnchanged() {
        int[] words = module();
        SpirvRelaxedPrecision.Result first =
                SpirvRelaxedPrecision.relaxFragment(words, Set.of(0));
        // Running the pass over its own output adds nothing new.
        SpirvRelaxedPrecision.Result second =
                SpirvRelaxedPrecision.relaxFragment(first.words(), Set.of(0));
        assertEquals(0, second.decorated());
        assertEquals(first.words().length, second.words().length);
    }
}
