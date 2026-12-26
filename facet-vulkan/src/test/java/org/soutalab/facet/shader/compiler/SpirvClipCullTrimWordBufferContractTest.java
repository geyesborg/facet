package org.soutalab.facet.shader.compiler;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.shader.SpirvModuleBundle;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The member-removal and capability-strip walks in {@link SpirvClipCullTrim}
 * copy a whole SPIR-V module word by word; both now write into a plain
 * {@code int[]} buffer instead of a boxed {@code List<Integer>} that a stream
 * then unboxed. These tests pin the exact output words of both walks through
 * the public entry points, so the buffer change cannot shift, drop, or pad a
 * word.
 */
class SpirvClipCullTrimWordBufferContractTest {

    private static final int OP_CAPABILITY = 17;
    private static final int OP_MEMORY_MODEL = 14;
    private static final int OP_TYPE_FLOAT = 22;
    private static final int OP_TYPE_INT = 21;
    private static final int OP_TYPE_VECTOR = 23;
    private static final int OP_TYPE_ARRAY = 28;
    private static final int OP_TYPE_STRUCT = 30;
    private static final int OP_TYPE_POINTER = 32;
    private static final int OP_TYPE_VOID = 19;
    private static final int OP_TYPE_FUNCTION = 33;
    private static final int OP_CONSTANT = 43;
    private static final int OP_VARIABLE = 59;
    private static final int OP_FUNCTION = 54;
    private static final int OP_LABEL = 248;
    private static final int OP_RETURN = 253;
    private static final int OP_FUNCTION_END = 56;
    private static final int OP_DECORATE = 71;
    private static final int OP_MEMBER_DECORATE = 72;

    private static final int CAPABILITY_SHADER = 1;
    private static final int CAPABILITY_CLIP_DISTANCE = 32;
    private static final int CAPABILITY_CULL_DISTANCE = 33;
    private static final int DECORATION_BLOCK = 2;
    private static final int DECORATION_BUILT_IN = 11;
    private static final int BUILT_IN_CLIP_DISTANCE = 3;
    private static final int BUILT_IN_CULL_DISTANCE = 4;
    private static final int STORAGE_OUTPUT = 3;

    private static final int ID_FLOAT = 20;
    private static final int ID_INT = 21;
    private static final int ID_CLIP_LENGTH = 22;
    private static final int ID_CULL_LENGTH = 23;
    private static final int ID_VEC4 = 24;
    private static final int ID_VOID = 28;
    private static final int ID_FUNCTION_TYPE = 29;
    private static final int ID_PTR_STRUCT = 30;
    private static final int ID_STRUCT = 40;
    private static final int ID_CLIP_ARRAY = 41;
    private static final int ID_CULL_ARRAY = 42;
    private static final int ID_VAR_BLOCK = 10;

    private static final class Asm {
        private final List<Integer> words = new ArrayList<>(
                List.of(0x07230203, 0x00010300, 0, 1000, 0));

        Asm op(int opcode, int... operands) {
            words.add(((operands.length + 1) << 16) | opcode);
            for (int operand : operands) {
                words.add(operand);
            }
            return this;
        }

        Asm entryPoint() {
            words.add((5 << 16) | 15);
            words.add(0);
            words.add(4);
            words.add(0x6E69616D); // "main"
            words.add(0);
            return this;
        }

        int[] build() {
            return words.stream().mapToInt(Integer::intValue).toArray();
        }
    }

