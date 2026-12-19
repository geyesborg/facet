package org.soutalab.facet.vulkan.terrain.lane1;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.geometry.FaceVariants;
import org.soutalab.facet.core.geometry.PackedAxisQuad;
import org.soutalab.facet.vulkan.shader.ModShaderCompiler;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The CUTOUT grad-separation (competition wave C2): the shared axis fragment
 * stage pays the fract() + explicit-gradient fetch for every cutout fragment,
 * but that form exists only for greedy-merged faces whose local UV wraps per
 * block (the S6 moire seat). A single-cell cutout quad never wraps, so the
 * dedicated CUTOUT stage fetches it with the implicit-derivative form - the
 * general stream's form - while merged faces keep the exact S6 fetch. The
 * vertex stage derives the split from the packed extents; these pins hold the
 * shape so neither side can silently regress into the other.
 */
class CutoutFragmentSeparationContractTest {

    private static final String GRADIENT_FETCH =
            "textureGrad(atlas, uv, dFdx(fragLocalUv) * fog.invAtlasCells, dFdy(fragLocalUv) * fog.invAtlasCells)";

    @Test
    void tilednessIsExactlyTheExtentBitsOfTheForwardedRecord() {
        assertTrue(Lane1Shaders.AXIS_VERTEX.contains("layout(location = 3) flat out uvec2 fragFaceWords;"),
                "the axis vertex stage forwards the record's first two words");
        assertTrue(Lane1Shaders.AXIS_VERTEX.contains("fragFaceWords = q.xy;"),
                "the words are forwarded untouched");
        assertTrue(FaceVariants.MERGED_GLSL.contains("FACET_MERGED_MASK = 0x3CFu;"),
                "the mask the fragment stages test");
        int everyOtherBit = PackedAxisQuad.withVariantClass(
                PackedAxisQuad.withOrientationSwap(PackedAxisQuad.packWord1(1, 1, (1 << 20) - 1), 7), 7);
        assertEquals(0, everyOtherBit & 0x3CF, "a single-cell quad never reads as merged");
        for (int extent = 2; extent <= 16; extent++) {
            assertTrue((PackedAxisQuad.packWord1(extent, 1, 0) & 0x3CF) != 0);
            assertTrue((PackedAxisQuad.packWord1(1, extent, 0) & 0x3CF) != 0);
        }
    }

    @Test
    void cutoutStageKeepsTheMergedFetchAndAddsTheDirectFetch() {
        for (String source : new String[]{
                Lane1Shaders.TERRAIN_FRAGMENT_CUTOUT, Lane1Shaders.TERRAIN_FRAGMENT_CUTOUT_CAPTURE}) {
            assertTrue(source.contains("layout(location = 3) flat in uvec2 fragFaceWords;"),
                    "the cutout stage consumes the forwarded record words");
            assertTrue(source.contains("uv = fragCellUv + fract(fragLocalUv) * fog.invAtlasCells;"),
                    "the merged side keeps the fract() tiling composition");
            assertTrue(source.contains(GRADIENT_FETCH),
                    "the merged side keeps the explicit-gradient S6 fetch");
            assertTrue(source.contains("uv = fragCellUv + clamp(fragLocalUv, vec2(0.0), vec2(0.9999)) * fog.invAtlasCells;"),
                    "the single-cell side composes the UV directly, no fract()");
            assertTrue(source.contains("texel = texture(atlas, uv);"),
                    "the single-cell side fetches with implicit derivatives");
            assertTrue(source.contains("if (texel.a < fog.alphaCutoff) discard;"),
                    "the cutout alpha test is unchanged");
        }
    }

    @Test
    void sharedStageCarriesTheSameSingleCellFastPath() {
        // The vanilla-2x batch extends the single-cell fast path to the shared
        // (SOLID) axis stage: its tiled branch keeps the S6 explicit-gradient
        // fetch, and only the single-cell branch uses the implicit fetch.
        assertTrue(Lane1Shaders.TERRAIN_FRAGMENT.contains("layout(location = 3) flat in uvec2 fragFaceWords;"),
                "the shared axis stage consumes the forwarded record words");
        assertTrue(Lane1Shaders.TERRAIN_FRAGMENT.contains(GRADIENT_FETCH),
                "the shared stage's tiled branch keeps the explicit-gradient S6 fetch");
        assertTrue(Lane1Shaders.TERRAIN_FRAGMENT.contains("texel = texture(atlas, uv);"),
                "the shared stage's single-cell branch fetches with implicit derivatives");
        assertTrue(Lane1Shaders.GENERAL_FRAGMENT.contains("texture(atlas, fragAtlasUv)"),
                "the general stage keeps its original fetch");
    }

    @Test
    void cutoutStagesCompileToSpirV() {
        assertTrue(ModShaderCompiler.available(),
                "shaderc must be available in test runtime: " + ModShaderCompiler.unavailableReason());
        for (String source : new String[]{
                Lane1Shaders.TERRAIN_FRAGMENT_CUTOUT, Lane1Shaders.TERRAIN_FRAGMENT_CUTOUT_CAPTURE}) {
            byte[] words = ModShaderCompiler.compile(source, false);
            assertTrue(words != null && words.length > 4, "the cutout fragment compiles");
            int magic = java.nio.ByteBuffer.wrap(words)
                    .order(java.nio.ByteOrder.LITTLE_ENDIAN).getInt(0);
            assertTrue(magic == 0x07230203, "the compiled module carries the SPIR-V magic word");
        }
        byte[] vertex = ModShaderCompiler.compile(Lane1Shaders.AXIS_VERTEX, true);
        assertTrue(vertex != null && vertex.length > 4, "the axis vertex stage still compiles");
    }
}
