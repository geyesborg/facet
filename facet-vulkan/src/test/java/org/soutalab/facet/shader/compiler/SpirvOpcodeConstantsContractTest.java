package org.soutalab.facet.shader.compiler;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.shader.PackPlanOptimizer;

import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Contract test pinning SPIR-V opcode, decoration, and built-in constants across
 * Facet's SPIR-V passes against the Khronos SPIRV-Headers core grammar
 * ({@code spirv.core.grammar.json}).
 *
 * <p>Guards against silent opcode drift (e.g., {@code OpFRem=140} vs {@code OpSMod=139},
 * {@code Decoration.RelaxedPrecision=0} vs {@code Component=31},
 * {@code OpVectorShuffle=79} vs {@code OpIEqual=170},
 * {@code OpDemoteToHelperInvocation=5380} vs {@code OpAtomicSMax=238}).
 */
class SpirvOpcodeConstantsContractTest {

    private static int readStaticInt(Class<?> cls, String fieldName) throws Exception {
        Field f = cls.getDeclaredField(fieldName);
        f.setAccessible(true);
        return f.getInt(null);
    }

    @Test
    void spirvRelaxedPrecisionConstantsMatchGrammar() throws Exception {
        assertEquals(79, readStaticInt(SpirvRelaxedPrecision.class, "OP_VECTOR_SHUFFLE"));
        assertEquals(115, readStaticInt(SpirvRelaxedPrecision.class, "OP_F_CONVERT"));
        assertEquals(127, readStaticInt(SpirvRelaxedPrecision.class, "OP_F_NEGATE"));
        assertEquals(129, readStaticInt(SpirvRelaxedPrecision.class, "OP_F_ADD"));
        assertEquals(131, readStaticInt(SpirvRelaxedPrecision.class, "OP_F_SUB"));
        assertEquals(133, readStaticInt(SpirvRelaxedPrecision.class, "OP_F_MUL"));
        assertEquals(136, readStaticInt(SpirvRelaxedPrecision.class, "OP_F_DIV"));
        assertEquals(140, readStaticInt(SpirvRelaxedPrecision.class, "OP_F_REM"));
        assertEquals(141, readStaticInt(SpirvRelaxedPrecision.class, "OP_F_MOD"));
        assertEquals(0, readStaticInt(SpirvRelaxedPrecision.class, "DECORATION_RELAXED_PRECISION"));
        assertEquals(15, readStaticInt(SpirvRelaxedPrecision.class, "BUILT_IN_FRAG_COORD"));
        assertEquals(22, readStaticInt(SpirvRelaxedPrecision.class, "BUILT_IN_FRAG_DEPTH"));
    }

    @Test
    void spirvFp16ConvertConstantsMatchGrammar() throws Exception {
        assertEquals(115, readStaticInt(SpirvFp16Convert.class, "OP_F_CONVERT"));
        assertEquals(127, readStaticInt(SpirvFp16Convert.class, "OP_F_NEGATE"));
        assertEquals(129, readStaticInt(SpirvFp16Convert.class, "OP_F_ADD"));
        assertEquals(131, readStaticInt(SpirvFp16Convert.class, "OP_F_SUB"));
        assertEquals(133, readStaticInt(SpirvFp16Convert.class, "OP_F_MUL"));
        assertEquals(136, readStaticInt(SpirvFp16Convert.class, "OP_F_DIV"));
        assertEquals(140, readStaticInt(SpirvFp16Convert.class, "OP_F_REM"));
        assertEquals(141, readStaticInt(SpirvFp16Convert.class, "OP_F_MOD"));
        assertEquals(0, readStaticInt(SpirvFp16Convert.class, "DECORATION_RELAXED_PRECISION"));
        assertEquals(15, readStaticInt(SpirvFp16Convert.class, "BUILT_IN_FRAG_COORD"));
        assertEquals(22, readStaticInt(SpirvFp16Convert.class, "BUILT_IN_FRAG_DEPTH"));
    }

    @Test
    void spirvClipCullTrimConstantsMatchGrammar() throws Exception {
        assertEquals(79, readStaticInt(SpirvClipCullTrim.class, "OP_VECTOR_SHUFFLE"));
        assertEquals(169, readStaticInt(SpirvClipCullTrim.class, "OP_SELECT"));
    }

    @Test
    void spirvFloat16AndRadvAndRelaxedPassesMatchGrammar() throws Exception {
        assertEquals(105, readStaticInt(SpirvFloat16Pass.class, "OP_IMAGE_QUERY_LOD"));
        assertEquals(109, readStaticInt(SpirvFloat16Pass.class, "OP_CONVERT_F_TO_U"));
        assertEquals(140, readStaticInt(SpirvFloat16Pass.class, "OP_F_REM"));

        assertEquals(105, readStaticInt(SpirvRadvFp16Pass.class, "OP_IMAGE_QUERY_LOD"));
        assertEquals(5380, readStaticInt(SpirvRadvFp16Pass.class, "OP_DEMOTE_TO_HELPER_INVOCATION"));

        assertEquals(18, readStaticInt(SpirvRelaxedPrecisionPass.class, "DEC_INVARIANT"));
        assertEquals(140, readStaticInt(SpirvRelaxedPrecisionPass.class, "OP_F_REM"));
    }

    @Test
    void packPlanOptimizerSpirvConstantsMatchGrammar() throws Exception {
        assertEquals(227, readStaticInt(PackPlanOptimizer.class, "OP_ATOMIC_FIRST"));
        assertEquals(242, readStaticInt(PackPlanOptimizer.class, "OP_ATOMIC_LAST"));
        assertEquals(5380, readStaticInt(PackPlanOptimizer.class, "OP_DEMOTE_TO_HELPER"));
    }
}