    /** The gl_PerVertex member form nobody accesses: clip and cull are both eliminable. */
    private static int[] unusedModule() {
        Asm asm = new Asm();
        asm.op(OP_CAPABILITY, CAPABILITY_SHADER);
        asm.op(OP_CAPABILITY, CAPABILITY_CLIP_DISTANCE);
        asm.op(OP_CAPABILITY, CAPABILITY_CULL_DISTANCE);
        asm.op(OP_MEMORY_MODEL, 0, 1);
        asm.entryPoint();
        asm.op(OP_DECORATE, ID_STRUCT, DECORATION_BLOCK);
        asm.op(OP_MEMBER_DECORATE, ID_STRUCT, 1, DECORATION_BUILT_IN, BUILT_IN_CLIP_DISTANCE);
        asm.op(OP_MEMBER_DECORATE, ID_STRUCT, 2, DECORATION_BUILT_IN, BUILT_IN_CULL_DISTANCE);
        asm.op(OP_TYPE_FLOAT, ID_FLOAT, 32);
        asm.op(OP_TYPE_INT, ID_INT, 32, 0);
        asm.op(OP_TYPE_VOID, ID_VOID);
        asm.op(OP_TYPE_FUNCTION, ID_FUNCTION_TYPE, ID_VOID);
        asm.op(OP_CONSTANT, ID_INT, ID_CLIP_LENGTH, 8);
        asm.op(OP_CONSTANT, ID_INT, ID_CULL_LENGTH, 1);
        asm.op(OP_TYPE_VECTOR, ID_VEC4, ID_FLOAT, 4);
        asm.op(OP_TYPE_ARRAY, ID_CLIP_ARRAY, ID_FLOAT, ID_CLIP_LENGTH);
        asm.op(OP_TYPE_ARRAY, ID_CULL_ARRAY, ID_FLOAT, ID_CULL_LENGTH);
        asm.op(OP_TYPE_STRUCT, ID_STRUCT, ID_VEC4, ID_CLIP_ARRAY, ID_CULL_ARRAY);
        asm.op(OP_TYPE_POINTER, ID_PTR_STRUCT, STORAGE_OUTPUT, ID_STRUCT);
        asm.op(OP_VARIABLE, ID_PTR_STRUCT, ID_VAR_BLOCK, STORAGE_OUTPUT);
        asm.op(OP_FUNCTION, ID_VOID, 4, 0, ID_FUNCTION_TYPE);
        asm.op(OP_LABEL, 60);
        asm.op(OP_RETURN);
        asm.op(OP_FUNCTION_END);
        return asm.build();
    }

    /** A fragment stage that declares no clip/cull at all. */
    private static int[] plainModule() {
        Asm asm = new Asm();
        asm.op(OP_CAPABILITY, CAPABILITY_SHADER);
        asm.op(OP_MEMORY_MODEL, 0, 1);
        asm.entryPoint();
        asm.op(OP_TYPE_FLOAT, ID_FLOAT, 32);
        return asm.build();
    }

    private static boolean declaresCapability(int[] words, int capability) {
        int i = 5;
        while (i < words.length) {
            int wordCount = (words[i] >>> 16) & 0xFFFF;
            if (wordCount == 0) {
                return false;
            }
            if ((words[i] & 0xFFFF) == OP_CAPABILITY && words[i + 1] == capability) {
                return true;
            }
            i += wordCount;
        }
        return false;
    }

    @Test
    void eliminationCopiesEverySurvivingWordExactly() {
        int[] words = unusedModule();
        int[] trimmed = SpirvClipCullTrim.trimModule(words, 8, 8, 8);
        assertNotSame(words, trimmed);
        // Two 5-word member decorations and the two struct member words go;
        // nothing else moves, and no padding word trails the copy.
        assertEquals(words.length - 12, trimmed.length);
        assertArrayEquals(Arrays.copyOf(words, 5), Arrays.copyOf(trimmed, 5),
                "the header is copied verbatim");
        SpirvClipCullTrim.ModuleShape shape = SpirvClipCullTrim.analyze(trimmed);
        assertEquals(0, shape.clipDeclared());
        assertEquals(0, shape.cullDeclared());
        assertTrue(declaresCapability(trimmed, CAPABILITY_CLIP_DISTANCE),
                "the limits trim keeps the capabilities; only the members go");
        assertEquals((1 << 16) | OP_FUNCTION_END, trimmed[trimmed.length - 1],
                "the last word is the function end, not buffer padding");
    }

    @Test
    void disabledFeatureDropStripsMembersAndCapabilitiesExactly() {
        int[] vertex = unusedModule();
        SpirvModuleBundle bundle = new SpirvModuleBundle(vertex, plainModule(), null);
        SpirvModuleBundle dropped = SpirvClipCullTrim.dropDeclarationsForDisabledFeatures(
                bundle, false, false);
        assertNotSame(bundle, dropped);
        int[] out = dropped.vertexWords();
        // The elimination above (-12) plus the two 2-word capability
        // instructions the strip walk then removes.
        assertEquals(vertex.length - 16, out.length);
        assertFalse(declaresCapability(out, CAPABILITY_CLIP_DISTANCE));
        assertFalse(declaresCapability(out, CAPABILITY_CULL_DISTANCE));
        assertTrue(declaresCapability(out, CAPABILITY_SHADER),
                "the shader capability is not the drop's business");
        assertEquals((1 << 16) | OP_FUNCTION_END, out[out.length - 1]);
    }

    @Test
    void aModuleWithNothingToDropIsReturnedUntouched() {
        int[] words = unusedModule();
        SpirvModuleBundle bundle = new SpirvModuleBundle(words, plainModule(), null);
        assertSame(bundle, SpirvClipCullTrim.dropDeclarationsForDisabledFeatures(
                bundle, true, true));
        assertSame(words, SpirvClipCullTrim.trimModule(words, 0, 0, 0),
                "unreported limits never trim");
    }
}
