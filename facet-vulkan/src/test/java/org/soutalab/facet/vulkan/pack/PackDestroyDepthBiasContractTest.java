package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Item 25 residual contract (q-facet-v040-1051): vanilla draws the destroy-progress
 * overlay under {@code glPolygonOffset(-3, -3)}, the Lane 2 immediate path replays
 * that offset per group, but the pack path fixed {@code depthBiasEnable(false)} in
 * every pipeline it built, so the DESTROY window (render stage 13, program
 * {@code gbuffers_damagedblock}) drew at the block surface's own depth. The fix
 * bakes the offset statically into that one program's pipeline: the window is
 * single-program by construction, so no per-group propagation is needed.
 */
class PackDestroyDepthBiasContractTest {

    @Test
    void theBakedBiasIsVanillasPolygonOffset() {
        assertEquals(-3.0f, PackPipelineFactory.DESTROY_DEPTH_BIAS_CONSTANT_FACTOR,
                "GL units -3 maps to the Vulkan constant factor (BH-11 mapping)");
        assertEquals(-3.0f, PackPipelineFactory.DESTROY_DEPTH_BIAS_SLOPE_FACTOR,
                "GL factor -3 maps to the Vulkan slope factor (BH-11 mapping)");
    }

    @Test
    void onlyANonZeroBiasPairEnablesPipelineDepthBias() {
        assertFalse(PackPipelineFactory.depthBiasEnabled(0.0f, 0.0f),
                "every pre-fix request carries (0, 0) and must stay bias-free");
        assertTrue(PackPipelineFactory.depthBiasEnabled(
                PackPipelineFactory.DESTROY_DEPTH_BIAS_CONSTANT_FACTOR,
                PackPipelineFactory.DESTROY_DEPTH_BIAS_SLOPE_FACTOR));
    }

    private static String source(String relative) throws IOException {
        Path direct = Path.of("src/main/java").resolve(relative);
        if (Files.exists(direct)) {
            return Files.readString(direct);
        }
        return Files.readString(Path.of("facet-vulkan").resolve(direct));
    }

    @Test
    void theFactoryRasterStateConsumesTheRequestBias() throws IOException {
        String factory = source("org/soutalab/facet/vulkan/pack/PackPipelineFactory.java");
        assertTrue(factory.contains(".depthBiasEnable(depthBiasEnabled("),
                "the rasterization state must be request-driven, not fixed false");
        assertTrue(factory.contains(".depthBiasConstantFactor(request.depthBiasConstantFactor())"));
        assertTrue(factory.contains(".depthBiasSlopeFactor(request.depthBiasSlopeFactor())"));
    }

    @Test
    void onlyTheDamagedBlockProgramRequestsTheBias() throws IOException {
        String executor = source("org/soutalab/facet/vulkan/pack/PackFrameExecutor.java");
        assertTrue(executor.contains("\"gbuffers_damagedblock\".equals(programName)"),
                "the bias is scoped to the destroy window's single program");
        assertTrue(executor.contains("DESTROY_DEPTH_BIAS_CONSTANT_FACTOR"),
                "the executor must pass the factory's baked constants through");
    }
}
