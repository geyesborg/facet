package org.soutalab.facet.shader.compiler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.Set;

import org.junit.jupiter.api.Test;

/**
 * {@code resolveTarget} skips its full-source block-pattern scan when the
 * {@code FacetModUniforms} literal the pattern requires is absent, and
 * skips the array-suffix replaceAll for a declaration with no {@code [}.
 * An absent literal proves the pattern cannot match, so the ruling is
 * unchanged: when the literal is present the original pattern still
 * decides, and near-miss spellings keep missing exactly as before.
 */
class SpirvStateFoldPassAbsentLiteralScanContractTest {

    private static String block(String declarations) {
        return "layout(binding = 3, std140) uniform FacetModUniforms { " + declarations + " };";
    }

    @Test
    void absentBlockLiteralResolvesToNull() {
        assertNull(SpirvStateFoldPass.resolveTarget(
                "void main() { float wetness = 1.0; }", Set.of("wetness")));
        assertNull(SpirvStateFoldPass.resolveTarget(
                "layout(binding = 3, std140) uniform OtherUniforms { float wetness; };",
                Set.of("wetness")));
        // Near-miss literal: the guard passes it through and the pattern
        // still finds no block, exactly as before.
        assertNull(SpirvStateFoldPass.resolveTarget(
                "layout(binding = 3, std140) uniform FacetModUniforms2 { float wetness; };",
                Set.of("wetness")));
        assertNull(SpirvStateFoldPass.resolveTarget(
                "// FacetModUniforms mentioned in a comment\nvoid main() {}",
                Set.of("wetness")));
    }

    @Test
    void plainDeclarationsStillResolveWithoutBracketScan() {
        SpirvStateFoldPass.FoldTarget target = SpirvStateFoldPass.resolveTarget(
                block("float rainStrength; float wetness; int isEyeInWater;"),
                Set.of("wetness", "isEyeInWater"));
        assertEquals(3, target.binding());
        assertEquals(Set.of(1, 2), target.memberIndices());
    }

    @Test
    void bracketDeclarationsStillDecidedByPattern() {
        SpirvStateFoldPass.FoldTarget target = SpirvStateFoldPass.resolveTarget(
                block("float rainStrength; float wetness[2]; float thunderStrength[];"),
                Set.of("wetness", "thunderStrength"));
        assertEquals(3, target.binding());
        assertEquals(Set.of(1, 2), target.memberIndices());
        assertNull(SpirvStateFoldPass.resolveTarget(
                block("float wetness[2][3];"), Set.of("wetness")));
        assertNull(SpirvStateFoldPass.resolveTarget(
                block("float wetness];"), Set.of("wetness")));
    }
}
