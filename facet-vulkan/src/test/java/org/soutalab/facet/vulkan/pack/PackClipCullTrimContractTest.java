package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.shader.SpirvModuleBundle;
import org.soutalab.facet.shader.compiler.SpirvClipCullTrim;
import org.soutalab.facet.shader.features.PackCompilerCapabilities;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.lwjgl.vulkan.VK10.VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST;

/**
 * The clip/cull trim contract (PACK-GENERATION-CRASH-FIX-2026-11-29 section 2,
 * follow-up slice): a compiled module whose ClipDistance / CullDistance
 * declarations exceed the device limits may have its declared array lengths
 * rewritten smaller at the compiler seat - but only when reflection proves
 * every access to the built-in uses a constant index inside the smaller
 * size. The deaths and refusals this pins against
 * (PACK-CONFIRM4-LEG-VERDICTS-2026-11-29): both yardstick packs' shadow
 * programs declare clip 8 + cull 1 against a combined limit of 8, the
 * generation gate refuses them, and the packs end FAILED without ever
 * presenting. The trim is what lets a declaration that merely overstates
 * its use through; a declaration whose use cannot be bounded - a dynamic
 * index, a whole-block or whole-array copy - is left exactly as compiled
 * and the gate keeps refusing it. A full-range use cannot shrink either,
 * but it can still pass when the other built-in's declaration is removed
 * outright: a built-in the proof shows is never accessed at all, declared
 * in the struct-member form at the struct's tail, is eliminated rather
 * than floored at 1 - which is what the yardstick packs' shadow programs
 * need, since their clip use is genuinely 8 and only glslang's placeholder
 * cull member takes the combined declaration to 9.
 */
class PackClipCullTrimContractTest {

    // ------------------------------------------------------------------
    // Hand-assembled SPIR-V modules (the PackClipCullGateContractTest shape,
    // extended with function bodies that access the built-ins).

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
    private static final int OP_LOAD = 61;
    private static final int OP_STORE = 62;
    private static final int OP_ACCESS_CHAIN = 65;
    private static final int OP_RETURN = 253;
    private static final int OP_FUNCTION_END = 56;
    private static final int OP_CAPABILITY = 17;
    private static final int OP_MEMORY_MODEL = 14;
    private static final int OP_UNDEF = 1;
    private static final int OP_COMPOSITE_EXTRACT = 81;
    private static final int OP_DECORATE = 71;
    private static final int OP_MEMBER_DECORATE = 72;

    private static final int CAPABILITY_SHADER = 1;
    private static final int CAPABILITY_CLIP_DISTANCE = 32;
    private static final int CAPABILITY_CULL_DISTANCE = 33;
    private static final int DECORATION_BLOCK = 2;
    private static final int DECORATION_BUILT_IN = 11;
    private static final int BUILT_IN_CLIP_DISTANCE = 3;
    private static final int BUILT_IN_CULL_DISTANCE = 4;
    private static final int STORAGE_INPUT = 1;
    private static final int STORAGE_OUTPUT = 3;

    // Ids of the access-module builder.
    private static final int ID_FLOAT = 20;
    private static final int ID_INT = 21;
    private static final int ID_CLIP_LENGTH = 22;
    private static final int ID_CULL_LENGTH = 23;
    private static final int ID_VEC4 = 24;
    private static final int ID_MEMBER_CLIP = 25; // constant int 1
    private static final int ID_MEMBER_CULL = 26; // constant int 2
    private static final int ID_HALF = 27;        // constant float 0.5
    private static final int ID_VOID = 28;
    private static final int ID_FUNCTION_TYPE = 29;
    private static final int ID_PTR_STRUCT = 30;
    private static final int ID_PTR_FLOAT = 31;
    private static final int ID_PTR_INPUT_INT = 32;
    private static final int ID_PTR_ARRAY = 33;
    private static final int ID_STRUCT = 40;
    private static final int ID_CLIP_ARRAY = 41;
    private static final int ID_CULL_ARRAY = 42;
    private static final int ID_VAR_BLOCK = 10;
    private static final int ID_VAR_INPUT = 11;
    private static final int ID_INDEX_0 = 50; // constant ints 0..7 live at 50..57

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

        Asm entryPoint(int model, int entryId, int... interfaceIds) {
            words.add(((3 + 2 + interfaceIds.length) << 16) | 15);
            words.add(model);
            words.add(entryId);
            words.add(0x6E69616D); // "main"
            words.add(0);
            for (int id : interfaceIds) {
                words.add(id);
            }
            return this;
        }

