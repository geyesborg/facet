package org.soutalab.facet.shader.compiler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.Set;

import org.junit.jupiter.api.Test;

/**
 * The array-suffix strip in {@code resolveTarget} runs over a pattern
 * compiled once instead of recompiling the constant on every declaration
 * of the {@code FacetModUniforms} block. The ruling is unchanged: only a
 * single trailing {@code [...]} group comes off, so multi-dimension,
 * nested, unterminated and non-trailing brackets keep missing the member
 * name exactly as they did.
 */
class SpirvStateFoldPassArraySuffixPatternContractTest {

    private static String block(String declarations) {
        return "layout(binding = 3, std140) uniform FacetModUniforms { " + declarations + " };";
    }

    @Test
    void singleTrailingArraySuffixStillResolves() {
        SpirvStateFoldPass.FoldTarget target = SpirvStateFoldPass.resolveTarget(
                block("float rainStrength; float wetness[2]; float thunderStrength[];"
                        + " float nightVision[ 2 + 1 ];"),
                Set.of("wetness", "thunderStrength", "nightVision"));
        assertEquals(3, target.binding());
        assertEquals(Set.of(1, 2, 3), target.memberIndices());
    }

    @Test
    void onlyOneSuffixGroupComesOff() {
        // [2][3] strips only [3], leaving wetness[2]; [[2]] and the
        // unterminated / non-trailing forms strip nothing. All miss.
        assertNull(SpirvStateFoldPass.resolveTarget(
                block("float wetness[2][3];"), Set.of("wetness")));
        assertNull(SpirvStateFoldPass.resolveTarget(
                block("float wetness[[2]];"), Set.of("wetness")));
        assertNull(SpirvStateFoldPass.resolveTarget(
                block("float wetness[2;"), Set.of("wetness")));
        assertNull(SpirvStateFoldPass.resolveTarget(
                block("float wetness[2]x;"), Set.of("wetness")));
        assertNull(SpirvStateFoldPass.resolveTarget(
                block("float wetness];"), Set.of("wetness")));
        assertNull(SpirvStateFoldPass.resolveTarget(
                block("float wetness [2];"), Set.of("wetness")));
    }

    @Test
    void repeatedCallsOverSharedPatternAreIdentical() {
        String source = block("float rainStrength; float wetness[4]; int isEyeInWater;");
        for (int i = 0; i < 3; i++) {
            SpirvStateFoldPass.FoldTarget target = SpirvStateFoldPass.resolveTarget(
                    source, Set.of("wetness", "isEyeInWater"));
            assertEquals(3, target.binding());
            assertEquals(Set.of(1, 2), target.memberIndices());
        }
        assertNull(SpirvStateFoldPass.resolveTarget(null, Set.of("wetness")));
        assertNull(SpirvStateFoldPass.resolveTarget(block("float wetness[2];"), Set.of()));
    }
}
