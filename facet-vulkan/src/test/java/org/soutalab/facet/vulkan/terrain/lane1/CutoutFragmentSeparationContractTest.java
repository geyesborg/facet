package org.soutalab.facet.vulkan.terrain.lane1;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.shader.ModShaderCompiler;

import static org.junit.jupiter.api.Assertions.assertFalse;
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
    void vertexStageDerivesTilednessFromThePackedExtents() {
        assertTrue(Lane1Shaders.AXIS_VERTEX.contains("layout(location = 6) flat out float fragTiled;"),
                "the axis vertex stage exports the tiled flag at location 6");
        assertTrue(Lane1Shaders.AXIS_VERTEX.contains(
                        "fragTiled = (extentU > 1u || extentV > 1u) ? 1.0 : 0.0;"),
                "tiledness is exactly 'the quad spans more than one cell'");
    }

    @Test
    void cutoutStageKeepsTheMergedFetchAndAddsTheDirectFetch() {
        for (String source : new String[]{
                Lane1Shaders.TERRAIN_FRAGMENT_CUTOUT, Lane1Shaders.TERRAIN_FRAGMENT_CUTOUT_CAPTURE}) {
            assertTrue(source.contains("layout(location = 6) flat in float fragTiled;"),
                    "the cutout stage consumes the tiled flag");
            assertTrue(source.contains("uv = fragCellUv + fract(fragLocalUv) * fog.invAtlasCells;"),
                    "the merged side keeps the fract() tiling composition");
            assertTrue(source.contains(GRADIENT_FETCH),
                    "the merged side keeps the explicit-gradient S6 fetch");
            assertTrue(source.contains("uv = fragCellUv + fragLocalUv * fog.invAtlasCells;"),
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
        assertTrue(Lane1Shaders.TERRAIN_FRAGMENT.contains("layout(location = 6) flat in float fragTiled;"),
                "the shared axis stage consumes the tiled flag");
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
