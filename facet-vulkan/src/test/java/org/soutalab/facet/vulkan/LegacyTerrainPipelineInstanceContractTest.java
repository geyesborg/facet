package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The legacy-zero pin for {@code VulkanTerrainPipeline}'s instance side.
 * <p>
 * The class used to be two things at once: the static factory for the frame-shaped render passes
 * Lane 2 records into, and a per-terrain-pass graphics pipeline built by a {@code create(...)}
 * factory. The instance side was production-dead - the factory had no callers anywhere in the tree,
 * and every recorder seat that selected a pass held a terrain reference that was null by
 * construction, so every window opened with the standalone frame pass. The instance pipeline, its
 * descriptor machinery, its {@code PassSpec} / {@code VertexLayout} descriptions and the recorder's
 * dead branches were removed; what remains in the class is the render-pass factory alone (itself a
 * migration target for the format-key conversion, tracked separately). These pins keep the removed
 * side from quietly returning.
 */
class LegacyTerrainPipelineInstanceContractTest {

    private static final String PIPELINE =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanTerrainPipeline.java";
    private static final String RECORDER =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java";

    private static String read(String repoRelative) throws IOException {
        // Windows checkouts hand back CRLF; the pins below are written against LF.
        return Files.readString(findRepoFile(repoRelative)).replace("\r\n", "\n");
    }

    private static Path findRepoFile(String repoRelative) {
        Path direct = Paths.get(repoRelative);
        if (Files.exists(direct)) {
            return direct;
        }
        Path fromModule = Paths.get("..").resolve(repoRelative);
        if (Files.exists(fromModule)) {
            return fromModule;
        }
        throw new IllegalStateException("cannot locate " + repoRelative + " from "
                + Paths.get("").toAbsolutePath());
    }

    @Test
    void theInstancePipelineStaysRemoved() throws IOException {
        String pipeline = read(PIPELINE);
        assertFalse(pipeline.contains("new VulkanTerrainPipeline"),
                "no instance of the terrain pipeline may be constructed");
        assertFalse(pipeline.contains("VulkanTerrainPipeline create("),
                "the dead create(...) factory must not return");
        assertFalse(pipeline.contains("PassSpec"),
                "the per-pass description belonged to the removed instance pipeline");
        assertFalse(pipeline.contains("VertexLayout"),
                "the vertex-layout description belonged to the removed instance pipeline");
        assertFalse(pipeline.contains("void createRenderPass("),
                "the instance render-pass builder must not return (the static factory is createFrameRenderPass)");
        assertFalse(pipeline.contains("vkCreateGraphicsPipelines"),
                "the class builds render passes only; graphics pipelines live with their live owners");
        assertFalse(pipeline.contains("bindTextures"),
                "the instance descriptor binding API must not return");
    }

    @Test
    void theRenderPassFactoryStays() throws IOException {
        String pipeline = read(PIPELINE);
        assertTrue(pipeline.contains("createFrameRenderPass"),
                "the frame render-pass factory is the class' remaining role");
        assertTrue(pipeline.contains("createChainPairRenderPass"),
                "the chain-pair render-pass factory is the class' remaining role");
        assertTrue(pipeline.contains("vkCreateRenderPass"),
                "the tree's render-pass creation seat stays here until the format-key migration lands");
    }

    @Test
    void theRecorderKeepsNoDeadTerrainBranches() throws IOException {
        String recorder = read(RECORDER);
        assertFalse(recorder.contains("terrainPipelineForFrame"),
                "the write-only frame terrain field must not return");
        assertFalse(recorder.contains("terrain.renderPass()"),
                "no recorder seat may select a pass from a terrain pipeline again");
        assertFalse(recorder.contains("VulkanTerrainPipeline terrain"),
                "the always-null terrain locals/parameters must not return");
        assertFalse(recorder.contains("VulkanTerrainPipeline ui"),
                "the always-null ui local must not return");
        assertFalse(recorder.contains("drawImmediateIsolationQuad"),
                "the isolation-quad draw was unreachable behind an always-null guard and must not return");
        assertTrue(recorder.contains("recordImmediateOnlyPass(MemoryStack stack)"),
                "the immediate-only window records with the standalone frame pass alone");
    }
}
