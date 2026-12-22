package org.soutalab.facet.shader.compiler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.Set;

import org.junit.jupiter.api.Test;

/**
 * GLSL whitespace is ASCII, so a control-padded member name in the
 * {@code FacetModUniforms} block must miss the fold target like an
 * em-space pad instead of resolving as the canonical spelling through
 * {@code String.trim} (which removes every control at or below space).
 */
class SpirvStateFoldPassControlPaddedContractTest {

    private static String block(String declarations) {
        return "layout(binding = 3, std140) uniform FacetModUniforms { " + declarations + " };";
    }

    @Test
    void controlPaddedMemberNamesDoNotResolve() {
        assertNull(SpirvStateFoldPass.resolveTarget(
                block("float rainStrength; float \u001cwetness;"), Set.of("wetness")));
        assertNull(SpirvStateFoldPass.resolveTarget(
                block("float rainStrength; float wetness\u001d;"), Set.of("wetness")));
        assertNull(SpirvStateFoldPass.resolveTarget(
                block("float \u0001wetness\u001f;"), Set.of("wetness")));
        assertNull(SpirvStateFoldPass.resolveTarget(
                block("float wetness\u001d[2];"), Set.of("wetness")));
    }

    @Test
    void controlOnlyDeclarationCountsLikeEmSpaceOnly() {
        SpirvStateFoldPass.FoldTarget target = SpirvStateFoldPass.resolveTarget(
                block("\u001c; float wetness;"), Set.of("wetness"));
        assertEquals(3, target.binding());
        assertEquals(Set.of(1), target.memberIndices());
    }

    @Test
    void canonicalAsciiPaddedAndArrayFormsStillResolve() {
        SpirvStateFoldPass.FoldTarget target = SpirvStateFoldPass.resolveTarget(
                block("float rainStrength; float  wetness ; float thunderStrength[2];"),
                Set.of("wetness", "thunderStrength"));
        assertEquals(3, target.binding());
        assertEquals(Set.of(1, 2), target.memberIndices());
        assertEquals(Set.of(0), SpirvStateFoldPass.resolveTarget(
                block("\t\n\u000b\f float wetness\r;"), Set.of("wetness")).memberIndices());
    }

    @Test
    void emSpaceNullEmptyAndNoBlockFormsUnchanged() {
        assertNull(SpirvStateFoldPass.resolveTarget(
                block("float \u2003wetness;"), Set.of("wetness")));
        assertNull(SpirvStateFoldPass.resolveTarget(null, Set.of("wetness")));
        assertNull(SpirvStateFoldPass.resolveTarget(block(""), Set.of("wetness")));
        assertNull(SpirvStateFoldPass.resolveTarget("float wetness;", Set.of("wetness")));
        assertNull(SpirvStateFoldPass.resolveTarget(block("float wetness;"), Set.of()));
    }
}
