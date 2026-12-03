package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The old terrain factory only supplies the attachment layout contract. */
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
                "the instance render-pass builder must not return");
        assertFalse(pipeline.contains("vkCreateGraphicsPipelines"),
                "graphics pipelines live with their live owners");
        assertFalse(pipeline.contains("bindTextures"),
                "the instance descriptor binding API must not return");
    }

    @Test
    void theAttachmentLayoutsFollowTheFrameTargetBarriers() throws IOException {
        String pipeline = read(PIPELINE);
        assertTrue(pipeline.contains("COLOR_ATTACHMENT_LAYOUT = GllessFrameTarget.COLOR_RENDER_LAYOUT"));
        assertTrue(pipeline.contains("DEPTH_ATTACHMENT_LAYOUT = GllessFrameTarget.DEPTH_RENDER_LAYOUT"));
        assertFalse(pipeline.contains("VkRenderPass"));
        assertFalse(pipeline.contains("vkCreateRenderPass"));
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
                "the immediate window records with dynamic rendering");
    }
}
