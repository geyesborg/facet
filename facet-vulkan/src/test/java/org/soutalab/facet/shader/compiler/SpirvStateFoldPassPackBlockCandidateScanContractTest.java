package org.soutalab.facet.shader.compiler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Set;

import org.junit.jupiter.api.Test;

/**
 * {@code resolveTarget} finds the {@code FacetModUniforms} block with
 * one {@code indexOf("binding")} candidate pass instead of a regex
 * scan retrying at every character of the lowered fragment. The
 * candidate parse rules exactly as the pattern it replaced
 * ({@code binding\s*=\s*(\d+)\s*,\s*std140\)\s*uniform\s+FacetModUniforms\s*\{([^}]*)\}}):
 * regex whitespace only (a non-breaking-space gap never matches),
 * ASCII binding digits read in place, the body running to the first
 * {@code }}, a refused candidate advancing by one so a block starting
 * inside it is still found, and the first block that parses winning.
 */
class SpirvStateFoldPassPackBlockCandidateScanContractTest {

    private static SpirvStateFoldPass.FoldTarget resolve(String source) {
        return SpirvStateFoldPass.resolveTarget(source, Set.of("wetness", "rainStrength"));
    }

    @Test
    void blockResolvesWhereverItSits() {
        String block = "layout(binding = 3, std140) uniform FacetModUniforms"
                + " { float rainStrength; float wetness; };";
        assertEquals(3, resolve(block).binding());
        assertEquals(Set.of(0, 1), resolve(block).memberIndices());
        // After other text, and with no whitespace around punctuation.
        assertEquals(7, resolve("void main() {}\nlayout(binding=7,std140)uniform"
                + " FacetModUniforms{float wetness;}").binding());
        // Tabs and newlines are regex whitespace in every gap.
        assertEquals(5, resolve("binding\t=\n5\t,\nstd140)\tuniform\nFacetModUniforms\t"
                + "{ float wetness; }").binding());
        // A candidate inside a longer word still matches, as the
        // unanchored pattern did.
        assertEquals(2, resolve("xbinding = 2, std140) uniform FacetModUniforms"
                + " { float wetness; }").binding());
        // Leading zeroes are still the same binding.
        assertEquals(3, resolve("binding = 03, std140) uniform FacetModUniforms"
                + " { float wetness; }").binding());
    }

    @Test
    void firstParsingBlockWinsAndRefusedCandidatesAdvance() {
        // A refused candidate (wrong block name) does not stop the
        // scan; the later real block resolves.
        SpirvStateFoldPass.FoldTarget target = resolve(
                "binding = 1, std140) uniform OtherUniforms { float wetness; };\n"
                        + "binding = 4, std140) uniform FacetModUniforms"
                        + " { float rainStrength; float wetness; };");
        assertEquals(4, target.binding());
        assertEquals(Set.of(0, 1), target.memberIndices());
        // A block starting inside a refused candidate is still found.
        assertEquals(6, resolve("bindingbinding = 6, std140) uniform FacetModUniforms"
                + " { float wetness; }").binding());
        // The first block that parses wins over a later one.
        assertEquals(1, resolve(
                "binding = 1, std140) uniform FacetModUniforms { float wetness; };\n"
                        + "binding = 2, std140) uniform FacetModUniforms"
                        + " { float wetness; };").binding());
        // The body runs to the first closing brace.
        assertNull(resolve("binding = 1, std140) uniform FacetModUniforms"
                + " { float other; } float wetness; }"));
    }

    @Test
    void nearMissesKeepMissing() {
        // Glued block name, glued uniform, missing comma, missing
        // closing brace, non-ASCII digits and a non-breaking-space
        // gap all missed under the pattern and still miss.
        assertNull(resolve("binding = 3, std140) uniform FacetModUniforms2"
                + " { float wetness; }"));
        assertNull(resolve("binding = 3, std140) uniformFacetModUniforms"
                + " { float wetness; }"));
        assertNull(resolve("binding = 3 std140) uniform FacetModUniforms"
                + " { float wetness; }"));
        assertNull(resolve("binding = 3, std140) uniform FacetModUniforms"
                + " { float wetness;"));
        assertNull(resolve("binding = \u0663, std140) uniform FacetModUniforms"
                + " { float wetness; }"));
        assertNull(resolve("binding\u00A0= 3, std140) uniform FacetModUniforms"
                + " { float wetness; }"));
        assertNull(resolve("binding = 3, std430) uniform FacetModUniforms"
                + " { float wetness; }"));
        assertNull(resolve("// FacetModUniforms\nvoid main() {}"));
    }

    @Test
    void overflowingBindingStillRefuses() {
        // The pattern matched and parseInt then refused the digits;
        // the candidate parse keeps that refusal.
        assertThrows(NumberFormatException.class, () -> resolve(
                "binding = 99999999999999999999, std140) uniform FacetModUniforms"
                        + " { float wetness; }"));
        // But an overflowing candidate that does not parse as a
        // block refuses nothing; the later real block resolves.
        assertEquals(4, resolve(
                "binding = 99999999999999999999, std140) uniform OtherUniforms"
                        + " { float wetness; };\n"
                        + "binding = 4, std140) uniform FacetModUniforms"
                        + " { float wetness; };").binding());
    }
}