        int[] build() {
            return words.stream().mapToInt(Integer::intValue).toArray();
        }
    }

    /**
     * The gl_PerVertex member form with a function body: one Output block
     * variable (members 1 = ClipDistance[clipLength], 2 =
     * CullDistance[cullLength]) plus an Input int variable the dynamic-index
     * bodies read. {@code body} emits the instructions between the label and
     * the return.
     */
    private static int[] accessModule(int clipLength, int cullLength, Consumer<Asm> body) {
        Asm asm = new Asm();
        asm.op(OP_CAPABILITY, CAPABILITY_SHADER);
        asm.op(OP_CAPABILITY, CAPABILITY_CLIP_DISTANCE);
        asm.op(OP_CAPABILITY, CAPABILITY_CULL_DISTANCE);
        asm.op(OP_MEMORY_MODEL, 0, 1);
        asm.entryPoint(0, 4, ID_VAR_BLOCK, ID_VAR_INPUT);
        asm.op(OP_DECORATE, ID_STRUCT, DECORATION_BLOCK);
        asm.op(OP_MEMBER_DECORATE, ID_STRUCT, 1, DECORATION_BUILT_IN, BUILT_IN_CLIP_DISTANCE);
        asm.op(OP_MEMBER_DECORATE, ID_STRUCT, 2, DECORATION_BUILT_IN, BUILT_IN_CULL_DISTANCE);
        asm.op(OP_TYPE_FLOAT, ID_FLOAT, 32);
        asm.op(OP_TYPE_INT, ID_INT, 32, 0);
        asm.op(OP_TYPE_VOID, ID_VOID);
        asm.op(OP_TYPE_FUNCTION, ID_FUNCTION_TYPE, ID_VOID);
        asm.op(OP_CONSTANT, ID_INT, ID_CLIP_LENGTH, clipLength);
        asm.op(OP_CONSTANT, ID_INT, ID_CULL_LENGTH, cullLength);
        asm.op(OP_CONSTANT, ID_INT, ID_MEMBER_CLIP, 1);
        asm.op(OP_CONSTANT, ID_INT, ID_MEMBER_CULL, 2);
        asm.op(OP_CONSTANT, ID_FLOAT, ID_HALF, 0x3F000000); // 0.5f
        for (int k = 0; k < 8; k++) {
            asm.op(OP_CONSTANT, ID_INT, ID_INDEX_0 + k, k);
        }
        asm.op(OP_TYPE_VECTOR, ID_VEC4, ID_FLOAT, 4);
        asm.op(OP_TYPE_ARRAY, ID_CLIP_ARRAY, ID_FLOAT, ID_CLIP_LENGTH);
        asm.op(OP_TYPE_ARRAY, ID_CULL_ARRAY, ID_FLOAT, ID_CULL_LENGTH);
        asm.op(OP_TYPE_STRUCT, ID_STRUCT, ID_VEC4, ID_CLIP_ARRAY, ID_CULL_ARRAY);
        asm.op(OP_TYPE_POINTER, ID_PTR_STRUCT, STORAGE_OUTPUT, ID_STRUCT);
        asm.op(OP_TYPE_POINTER, ID_PTR_FLOAT, STORAGE_OUTPUT, ID_FLOAT);
        asm.op(OP_TYPE_POINTER, ID_PTR_INPUT_INT, STORAGE_INPUT, ID_INT);
        asm.op(OP_TYPE_POINTER, ID_PTR_ARRAY, STORAGE_OUTPUT, ID_CLIP_ARRAY);
        asm.op(OP_VARIABLE, ID_PTR_STRUCT, ID_VAR_BLOCK, STORAGE_OUTPUT);
        asm.op(OP_VARIABLE, ID_PTR_INPUT_INT, ID_VAR_INPUT, STORAGE_INPUT);
        asm.op(OP_FUNCTION, ID_VOID, 4, 0, ID_FUNCTION_TYPE);
        asm.op(OP_LABEL, 60);
        body.accept(asm);
        asm.op(OP_RETURN);
        asm.op(OP_FUNCTION_END);
        return asm.build();
    }

    /** Stores to gl_ClipDistance[0..maxIndex] through one-step member chains. */
    private static Consumer<Asm> clipStores(int maxIndex) {
        return asm -> {
            for (int k = 0; k <= maxIndex; k++) {
                asm.op(OP_ACCESS_CHAIN, ID_PTR_FLOAT, 100 + k,
                        ID_VAR_BLOCK, ID_MEMBER_CLIP, ID_INDEX_0 + k);
                asm.op(OP_STORE, 100 + k, ID_HALF);
            }
        };
    }

    /** The standalone variable form with constant stores to the clip variable. */
    private static int[] standaloneAccessModule(int clipLength, int cullLength, int maxClipIndex) {
        Asm asm = new Asm();
        asm.op(OP_CAPABILITY, CAPABILITY_SHADER);
        asm.op(OP_CAPABILITY, CAPABILITY_CLIP_DISTANCE);
        asm.op(OP_CAPABILITY, CAPABILITY_CULL_DISTANCE);
        asm.op(OP_MEMORY_MODEL, 0, 1);
        asm.entryPoint(0, 4, ID_VAR_BLOCK, 11);
        asm.op(OP_DECORATE, ID_VAR_BLOCK, DECORATION_BUILT_IN, BUILT_IN_CLIP_DISTANCE);
        asm.op(OP_DECORATE, 11, DECORATION_BUILT_IN, BUILT_IN_CULL_DISTANCE);
        asm.op(OP_TYPE_FLOAT, ID_FLOAT, 32);
        asm.op(OP_TYPE_INT, ID_INT, 32, 0);
        asm.op(OP_TYPE_VOID, ID_VOID);
        asm.op(OP_TYPE_FUNCTION, ID_FUNCTION_TYPE, ID_VOID);
        asm.op(OP_CONSTANT, ID_INT, ID_CLIP_LENGTH, clipLength);
        asm.op(OP_CONSTANT, ID_INT, ID_CULL_LENGTH, cullLength);
        asm.op(OP_CONSTANT, ID_FLOAT, ID_HALF, 0x3F000000);
        for (int k = 0; k < 8; k++) {
            asm.op(OP_CONSTANT, ID_INT, ID_INDEX_0 + k, k);
        }
        asm.op(OP_TYPE_ARRAY, ID_CLIP_ARRAY, ID_FLOAT, ID_CLIP_LENGTH);
        asm.op(OP_TYPE_ARRAY, ID_CULL_ARRAY, ID_FLOAT, ID_CULL_LENGTH);
        asm.op(OP_TYPE_POINTER, ID_PTR_STRUCT, STORAGE_OUTPUT, ID_CLIP_ARRAY);
        asm.op(OP_TYPE_POINTER, ID_PTR_ARRAY, STORAGE_OUTPUT, ID_CULL_ARRAY);
        asm.op(OP_TYPE_POINTER, ID_PTR_FLOAT, STORAGE_OUTPUT, ID_FLOAT);
        asm.op(OP_VARIABLE, ID_PTR_STRUCT, ID_VAR_BLOCK, STORAGE_OUTPUT);
        asm.op(OP_VARIABLE, ID_PTR_ARRAY, 11, STORAGE_OUTPUT);
        asm.op(OP_FUNCTION, ID_VOID, 4, 0, ID_FUNCTION_TYPE);
        asm.op(OP_LABEL, 60);
        for (int k = 0; k <= maxClipIndex; k++) {
            asm.op(OP_ACCESS_CHAIN, ID_PTR_FLOAT, 100 + k, ID_VAR_BLOCK, ID_INDEX_0 + k);
            asm.op(OP_STORE, 100 + k, ID_HALF);
        }
        asm.op(OP_RETURN);
        asm.op(OP_FUNCTION_END);
        return asm.build();
    }

    /** A module that never touches clip/cull distances. */
    private static int[] plainModule() {
        Asm asm = new Asm();
        asm.op(OP_CAPABILITY, CAPABILITY_SHADER);
        asm.op(OP_MEMORY_MODEL, 0, 1);
        asm.entryPoint(0, 4);
        asm.op(OP_TYPE_FLOAT, ID_FLOAT, 32);
        return asm.build();
    }

    private static PackPipelineFactory.GraphicsRequest request(String cacheKey, int[] vertexWords) {
        return new PackPipelineFactory.GraphicsRequest(
                cacheKey, vertexWords, new int[0], null, 0L,
                List.of(), 0, null,
                true, true, false, VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST,
                org.soutalab.facet.core.shader.DepthCompareOp.DEFAULT);
    }

    private static void assertGateRejects(int[] words) {
        assertThrows(IllegalStateException.class, () -> PackPipelineFactory.validateClipCullUsage(
                request("shadow@2048x2048/1/126", words), true, true, 8, 8, 8));
    }

    private static void assertGateAccepts(int[] words) {
        assertDoesNotThrow(() -> PackPipelineFactory.validateClipCullUsage(
                request("shadow@2048x2048/1/126", words), true, true, 8, 8, 8));
    }

    // ------------------------------------------------------------------
    // The proof: what may shrink, and to what.

    @Test
    void aDeclarationNobodyAccessesIsEliminatedAndPassesTheGate() {
        int[] words = accessModule(8, 1, asm -> {
        });
        SpirvClipCullTrim.ModuleShape shape = SpirvClipCullTrim.analyze(words);
        assertEquals(8, shape.clipDeclared());
        assertEquals(1, shape.cullDeclared());
        assertEquals(0, shape.clipNeeded());
        assertEquals(0, shape.cullNeeded());
        assertTrue(shape.clipProvable());
        assertTrue(shape.cullProvable());
        assertTrue(shape.clipEliminable(),
                "a member-form declaration nobody accesses may be removed outright");
        assertTrue(shape.cullEliminable());
        assertGateRejects(words);

        int[] trimmed = SpirvClipCullTrim.trimModule(words, 8, 8, 8);
        assertNotSame(words, trimmed);
        SpirvReflection.ClipCullUsage usage = SpirvReflection.clipCullUsage(trimmed);
        assertEquals(0, usage.clipDistances(),
                "the gate's own reflection reads no clip declaration after elimination");
        assertEquals(0, usage.cullDistances());
        assertGateAccepts(trimmed);
    }

    @Test
    void constantStoresBoundTheTrimAtTheLargestTouchedIndex() {
        int[] words = accessModule(8, 1, clipStores(6));
        SpirvClipCullTrim.ModuleShape shape = SpirvClipCullTrim.analyze(words);
        assertEquals(7, shape.clipNeeded());
        assertEquals(0, shape.cullNeeded());
        assertTrue(shape.clipProvable());

        int[] trimmed = SpirvClipCullTrim.trimModule(words, 8, 8, 8);
        SpirvReflection.ClipCullUsage usage = SpirvReflection.clipCullUsage(trimmed);
        assertEquals(7, usage.clipDistances());
        assertEquals(0, usage.cullDistances(),
                "the never-accessed cull member is eliminated, not floored at 1");
        assertGateAccepts(trimmed);
    }

    @Test
    void aTwoStepChainThroughTheArrayPointerCountsItsElementIndex() {
        int[] words = accessModule(8, 1, asm -> {
            asm.op(OP_ACCESS_CHAIN, ID_PTR_ARRAY, 100, ID_VAR_BLOCK, ID_MEMBER_CLIP);
            asm.op(OP_ACCESS_CHAIN, ID_PTR_FLOAT, 101, 100, ID_INDEX_0 + 3);
            asm.op(OP_STORE, 101, ID_HALF);
        });
        SpirvClipCullTrim.ModuleShape shape = SpirvClipCullTrim.analyze(words);
        assertEquals(4, shape.clipNeeded());
        assertTrue(shape.clipProvable());
        int[] trimmed = SpirvClipCullTrim.trimModule(words, 8, 8, 8);
        assertEquals(4, SpirvReflection.clipCullUsage(trimmed).clipDistances());
    }

    @Test
    void theGeometryOuterArrayFormCountsOnlyTheElementIndex() {
        // gl_in form: the block variable is an array of structs; the vertex
        // index may be dynamic (it steps the outer array), the member index
        // is a constant, and the element index is the one that must be.
        Asm asm = new Asm();
        asm.op(OP_CAPABILITY, CAPABILITY_SHADER);
        asm.op(OP_CAPABILITY, CAPABILITY_CLIP_DISTANCE);
        asm.op(OP_CAPABILITY, CAPABILITY_CULL_DISTANCE);
        asm.op(OP_MEMORY_MODEL, 0, 1);
        asm.entryPoint(3, 4, 12, ID_VAR_INPUT); // Geometry
        asm.op(OP_DECORATE, ID_STRUCT, DECORATION_BLOCK);
        asm.op(OP_MEMBER_DECORATE, ID_STRUCT, 1, DECORATION_BUILT_IN, BUILT_IN_CLIP_DISTANCE);
        asm.op(OP_MEMBER_DECORATE, ID_STRUCT, 2, DECORATION_BUILT_IN, BUILT_IN_CULL_DISTANCE);
        asm.op(OP_TYPE_FLOAT, ID_FLOAT, 32);
        asm.op(OP_TYPE_INT, ID_INT, 32, 0);
        asm.op(OP_TYPE_VOID, ID_VOID);
        asm.op(OP_TYPE_FUNCTION, ID_FUNCTION_TYPE, ID_VOID);
        asm.op(OP_CONSTANT, ID_INT, ID_CLIP_LENGTH, 8);
        asm.op(OP_CONSTANT, ID_INT, ID_CULL_LENGTH, 1);
        asm.op(OP_CONSTANT, ID_INT, ID_MEMBER_CLIP, 1);
        asm.op(OP_CONSTANT, ID_INT, 64, 3); // the outer array's length
        asm.op(OP_CONSTANT, ID_FLOAT, ID_HALF, 0x3F000000);
        for (int k = 0; k < 8; k++) {
            asm.op(OP_CONSTANT, ID_INT, ID_INDEX_0 + k, k);
        }
        asm.op(OP_TYPE_VECTOR, ID_VEC4, ID_FLOAT, 4);
        asm.op(OP_TYPE_ARRAY, ID_CLIP_ARRAY, ID_FLOAT, ID_CLIP_LENGTH);
        asm.op(OP_TYPE_ARRAY, ID_CULL_ARRAY, ID_FLOAT, ID_CULL_LENGTH);
        asm.op(OP_TYPE_STRUCT, ID_STRUCT, ID_VEC4, ID_CLIP_ARRAY, ID_CULL_ARRAY);
        asm.op(OP_TYPE_ARRAY, 43, ID_STRUCT, 64);
        asm.op(OP_TYPE_POINTER, 34, STORAGE_INPUT, 43);
        asm.op(OP_TYPE_POINTER, ID_PTR_FLOAT, STORAGE_OUTPUT, ID_FLOAT);
        asm.op(OP_TYPE_POINTER, ID_PTR_INPUT_INT, STORAGE_INPUT, ID_INT);
        asm.op(OP_VARIABLE, 34, 12, STORAGE_INPUT);
        asm.op(OP_VARIABLE, ID_PTR_INPUT_INT, ID_VAR_INPUT, STORAGE_INPUT);
        asm.op(OP_FUNCTION, ID_VOID, 4, 0, ID_FUNCTION_TYPE);
        asm.op(OP_LABEL, 60);
        asm.op(OP_LOAD, ID_INT, 61, ID_VAR_INPUT);
        asm.op(OP_ACCESS_CHAIN, ID_PTR_FLOAT, 100, 12, 61, ID_MEMBER_CLIP, ID_INDEX_0 + 2);
        asm.op(OP_STORE, 100, ID_HALF);
        asm.op(OP_RETURN);
        asm.op(OP_FUNCTION_END);
        int[] words = asm.build();

        SpirvClipCullTrim.ModuleShape shape = SpirvClipCullTrim.analyze(words);
        assertEquals(8, shape.clipDeclared());
        assertEquals(3, shape.clipNeeded(),
                "the dynamic vertex index is free; the constant element index bounds the need");
        assertTrue(shape.clipProvable());
        int[] trimmed = SpirvClipCullTrim.trimModule(words, 8, 8, 8);
        assertEquals(3, SpirvReflection.clipCullUsage(trimmed).clipDistances());
    }

    @Test
    void theStandaloneVariableFormTrims() {
        int[] words = standaloneAccessModule(8, 1, 3);
        SpirvClipCullTrim.ModuleShape shape = SpirvClipCullTrim.analyze(words);
        assertEquals(8, shape.clipDeclared());
        assertEquals(4, shape.clipNeeded());
        int[] trimmed = SpirvClipCullTrim.trimModule(words, 8, 8, 8);
        SpirvReflection.ClipCullUsage usage = SpirvReflection.clipCullUsage(trimmed);
        assertEquals(4, usage.clipDistances());
        assertEquals(1, usage.cullDistances());
        assertGateAccepts(trimmed);
    }

    // ------------------------------------------------------------------
    // The refusals: shapes the proof cannot bound stay exactly as compiled.

    @Test
    void aDynamicElementIndexRefusesTheTrim() {
        int[] words = accessModule(8, 1, asm -> {
            asm.op(OP_LOAD, ID_INT, 61, ID_VAR_INPUT);
            asm.op(OP_ACCESS_CHAIN, ID_PTR_FLOAT, 100, ID_VAR_BLOCK, ID_MEMBER_CLIP, 61);
            asm.op(OP_STORE, 100, ID_HALF);
        });
        SpirvClipCullTrim.ModuleShape shape = SpirvClipCullTrim.analyze(words);
        assertTrue(!shape.clipProvable(), "a dynamic index is exactly what the proof cannot bound");
        // The refusal is per built-in: clip's declaration is left exactly as
        // compiled, while the cull member - proven never accessed on its own
        // proof - is still eliminated. What the gate refuses is a declaration
        // past the limits, and 8 + 0 is not past them.
        int[] trimmed = SpirvClipCullTrim.trimModule(words, 8, 8, 8);
        SpirvReflection.ClipCullUsage usage = SpirvReflection.clipCullUsage(trimmed);
        assertEquals(8, usage.clipDistances(), "the unproven clip declaration is never rewritten");
        assertEquals(0, usage.cullDistances());
        assertGateRejects(words);
    }

    @Test
    void aWholeBlockLoadRefusesTheTrim() {
        int[] words = accessModule(8, 1, asm -> asm.op(OP_LOAD, ID_STRUCT, 62, ID_VAR_BLOCK));
        assertTrue(!SpirvClipCullTrim.analyze(words).clipProvable());
        assertSame(words, SpirvClipCullTrim.trimModule(words, 8, 8, 8));
    }

    @Test
    void aWholeArrayLoadRefusesTheTrim() {
        int[] words = accessModule(8, 1, asm -> {
            asm.op(OP_ACCESS_CHAIN, ID_PTR_ARRAY, 100, ID_VAR_BLOCK, ID_MEMBER_CLIP);
            asm.op(OP_LOAD, ID_CLIP_ARRAY, 63, 100);
        });
        assertTrue(!SpirvClipCullTrim.analyze(words).clipProvable());
        // Clip stays exactly as declared; the untouched cull member is
        // eliminated on its own proof, as in the dynamic-index case.
        int[] trimmed = SpirvClipCullTrim.trimModule(words, 8, 8, 8);
        assertEquals(8, SpirvReflection.clipCullUsage(trimmed).clipDistances());
        assertEquals(0, SpirvReflection.clipCullUsage(trimmed).cullDistances());
    }

    @Test
    void aFullRangeClipUseFitsOnceTheUnusedCullMemberIsEliminated() {
        // The yardstick packs' shape (PACK-CONFIRM5-LEG-VERDICTS-2026-11-29):
        // every clip element is written - the injection writes all 8 planes
        // with literal indices - and the cull member is glslang's placeholder,
        // declared but never accessed. Clip's proven size is its declared
        // size and cannot shrink; the module fits the combined limit only
        // because the cull declaration is removed outright.
        int[] words = accessModule(8, 1, clipStores(7));
        SpirvClipCullTrim.ModuleShape shape = SpirvClipCullTrim.analyze(words);
        assertEquals(8, shape.clipNeeded());
        assertTrue(shape.clipProvable());
        assertTrue(!shape.clipEliminable(), "a fully used declaration is never removed");
        assertTrue(shape.cullEliminable());
        assertGateRejects(words);

        int[] trimmed = SpirvClipCullTrim.trimModule(words, 8, 8, 8);
        assertNotSame(words, trimmed);
        SpirvReflection.ClipCullUsage usage = SpirvReflection.clipCullUsage(trimmed);
        assertEquals(8, usage.clipDistances(), "the clip declaration is untouched");
        assertEquals(0, usage.cullDistances());
        assertGateAccepts(trimmed);
    }

    @Test
    void anAccessedCullDistanceIsNotEliminated() {
        // One constant store to gl_CullDistance[0]: the member is used, so
        // its declaration is real and the combined 8 + 1 stays over the
        // limit - the module is left for the gate to refuse.
        int[] words = accessModule(8, 1, asm -> {
            clipStores(7).accept(asm);
            asm.op(OP_ACCESS_CHAIN, ID_PTR_FLOAT, 108,
                    ID_VAR_BLOCK, ID_MEMBER_CULL, ID_INDEX_0);
            asm.op(OP_STORE, 108, ID_HALF);
        });
        SpirvClipCullTrim.ModuleShape shape = SpirvClipCullTrim.analyze(words);
        assertEquals(1, shape.cullNeeded());
        assertTrue(!shape.cullEliminable(), "an accessed member is never removed");
        assertSame(words, SpirvClipCullTrim.trimModule(words, 8, 8, 8));
        assertGateRejects(words);
    }

    @Test
    void aCullMemberThatIsNotTheStructTailIsNotEliminated() {
        // The same declarations with the member order swapped (cull at
        // index 1, clip at index 2): removing cull would renumber the clip
        // member, so elimination is refused even though cull is never
        // accessed, and the module stays over the limit.
        Asm asm = new Asm();
        asm.op(OP_CAPABILITY, CAPABILITY_SHADER);
        asm.op(OP_CAPABILITY, CAPABILITY_CLIP_DISTANCE);
        asm.op(OP_CAPABILITY, CAPABILITY_CULL_DISTANCE);
        asm.op(OP_MEMORY_MODEL, 0, 1);
        asm.entryPoint(0, 4, ID_VAR_BLOCK, ID_VAR_INPUT);
        asm.op(OP_DECORATE, ID_STRUCT, DECORATION_BLOCK);
        asm.op(OP_MEMBER_DECORATE, ID_STRUCT, 1, DECORATION_BUILT_IN, BUILT_IN_CULL_DISTANCE);
        asm.op(OP_MEMBER_DECORATE, ID_STRUCT, 2, DECORATION_BUILT_IN, BUILT_IN_CLIP_DISTANCE);
        asm.op(OP_TYPE_FLOAT, ID_FLOAT, 32);
        asm.op(OP_TYPE_INT, ID_INT, 32, 0);
        asm.op(OP_TYPE_VOID, ID_VOID);
        asm.op(OP_TYPE_FUNCTION, ID_FUNCTION_TYPE, ID_VOID);
        asm.op(OP_CONSTANT, ID_INT, ID_CLIP_LENGTH, 8);
        asm.op(OP_CONSTANT, ID_INT, ID_CULL_LENGTH, 1);
        asm.op(OP_CONSTANT, ID_INT, ID_MEMBER_CLIP, 2);
        asm.op(OP_CONSTANT, ID_INT, ID_MEMBER_CULL, 1);
        asm.op(OP_CONSTANT, ID_FLOAT, ID_HALF, 0x3F000000);
        for (int k = 0; k < 8; k++) {
            asm.op(OP_CONSTANT, ID_INT, ID_INDEX_0 + k, k);
        }
        asm.op(OP_TYPE_VECTOR, ID_VEC4, ID_FLOAT, 4);
        asm.op(OP_TYPE_ARRAY, ID_CLIP_ARRAY, ID_FLOAT, ID_CLIP_LENGTH);
        asm.op(OP_TYPE_ARRAY, ID_CULL_ARRAY, ID_FLOAT, ID_CULL_LENGTH);
        asm.op(OP_TYPE_STRUCT, ID_STRUCT, ID_VEC4, ID_CULL_ARRAY, ID_CLIP_ARRAY);
        asm.op(OP_TYPE_POINTER, ID_PTR_STRUCT, STORAGE_OUTPUT, ID_STRUCT);
        asm.op(OP_TYPE_POINTER, ID_PTR_FLOAT, STORAGE_OUTPUT, ID_FLOAT);
        asm.op(OP_TYPE_POINTER, ID_PTR_INPUT_INT, STORAGE_INPUT, ID_INT);
        asm.op(OP_VARIABLE, ID_PTR_STRUCT, ID_VAR_BLOCK, STORAGE_OUTPUT);
        asm.op(OP_VARIABLE, ID_PTR_INPUT_INT, ID_VAR_INPUT, STORAGE_INPUT);
        asm.op(OP_FUNCTION, ID_VOID, 4, 0, ID_FUNCTION_TYPE);
        asm.op(OP_LABEL, 60);
        clipStores(7).accept(asm);
        asm.op(OP_RETURN);
        asm.op(OP_FUNCTION_END);
        int[] words = asm.build();

        SpirvClipCullTrim.ModuleShape shape = SpirvClipCullTrim.analyze(words);
        assertEquals(8, shape.clipNeeded());
        assertEquals(0, shape.cullNeeded());
        assertTrue(!shape.cullEliminable(),
                "a member that is not the struct's tail cannot be removed");
        assertSame(words, SpirvClipCullTrim.trimModule(words, 8, 8, 8));
        assertGateRejects(words);
    }

    @Test
    void aWholeMemberExtractBlocksElimination() {
        // An extract that takes the cull member out of a block value as a
        // whole array records no element index - the needed size stays 0 -
        // but its literal member index would dangle past the end of the
        // shortened struct, so the member stays declared.
        int[] words = accessModule(8, 1, asm -> {
            clipStores(7).accept(asm);
            asm.op(OP_UNDEF, ID_STRUCT, 70);
            asm.op(OP_COMPOSITE_EXTRACT, ID_CULL_ARRAY, 71, 70, 2);
        });
        SpirvClipCullTrim.ModuleShape shape = SpirvClipCullTrim.analyze(words);
        assertEquals(0, shape.cullNeeded());
        assertTrue(shape.cullProvable());
        assertTrue(!shape.cullEliminable(),
                "a member spoken for as a whole value is never removed");
        assertSame(words, SpirvClipCullTrim.trimModule(words, 8, 8, 8));
        assertGateRejects(words);
    }

    @Test
    void aModuleWithoutClipCullIsUntouched() {
        int[] words = plainModule();
        SpirvClipCullTrim.ModuleShape shape = SpirvClipCullTrim.analyze(words);
        assertEquals(0, shape.clipDeclared());
        assertEquals(0, shape.cullDeclared());
        assertSame(words, SpirvClipCullTrim.trimModule(words, 8, 8, 8));
    }

    @Test
    void unreportedLimitsNeverTrim() {
        int[] words = accessModule(8, 1, asm -> {
        });
        assertSame(words, SpirvClipCullTrim.trimModule(words, 0, 0, 0));
    }

    // ------------------------------------------------------------------
    // The rewrite itself: a shared length constant is never edited.

    @Test
    void aSharedLengthConstantKeepsItsValueForTheOtherArray() {
        // A second, unrelated array type shares the clip array's length
        // constant (SPIR-V types are unique, so equal arrays share the
        // constant): trimming must repoint the built-in's array at a fresh
        // constant and leave the shared one - and the other array - intact.
        // The cull member is eliminated in the same pass; elimination
        // creates no ids, so the bound still grows by exactly the one
        // constant the shrink inserts.
        Asm asm = new Asm();
        asm.op(OP_CAPABILITY, CAPABILITY_SHADER);
        asm.op(OP_CAPABILITY, CAPABILITY_CLIP_DISTANCE);
        asm.op(OP_CAPABILITY, CAPABILITY_CULL_DISTANCE);
        asm.op(OP_MEMORY_MODEL, 0, 1);
        asm.entryPoint(0, 4, ID_VAR_BLOCK, ID_VAR_INPUT);
        asm.op(OP_DECORATE, ID_STRUCT, DECORATION_BLOCK);
        asm.op(OP_MEMBER_DECORATE, ID_STRUCT, 1, DECORATION_BUILT_IN, BUILT_IN_CLIP_DISTANCE);
        asm.op(OP_MEMBER_DECORATE, ID_STRUCT, 2, DECORATION_BUILT_IN, BUILT_IN_CULL_DISTANCE);
        asm.op(OP_TYPE_FLOAT, ID_FLOAT, 32);
        asm.op(OP_TYPE_INT, ID_INT, 32, 0);
        asm.op(OP_TYPE_VOID, ID_VOID);
        asm.op(OP_TYPE_FUNCTION, ID_FUNCTION_TYPE, ID_VOID);
        asm.op(OP_CONSTANT, ID_INT, ID_CLIP_LENGTH, 8);
        asm.op(OP_CONSTANT, ID_INT, ID_CULL_LENGTH, 1);
        asm.op(OP_CONSTANT, ID_INT, ID_MEMBER_CLIP, 1);
        asm.op(OP_CONSTANT, ID_INT, ID_MEMBER_CULL, 2);
        asm.op(OP_CONSTANT, ID_FLOAT, ID_HALF, 0x3F000000);
        for (int k = 0; k < 8; k++) {
            asm.op(OP_CONSTANT, ID_INT, ID_INDEX_0 + k, k);
        }
        asm.op(OP_TYPE_VECTOR, ID_VEC4, ID_FLOAT, 4);
        asm.op(OP_TYPE_ARRAY, ID_CLIP_ARRAY, ID_FLOAT, ID_CLIP_LENGTH);
        asm.op(OP_TYPE_ARRAY, ID_CULL_ARRAY, ID_FLOAT, ID_CULL_LENGTH);
        asm.op(OP_TYPE_ARRAY, 43, ID_FLOAT, ID_CLIP_LENGTH); // the unrelated array
        asm.op(OP_TYPE_STRUCT, ID_STRUCT, ID_VEC4, ID_CLIP_ARRAY, ID_CULL_ARRAY);
        asm.op(OP_TYPE_POINTER, ID_PTR_STRUCT, STORAGE_OUTPUT, ID_STRUCT);
        asm.op(OP_TYPE_POINTER, ID_PTR_FLOAT, STORAGE_OUTPUT, ID_FLOAT);
        asm.op(OP_TYPE_POINTER, ID_PTR_INPUT_INT, STORAGE_INPUT, ID_INT);
        asm.op(OP_VARIABLE, ID_PTR_STRUCT, ID_VAR_BLOCK, STORAGE_OUTPUT);
        asm.op(OP_VARIABLE, ID_PTR_INPUT_INT, ID_VAR_INPUT, STORAGE_INPUT);
        asm.op(OP_FUNCTION, ID_VOID, 4, 0, ID_FUNCTION_TYPE);
        asm.op(OP_LABEL, 60);
        clipStores(6).accept(asm);
        asm.op(OP_RETURN);
        asm.op(OP_FUNCTION_END);
        int[] shared = asm.build();

        int[] trimmed = SpirvClipCullTrim.trimModule(shared, 8, 8, 8);
        assertNotSame(shared, trimmed);
        assertEquals(8, constantValueOf(trimmed, arrayLengthId(trimmed, 43)),
                "the unrelated array still reads its original length");
        assertEquals(7, constantValueOf(trimmed, arrayLengthId(trimmed, ID_CLIP_ARRAY)),
                "the built-in's array was repointed at a fresh constant of the trimmed length");
        assertEquals(shared[3] + 1, trimmed[3],
                "the header bound grew by exactly the one inserted constant "
                        + "(the cull elimination beside it creates no ids)");
        assertEquals(0, SpirvReflection.clipCullUsage(trimmed).cullDistances());
    }

    private static int arrayLengthId(int[] words, int arrayTypeId) {
        int i = 5;
        while (i < words.length) {
            int wordCount = (words[i] >>> 16) & 0xFFFF;
            int opcode = words[i] & 0xFFFF;
            if (wordCount == 0) {
                break;
            }
            if (opcode == OP_TYPE_ARRAY && words[i + 1] == arrayTypeId) {
                return words[i + 3];
            }
            i += wordCount;
        }
        throw new AssertionError("array type " + arrayTypeId + " not found");
    }

    private static int constantValueOf(int[] words, int constantId) {
        int i = 5;
        while (i < words.length) {
            int wordCount = (words[i] >>> 16) & 0xFFFF;
            int opcode = words[i] & 0xFFFF;
            if (wordCount == 0) {
                break;
            }
            if (opcode == OP_CONSTANT && words[i + 2] == constantId) {
                return words[i + 3];
            }
            i += wordCount;
        }
        throw new AssertionError("constant " + constantId + " not found");
    }

    // ------------------------------------------------------------------
    // The bundle form: one target across stages, gate-shaped fit.

    @Test
    void theBundleTargetIsTheLargestProvenNeedAcrossStages() {
        int[] vertex = accessModule(8, 1, clipStores(4));
        int[] geometry = accessModule(8, 1, clipStores(6));
        SpirvModuleBundle bundle = new SpirvModuleBundle(vertex, plainModule(), geometry);
        SpirvModuleBundle trimmed = SpirvClipCullTrim.trim(bundle, 8, 8, 8);
        assertNotSame(bundle, trimmed);
        assertEquals(7, SpirvReflection.clipCullUsage(trimmed.vertexWords()).clipDistances(),
                "the vertex stage is trimmed to the bundle target, not its own smaller need");
        assertEquals(7, SpirvReflection.clipCullUsage(trimmed.geometryWords()).clipDistances());
        assertDoesNotThrow(() -> PackPipelineFactory.validateClipCullUsage(
                new PackPipelineFactory.GraphicsRequest(
                        "shadow@2048x2048/1/126", trimmed.vertexWords(), new int[0],
                        trimmed.geometryWords(), 0L, List.of(), 0, null,
                        true, true, false, VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST,
                        org.soutalab.facet.core.shader.DepthCompareOp.DEFAULT),
                true, true, 8, 8, 8));
    }

    @Test
    void aFragmentProofFailureBlocksTheBundleTrim() {
        int[] vertex = accessModule(8, 1, clipStores(4));
        // A fragment module declaring the built-ins and reading clip through
        // a dynamic index: its reads index the same interface, so the
        // built-in stays untrimmed in every stage.
        Asm asm = new Asm();
        asm.op(OP_CAPABILITY, CAPABILITY_SHADER);
        asm.op(OP_CAPABILITY, CAPABILITY_CLIP_DISTANCE);
        asm.op(OP_CAPABILITY, CAPABILITY_CULL_DISTANCE);
        asm.op(OP_MEMORY_MODEL, 0, 1);
        asm.entryPoint(4, 4, ID_VAR_BLOCK, ID_VAR_INPUT); // Fragment
        asm.op(OP_DECORATE, ID_VAR_BLOCK, DECORATION_BUILT_IN, BUILT_IN_CLIP_DISTANCE);
        asm.op(OP_DECORATE, 11, DECORATION_BUILT_IN, BUILT_IN_CULL_DISTANCE);
        asm.op(OP_TYPE_FLOAT, ID_FLOAT, 32);
        asm.op(OP_TYPE_INT, ID_INT, 32, 0);
        asm.op(OP_TYPE_VOID, ID_VOID);
        asm.op(OP_TYPE_FUNCTION, ID_FUNCTION_TYPE, ID_VOID);
        asm.op(OP_CONSTANT, ID_INT, ID_CLIP_LENGTH, 8);
        asm.op(OP_CONSTANT, ID_INT, ID_CULL_LENGTH, 1);
        asm.op(OP_TYPE_ARRAY, ID_CLIP_ARRAY, ID_FLOAT, ID_CLIP_LENGTH);
        asm.op(OP_TYPE_ARRAY, ID_CULL_ARRAY, ID_FLOAT, ID_CULL_LENGTH);
        asm.op(OP_TYPE_POINTER, ID_PTR_STRUCT, STORAGE_INPUT, ID_CLIP_ARRAY);
        asm.op(OP_TYPE_POINTER, ID_PTR_ARRAY, STORAGE_INPUT, ID_CULL_ARRAY);
        asm.op(OP_TYPE_POINTER, ID_PTR_FLOAT, STORAGE_INPUT, ID_FLOAT);
        asm.op(OP_TYPE_POINTER, ID_PTR_INPUT_INT, STORAGE_INPUT, ID_INT);
        asm.op(OP_VARIABLE, ID_PTR_STRUCT, ID_VAR_BLOCK, STORAGE_INPUT);
        asm.op(OP_VARIABLE, ID_PTR_ARRAY, 11, STORAGE_INPUT);
        asm.op(OP_VARIABLE, ID_PTR_INPUT_INT, ID_VAR_INPUT, STORAGE_INPUT);
        asm.op(OP_FUNCTION, ID_VOID, 4, 0, ID_FUNCTION_TYPE);
        asm.op(OP_LABEL, 60);
        asm.op(OP_LOAD, ID_INT, 61, ID_VAR_INPUT);
        asm.op(OP_ACCESS_CHAIN, ID_PTR_FLOAT, 100, ID_VAR_BLOCK, 61);
        asm.op(OP_LOAD, ID_FLOAT, 101, 100);
        asm.op(OP_RETURN);
        asm.op(OP_FUNCTION_END);
        int[] fragment = asm.build();

        SpirvModuleBundle bundle = new SpirvModuleBundle(vertex, fragment, null);
        assertSame(bundle, SpirvClipCullTrim.trim(bundle, 8, 8, 8));
    }

    @Test
    void theBundleEliminatesTheUnusedCullMemberInEveryStage() {
        int[] vertex = accessModule(8, 1, clipStores(7));
        int[] geometry = accessModule(8, 1, clipStores(5));
        SpirvModuleBundle bundle = new SpirvModuleBundle(vertex, plainModule(), geometry);
        SpirvModuleBundle trimmed = SpirvClipCullTrim.trim(bundle, 8, 8, 8);
        assertNotSame(bundle, trimmed);
        assertEquals(8, SpirvReflection.clipCullUsage(trimmed.vertexWords()).clipDistances(),
                "the bundle clip target is the largest proven need, so clip does not shrink");
        assertEquals(0, SpirvReflection.clipCullUsage(trimmed.vertexWords()).cullDistances());
        assertEquals(8, SpirvReflection.clipCullUsage(trimmed.geometryWords()).clipDistances());
        assertEquals(0, SpirvReflection.clipCullUsage(trimmed.geometryWords()).cullDistances());
        assertDoesNotThrow(() -> PackPipelineFactory.validateClipCullUsage(
                new PackPipelineFactory.GraphicsRequest(
                        "shadow@2048x2048/1/126", trimmed.vertexWords(), new int[0],
                        trimmed.geometryWords(), 0L, List.of(), 0, null,
                        true, true, false, VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST,
                        org.soutalab.facet.core.shader.DepthCompareOp.DEFAULT),
                true, true, 8, 8, 8));
    }

    @Test
    void aStandaloneCullDeclarationInTheFragmentBlocksBundleElimination() {
        // Elimination is a bundle-wide decision: the vertex stage's cull
        // member is removable on its own, but the fragment stage declares
        // cull in the standalone variable form, which elimination never
        // takes - so the built-in stays declared in every stage and the
        // combined 8 + 1 keeps failing the gate.
        int[] vertex = accessModule(8, 1, clipStores(7));
        assertTrue(SpirvClipCullTrim.analyze(vertex).cullEliminable());

        Asm asm = new Asm();
        asm.op(OP_CAPABILITY, CAPABILITY_SHADER);
        asm.op(OP_CAPABILITY, CAPABILITY_CLIP_DISTANCE);
        asm.op(OP_CAPABILITY, CAPABILITY_CULL_DISTANCE);
        asm.op(OP_MEMORY_MODEL, 0, 1);
        asm.entryPoint(4, 4, ID_VAR_BLOCK, 11); // Fragment
        asm.op(OP_DECORATE, ID_VAR_BLOCK, DECORATION_BUILT_IN, BUILT_IN_CLIP_DISTANCE);
        asm.op(OP_DECORATE, 11, DECORATION_BUILT_IN, BUILT_IN_CULL_DISTANCE);
        asm.op(OP_TYPE_FLOAT, ID_FLOAT, 32);
        asm.op(OP_TYPE_INT, ID_INT, 32, 0);
        asm.op(OP_TYPE_VOID, ID_VOID);
        asm.op(OP_TYPE_FUNCTION, ID_FUNCTION_TYPE, ID_VOID);
        asm.op(OP_CONSTANT, ID_INT, ID_CLIP_LENGTH, 8);
        asm.op(OP_CONSTANT, ID_INT, ID_CULL_LENGTH, 1);
        asm.op(OP_CONSTANT, ID_FLOAT, ID_HALF, 0x3F000000);
        for (int k = 0; k < 8; k++) {
            asm.op(OP_CONSTANT, ID_INT, ID_INDEX_0 + k, k);
        }
        asm.op(OP_TYPE_ARRAY, ID_CLIP_ARRAY, ID_FLOAT, ID_CLIP_LENGTH);
        asm.op(OP_TYPE_ARRAY, ID_CULL_ARRAY, ID_FLOAT, ID_CULL_LENGTH);
        asm.op(OP_TYPE_POINTER, ID_PTR_STRUCT, STORAGE_INPUT, ID_CLIP_ARRAY);
        asm.op(OP_TYPE_POINTER, ID_PTR_ARRAY, STORAGE_INPUT, ID_CULL_ARRAY);
        asm.op(OP_TYPE_POINTER, ID_PTR_FLOAT, STORAGE_INPUT, ID_FLOAT);
        asm.op(OP_VARIABLE, ID_PTR_STRUCT, ID_VAR_BLOCK, STORAGE_INPUT);
        asm.op(OP_VARIABLE, ID_PTR_ARRAY, 11, STORAGE_INPUT);
        asm.op(OP_FUNCTION, ID_VOID, 4, 0, ID_FUNCTION_TYPE);
        asm.op(OP_LABEL, 60);
        for (int k = 0; k < 8; k++) {
            asm.op(OP_ACCESS_CHAIN, ID_PTR_FLOAT, 100 + k, ID_VAR_BLOCK, ID_INDEX_0 + k);
            asm.op(OP_LOAD, ID_FLOAT, 110 + k, 100 + k);
        }
        asm.op(OP_RETURN);
        asm.op(OP_FUNCTION_END);
        int[] fragment = asm.build();
        SpirvClipCullTrim.ModuleShape fragmentShape = SpirvClipCullTrim.analyze(fragment);
        assertEquals(8, fragmentShape.clipNeeded());
        assertTrue(!fragmentShape.cullEliminable(),
                "the standalone variable form is never eliminated");

        SpirvModuleBundle bundle = new SpirvModuleBundle(vertex, fragment, null);
        assertSame(bundle, SpirvClipCullTrim.trim(bundle, 8, 8, 8));
    }

    // ------------------------------------------------------------------
    // The disabled-feature drop (FIX-ANDROID-TERRAIN7-2026-12-03): a device
    // created without the feature cannot serve the capability at all, so a
    // provably-unused declaration is dropped - member and capability
    // together - where the limits trim above keeps both.

    private static boolean declaresCapability(int[] words, int capability) {
        int i = 5;
        while (i < words.length) {
            int wordCount = (words[i] >>> 16) & 0xFFFF;
            int opcode = words[i] & 0xFFFF;
            if (wordCount == 0) {
                break;
            }
            if (opcode == OP_CAPABILITY && words[i + 1] == capability) {
                return true;
            }
            i += wordCount;
        }
        return false;
    }

    @Test
    void anUnusedClipDeclarationIsDroppedForADeviceWithoutTheFeature() {
        // The 11T shape: BSL's shadow program declares ClipDistance[1] it
        // never accesses, and the Mali device reports no native clip
        // distances, so the gate refused every pack frame. With both
        // features off, the drop removes both members and both capabilities.
        int[] vertex = accessModule(1, 1, asm -> {
        });
        SpirvModuleBundle bundle = new SpirvModuleBundle(vertex, plainModule(), null);
        assertThrows(IllegalStateException.class, () -> PackPipelineFactory.validateClipCullUsage(
                request("terrain:SHADOW_SOLID@x", vertex), false, false, 0, 0, 0),
                "before the drop the gate refuses the module on the disabled feature");

        SpirvModuleBundle dropped = SpirvClipCullTrim.dropDeclarationsForDisabledFeatures(
                bundle, false, false);
        assertNotSame(bundle, dropped);
        int[] out = dropped.vertexWords();
        assertTrue(!declaresCapability(out, CAPABILITY_CLIP_DISTANCE),
                "the ClipDistance capability goes with the member");
        assertTrue(!declaresCapability(out, CAPABILITY_CULL_DISTANCE),
                "the CullDistance capability goes with its member");
        SpirvReflection.ClipCullUsage usage = SpirvReflection.clipCullUsage(out);
        assertEquals(0, usage.clipDistances());
        assertTrue(!usage.usesClipDistance(), "the gate's reflection reads no clip use at all");
        assertEquals(0, usage.cullDistances());
        assertTrue(!usage.usesCullDistance());
        assertDoesNotThrow(() -> PackPipelineFactory.validateClipCullUsage(
                request("terrain:SHADOW_SOLID@x", out), false, false, 0, 0, 0),
                "after the drop the same gate, on the same device facts, accepts the module");
    }

    @Test
    void aTailClipMemberIsDroppedAloneWhenCullStaysEnabled() {
        // The swapped member order (cull at 1, clip at 2): the clip member
        // is the struct's tail, so it may go alone while the enabled cull
        // feature's member - now the last surviving member - keeps its
        // index and its capability.
        Asm asm = new Asm();
        asm.op(OP_CAPABILITY, CAPABILITY_SHADER);
        asm.op(OP_CAPABILITY, CAPABILITY_CLIP_DISTANCE);
        asm.op(OP_CAPABILITY, CAPABILITY_CULL_DISTANCE);
        asm.op(OP_MEMORY_MODEL, 0, 1);
        asm.entryPoint(0, 4, ID_VAR_BLOCK, ID_VAR_INPUT);
        asm.op(OP_DECORATE, ID_STRUCT, DECORATION_BLOCK);
        asm.op(OP_MEMBER_DECORATE, ID_STRUCT, 1, DECORATION_BUILT_IN, BUILT_IN_CULL_DISTANCE);
        asm.op(OP_MEMBER_DECORATE, ID_STRUCT, 2, DECORATION_BUILT_IN, BUILT_IN_CLIP_DISTANCE);
        asm.op(OP_TYPE_FLOAT, ID_FLOAT, 32);
        asm.op(OP_TYPE_INT, ID_INT, 32, 0);
        asm.op(OP_TYPE_VOID, ID_VOID);
        asm.op(OP_TYPE_FUNCTION, ID_FUNCTION_TYPE, ID_VOID);
        asm.op(OP_CONSTANT, ID_INT, ID_CLIP_LENGTH, 1);
        asm.op(OP_CONSTANT, ID_INT, ID_CULL_LENGTH, 1);
        asm.op(OP_CONSTANT, ID_INT, ID_MEMBER_CLIP, 2);
        asm.op(OP_CONSTANT, ID_INT, ID_MEMBER_CULL, 1);
        asm.op(OP_CONSTANT, ID_FLOAT, ID_HALF, 0x3F000000);
        asm.op(OP_TYPE_VECTOR, ID_VEC4, ID_FLOAT, 4);
        asm.op(OP_TYPE_ARRAY, ID_CLIP_ARRAY, ID_FLOAT, ID_CLIP_LENGTH);
        asm.op(OP_TYPE_ARRAY, ID_CULL_ARRAY, ID_FLOAT, ID_CULL_LENGTH);
        asm.op(OP_TYPE_STRUCT, ID_STRUCT, ID_VEC4, ID_CULL_ARRAY, ID_CLIP_ARRAY);
        asm.op(OP_TYPE_POINTER, ID_PTR_STRUCT, STORAGE_OUTPUT, ID_STRUCT);
        asm.op(OP_TYPE_POINTER, ID_PTR_FLOAT, STORAGE_OUTPUT, ID_FLOAT);
        asm.op(OP_TYPE_POINTER, ID_PTR_INPUT_INT, STORAGE_INPUT, ID_INT);
        asm.op(OP_VARIABLE, ID_PTR_STRUCT, ID_VAR_BLOCK, STORAGE_OUTPUT);
        asm.op(OP_VARIABLE, ID_PTR_INPUT_INT, ID_VAR_INPUT, STORAGE_INPUT);
        asm.op(OP_FUNCTION, ID_VOID, 4, 0, ID_FUNCTION_TYPE);
        asm.op(OP_LABEL, 60);
        asm.op(OP_RETURN);
        asm.op(OP_FUNCTION_END);
        int[] vertex = asm.build();
        SpirvModuleBundle bundle = new SpirvModuleBundle(vertex, plainModule(), null);

        SpirvModuleBundle dropped = SpirvClipCullTrim.dropDeclarationsForDisabledFeatures(
                bundle, false, true);
        assertNotSame(bundle, dropped);
        int[] out = dropped.vertexWords();
        assertTrue(!declaresCapability(out, CAPABILITY_CLIP_DISTANCE));
        assertTrue(declaresCapability(out, CAPABILITY_CULL_DISTANCE),
                "the enabled feature's capability stays");
        SpirvReflection.ClipCullUsage usage = SpirvReflection.clipCullUsage(out);
        assertEquals(0, usage.clipDistances());
        assertEquals(1, usage.cullDistances(), "the cull declaration is not the drop's business");
        assertDoesNotThrow(() -> PackPipelineFactory.validateClipCullUsage(
                request("terrain:SHADOW_SOLID@x", out), false, true, 0, 8, 8));
    }

    @Test
    void aNonTailClipMemberIsNotDroppedAlone() {
        // The usual gl_PerVertex order (clip at 1, cull at 2): with only the
        // clip feature off, removing the clip member would renumber the
        // surviving cull member, so nothing is dropped and the gate's
        // refusal stands - the drop never trades a renumbering for a pass.
        int[] vertex = accessModule(1, 1, asm -> {
        });
        SpirvModuleBundle bundle = new SpirvModuleBundle(vertex, plainModule(), null);
        assertSame(bundle, SpirvClipCullTrim.dropDeclarationsForDisabledFeatures(
                bundle, false, true));
    }

    @Test
    void anAccessedClipDeclarationIsNeverDropped() {
        int[] vertex = accessModule(1, 1, clipStores(0));
        SpirvModuleBundle bundle = new SpirvModuleBundle(vertex, plainModule(), null);
        assertSame(bundle, SpirvClipCullTrim.dropDeclarationsForDisabledFeatures(
                bundle, false, true));
        assertThrows(IllegalStateException.class, () -> PackPipelineFactory.validateClipCullUsage(
                request("terrain:SHADOW_SOLID@x", vertex), false, true, 0, 8, 8),
                "a program that genuinely clips keeps the gate's refusal on a clip-less device");
    }

    @Test
    void aStandaloneClipDeclarationIsNeverDropped() {
        // The standalone variable form is never eliminated, so even with no
        // accesses at all the declaration - and the gate's refusal - stands.
        Asm asm = new Asm();
        asm.op(OP_CAPABILITY, CAPABILITY_SHADER);
        asm.op(OP_CAPABILITY, CAPABILITY_CLIP_DISTANCE);
        asm.op(OP_MEMORY_MODEL, 0, 1);
        asm.entryPoint(0, 4, ID_VAR_BLOCK);
        asm.op(OP_DECORATE, ID_VAR_BLOCK, DECORATION_BUILT_IN, BUILT_IN_CLIP_DISTANCE);
        asm.op(OP_TYPE_FLOAT, ID_FLOAT, 32);
        asm.op(OP_TYPE_INT, ID_INT, 32, 0);
        asm.op(OP_TYPE_VOID, ID_VOID);
        asm.op(OP_TYPE_FUNCTION, ID_FUNCTION_TYPE, ID_VOID);
        asm.op(OP_CONSTANT, ID_INT, ID_CLIP_LENGTH, 1);
        asm.op(OP_TYPE_ARRAY, ID_CLIP_ARRAY, ID_FLOAT, ID_CLIP_LENGTH);
        asm.op(OP_TYPE_POINTER, ID_PTR_STRUCT, STORAGE_OUTPUT, ID_CLIP_ARRAY);
        asm.op(OP_VARIABLE, ID_PTR_STRUCT, ID_VAR_BLOCK, STORAGE_OUTPUT);
        asm.op(OP_FUNCTION, ID_VOID, 4, 0, ID_FUNCTION_TYPE);
        asm.op(OP_LABEL, 60);
        asm.op(OP_RETURN);
        asm.op(OP_FUNCTION_END);
        int[] vertex = asm.build();
        SpirvModuleBundle bundle = new SpirvModuleBundle(vertex, plainModule(), null);
        assertSame(bundle, SpirvClipCullTrim.dropDeclarationsForDisabledFeatures(
                bundle, false, true));
    }

    @Test
    void aBareCapabilityWithoutADeclarationIsDropped() {
        Asm asm = new Asm();
        asm.op(OP_CAPABILITY, CAPABILITY_SHADER);
        asm.op(OP_CAPABILITY, CAPABILITY_CLIP_DISTANCE);
        asm.op(OP_MEMORY_MODEL, 0, 1);
        asm.entryPoint(0, 4);
        asm.op(OP_TYPE_FLOAT, ID_FLOAT, 32);
        int[] vertex = asm.build();
        SpirvModuleBundle bundle = new SpirvModuleBundle(vertex, plainModule(), null);
        SpirvModuleBundle dropped = SpirvClipCullTrim.dropDeclarationsForDisabledFeatures(
                bundle, false, true);
        assertNotSame(bundle, dropped);
        assertTrue(!declaresCapability(dropped.vertexWords(), CAPABILITY_CLIP_DISTANCE));
        assertTrue(!SpirvReflection.clipCullUsage(dropped.vertexWords()).usesClipDistance());
    }

    @Test
    void enabledFeaturesNeverDrop() {
        int[] vertex = accessModule(1, 1, asm -> {
        });
        SpirvModuleBundle bundle = new SpirvModuleBundle(vertex, plainModule(), null);
        assertSame(bundle, SpirvClipCullTrim.dropDeclarationsForDisabledFeatures(
                bundle, true, true));
    }

    /**
     * The member form as shaderc actually emits it: ONE array type serves
     * both gl_PerVertex distance members (a single {@code float[N]} type for
     * ClipDistance[N] and CullDistance[N] alike), where
     * {@link #accessModule} hand-builds two distinct types. Same body
     * contract as accessModule: members 1 = ClipDistance, 2 = CullDistance.
     */
    private static int[] sharedAccessModule(int length, Consumer<Asm> body) {
        Asm asm = new Asm();
        asm.op(OP_CAPABILITY, CAPABILITY_SHADER);
        asm.op(OP_CAPABILITY, CAPABILITY_CLIP_DISTANCE);
        asm.op(OP_CAPABILITY, CAPABILITY_CULL_DISTANCE);
        asm.op(OP_MEMORY_MODEL, 0, 1);
        asm.entryPoint(0, 4, ID_VAR_BLOCK, ID_VAR_INPUT);
        asm.op(OP_DECORATE, ID_STRUCT, DECORATION_BLOCK);
        asm.op(OP_MEMBER_DECORATE, ID_STRUCT, 1, DECORATION_BUILT_IN, BUILT_IN_CLIP_DISTANCE);
        asm.op(OP_MEMBER_DECORATE, ID_STRUCT, 2, DECORATION_BUILT_IN, BUILT_IN_CULL_DISTANCE);
        asm.op(OP_TYPE_FLOAT, ID_FLOAT, 32);
        asm.op(OP_TYPE_INT, ID_INT, 32, 0);
        asm.op(OP_TYPE_VOID, ID_VOID);
        asm.op(OP_TYPE_FUNCTION, ID_FUNCTION_TYPE, ID_VOID);
        asm.op(OP_CONSTANT, ID_INT, ID_CLIP_LENGTH, length);
        asm.op(OP_CONSTANT, ID_INT, ID_MEMBER_CLIP, 1);
        asm.op(OP_CONSTANT, ID_INT, ID_MEMBER_CULL, 2);
        asm.op(OP_CONSTANT, ID_FLOAT, ID_HALF, 0x3F000000); // 0.5f
        for (int k = 0; k < 8; k++) {
            asm.op(OP_CONSTANT, ID_INT, ID_INDEX_0 + k, k);
        }
        asm.op(OP_TYPE_VECTOR, ID_VEC4, ID_FLOAT, 4);
        asm.op(OP_TYPE_ARRAY, ID_CLIP_ARRAY, ID_FLOAT, ID_CLIP_LENGTH);
        asm.op(OP_TYPE_STRUCT, ID_STRUCT, ID_VEC4, ID_CLIP_ARRAY, ID_CLIP_ARRAY);
        asm.op(OP_TYPE_POINTER, ID_PTR_STRUCT, STORAGE_OUTPUT, ID_STRUCT);
        asm.op(OP_TYPE_POINTER, ID_PTR_FLOAT, STORAGE_OUTPUT, ID_FLOAT);
        asm.op(OP_TYPE_POINTER, ID_PTR_INPUT_INT, STORAGE_INPUT, ID_INT);
        asm.op(OP_VARIABLE, ID_PTR_STRUCT, ID_VAR_BLOCK, STORAGE_OUTPUT);
        asm.op(OP_VARIABLE, ID_PTR_INPUT_INT, ID_VAR_INPUT, STORAGE_INPUT);
        asm.op(OP_FUNCTION, ID_VOID, 4, 0, ID_FUNCTION_TYPE);
        asm.op(OP_LABEL, 60);
        body.accept(asm);
        asm.op(OP_RETURN);
        asm.op(OP_FUNCTION_END);
        return asm.build();
    }

    @Test
    void aSharedArrayTypeDeclarationNobodyAccessesIsDropped() {
        // The terrain shape on the 11T (FIX-ANDROID-LAYER8-2026-12-03):
        // shaderc's shared float[1] made the proof fail both built-ins over
        // the one array type, so no terrain program's declaration ever
        // dropped and the gate refused the pack's terrain on every frame.
        // The members are removable without touching the shared type - the
        // type is simply left unreferenced - so the drop now clears both.
        int[] vertex = sharedAccessModule(1, asm -> {
        });
        SpirvClipCullTrim.ModuleShape shape = SpirvClipCullTrim.analyze(vertex);
        assertEquals(1, shape.clipDeclared());
        assertEquals(1, shape.cullDeclared());
        assertTrue(shape.clipProvable(),
                "a type shared with the other distance built-in no longer fails the proof");
        assertTrue(shape.cullProvable());
        SpirvModuleBundle bundle = new SpirvModuleBundle(vertex, plainModule(), null);
        SpirvModuleBundle dropped = SpirvClipCullTrim.dropDeclarationsForDisabledFeatures(
                bundle, false, false);
        assertNotSame(bundle, dropped);
        int[] out = dropped.vertexWords();
        assertTrue(!declaresCapability(out, CAPABILITY_CLIP_DISTANCE));
        assertTrue(!declaresCapability(out, CAPABILITY_CULL_DISTANCE));
        SpirvReflection.ClipCullUsage usage = SpirvReflection.clipCullUsage(out);
        assertEquals(0, usage.clipDistances());
        assertEquals(0, usage.cullDistances());
        assertDoesNotThrow(() -> PackPipelineFactory.validateClipCullUsage(
                request("terrain:SHADOW_SOLID@x", out), false, false, 0, 0, 0),
                "after the drop the gate accepts the terrain module on the clip-less device");
    }

    @Test
    void aSharedArrayTypeAccessIsChargedToTheMemberItSelects() {
        // A store through the clip member's chain charges clip alone, even
        // though the array type is shared: clip keeps its declaration at
        // full size (the gate's refusal on a clip-less device stands), the
        // untouched cull member drops alone as the struct's tail, and the
        // limits trim never repoints the shared type to a smaller length
        // the surviving member would then read as its own size.
        int[] vertex = sharedAccessModule(8, clipStores(0));
        SpirvClipCullTrim.ModuleShape shape = SpirvClipCullTrim.analyze(vertex);
        assertEquals(1, shape.clipNeeded());
        assertEquals(0, shape.cullNeeded());
        assertTrue(shape.clipProvable());
        assertTrue(shape.cullProvable());
        SpirvModuleBundle bundle = new SpirvModuleBundle(vertex, plainModule(), null);
        SpirvModuleBundle dropped = SpirvClipCullTrim.dropDeclarationsForDisabledFeatures(
                bundle, false, false);
        assertNotSame(bundle, dropped);
        SpirvReflection.ClipCullUsage usage = SpirvReflection.clipCullUsage(dropped.vertexWords());
        assertEquals(8, usage.clipDistances(),
                "the accessed member's declaration stands at its declared size");
        assertEquals(0, usage.cullDistances(), "the untouched tail member drops alone");
        int[] trimmed = SpirvClipCullTrim.trimModule(vertex, 8, 8, 8);
        SpirvReflection.ClipCullUsage trimmedUsage = SpirvReflection.clipCullUsage(trimmed);
        assertEquals(8, trimmedUsage.clipDistances(),
                "the limits trim must not shrink the shared array type");
        assertEquals(0, trimmedUsage.cullDistances());
    }

    // ------------------------------------------------------------------
    // The capabilities channel: the floor the default trim targets.

    @Test
    void theCapabilitiesCarryTheClipCullFeatureBitsBesideTheLimits() {
        PackCompilerCapabilities caps = PackCompilerCapabilities.DEFAULT_VULKAN_13;
        assertTrue(caps.clipDistanceSupported(),
                "the spec-floor default keeps the pre-existing behaviour");
        assertTrue(caps.cullDistanceSupported());
        PackCompilerCapabilities device = PackCompilerCapabilities.forDevice(
                true, 0, 0, 0, false, false);
        assertEquals(0, device.maxClipDistances());
        assertTrue(!device.clipDistanceSupported());
        assertTrue(!device.cullDistanceSupported());
        PackCompilerCapabilities limited = device.withClipCullLimits(8, 8, 8);
        assertEquals(8, limited.maxClipDistances());
        assertTrue(!limited.clipDistanceSupported(),
                "carrying a device's limits must not revive its disabled features");
        PackCompilerCapabilities featured = caps.withClipCullFeatures(false, true);
        assertTrue(!featured.clipDistanceSupported());
        assertTrue(featured.cullDistanceSupported());
        assertEquals(8, featured.maxClipDistances(),
                "carrying a device's features changes nothing else");
    }

    @Test
    void theDefaultCapabilitiesCarryTheSpecFloorLimits() {
        PackCompilerCapabilities caps = PackCompilerCapabilities.DEFAULT_VULKAN_13;
        assertEquals(8, caps.maxClipDistances());
        assertEquals(8, caps.maxCullDistances());
        assertEquals(8, caps.maxCombinedClipAndCullDistances());
        PackCompilerCapabilities device = caps.withClipCullLimits(8, 8, 16);
        assertEquals(16, device.maxCombinedClipAndCullDistances());
        assertEquals(caps.supportsGeometryShader(), device.supportsGeometryShader(),
                "carrying device limits changes nothing else");
    }
}
