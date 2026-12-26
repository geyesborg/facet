package org.soutalab.facet.shader.compiler;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A gl_PerVertex-shaped struct whose clip/cull members nobody accesses is
 * eliminable only while no instruction builds a value of that struct
 * wholesale: an {@code OpCompositeConstruct} / {@code OpConstantComposite}
 * constituent count would keep naming the removed members. The eligibility
 * walk now answers "does this struct carry clip or cull" with a plain loop
 * over the member map instead of a stream {@code anyMatch}; these tests pin
 * that verdict through {@link SpirvClipCullTrim#analyze} for every shape the
 * walk distinguishes.
 */
class SpirvClipCullTrimWholesaleBuiltContractTest {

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
    private static final int OP_CONSTANT_COMPOSITE = 44;
    private static final int OP_VARIABLE = 59;
    private static final int OP_FUNCTION = 54;
    private static final int OP_COMPOSITE_CONSTRUCT = 80;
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
    private static final int ID_PLAIN_STRUCT = 43;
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
            int[] out = new int[words.size()];
            for (int i = 0; i < out.length; i++) {
                out[i] = words.get(i);
            }
            return out;
        }
    }

    /**
     * The unused gl_PerVertex member form, plus one extra instruction inside
     * the function body ({@code extraOpcode} 0 for none) building a value of
     * {@code builtType} wholesale.
     */
    private static int[] module(int extraOpcode, int builtType, boolean truncated) {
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
        asm.op(OP_TYPE_STRUCT, ID_PLAIN_STRUCT, ID_VEC4, ID_FLOAT);
        asm.op(OP_TYPE_POINTER, ID_PTR_STRUCT, STORAGE_OUTPUT, ID_STRUCT);
        asm.op(OP_VARIABLE, ID_PTR_STRUCT, ID_VAR_BLOCK, STORAGE_OUTPUT);
        asm.op(OP_FUNCTION, ID_VOID, 4, 0, ID_FUNCTION_TYPE);
        asm.op(OP_LABEL, 60);
        if (extraOpcode != 0 && truncated) {
            // Result type only, no result id: below the walk's word-count
            // floor, so it must not count as a wholesale build.
            asm.op(extraOpcode, builtType);
        } else if (extraOpcode != 0) {
            asm.op(extraOpcode, builtType, 61, 62, 63, 64);
        }
        asm.op(OP_RETURN);
        asm.op(OP_FUNCTION_END);
        return asm.build();
    }

    private static void assertProvenUnused(SpirvClipCullTrim.ModuleShape shape) {
        assertEquals(8, shape.clipDeclared());
        assertEquals(1, shape.cullDeclared());
        assertTrue(shape.clipProvable());
        assertTrue(shape.cullProvable());
        assertEquals(0, shape.clipNeeded());
        assertEquals(0, shape.cullNeeded());
    }

    @Test
    void unusedMembersAreEliminableWhenNothingBuildsTheStruct() {
        SpirvClipCullTrim.ModuleShape shape =
                SpirvClipCullTrim.analyze(module(0, 0, false));
        assertProvenUnused(shape);
        assertTrue(shape.clipEliminable());
        assertTrue(shape.cullEliminable());
    }

    @Test
    void aCompositeConstructOfTheStructVetoesElimination() {
        SpirvClipCullTrim.ModuleShape shape = SpirvClipCullTrim.analyze(
                module(OP_COMPOSITE_CONSTRUCT, ID_STRUCT, false));
        assertProvenUnused(shape);
        assertFalse(shape.clipEliminable(),
                "a wholesale-built struct keeps its clip member");
        assertFalse(shape.cullEliminable(),
                "a wholesale-built struct keeps its cull member");
    }

    @Test
    void aConstantCompositeOfTheStructVetoesElimination() {
        SpirvClipCullTrim.ModuleShape shape = SpirvClipCullTrim.analyze(
                module(OP_CONSTANT_COMPOSITE, ID_STRUCT, false));
        assertProvenUnused(shape);
        assertFalse(shape.clipEliminable());
        assertFalse(shape.cullEliminable());
    }

    @Test
    void buildingAStructWithoutClipOrCullMembersDoesNotVeto() {
        SpirvClipCullTrim.ModuleShape shape = SpirvClipCullTrim.analyze(
                module(OP_COMPOSITE_CONSTRUCT, ID_PLAIN_STRUCT, false));
        assertProvenUnused(shape);
        assertTrue(shape.clipEliminable());
        assertTrue(shape.cullEliminable());
    }

    @Test
    void aTruncatedConstructBelowTheWordCountFloorDoesNotVeto() {
        SpirvClipCullTrim.ModuleShape shape = SpirvClipCullTrim.analyze(
                module(OP_COMPOSITE_CONSTRUCT, ID_STRUCT, true));
        assertProvenUnused(shape);
        assertTrue(shape.clipEliminable());
        assertTrue(shape.cullEliminable());
    }
}
