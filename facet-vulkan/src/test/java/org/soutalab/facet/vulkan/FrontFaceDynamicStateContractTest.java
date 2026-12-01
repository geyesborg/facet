package org.soutalab.facet.vulkan;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The borrowed-present flip's dynamic-state seat (Neon ruling P21, contract test 3):
 * the negative viewport a borrowed draw renders with mirrors the winding, so every
 * pipeline that can draw into the borrowed present image must declare
 * VK_DYNAMIC_STATE_FRONT_FACE - otherwise the issued vkCmdSetFrontFace at the flip
 * seats is undefined state. The nine pipeline-creation seats are pinned by name.
 */
class FrontFaceDynamicStateContractTest {

    private static final List<String> PIPELINE_SEATS = List.of(
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java",
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanDirectGlSink.java",
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanModelInstances.java",
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackPipelineFactory.java",
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanImmediateBlockRecordsPipeline.java",
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanImmediateColourRecordsPipeline.java",
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanImmediateItemRecordsPipeline.java",
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanImmediateParticleRecordsPipeline.java",
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanImmediateTextureRecordsPipeline.java");

    @Test
    void allNinePipelineSeatsDeclareDynamicFrontFace() throws IOException {
        for (String seat : PIPELINE_SEATS) {
            String source = readSource(seat);
            assertTrue(source.contains("VK_DYNAMIC_STATE_FRONT_FACE"),
                    () -> seat + " does not declare VK_DYNAMIC_STATE_FRONT_FACE");
        }
    }

    private static String readSource(String relative) throws IOException {
        Path path = Path.of(relative);
        return Files.readString(Files.exists(path) ? path : Path.of("..").resolve(path));
    }
}
