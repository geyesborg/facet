package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract pin for Dynamic Rendering migration Slice 1:
 * <ul>
 *   <li>{@link VulkanContext} fails closed at logical device creation if Vulkan 1.3
 *       {@code dynamicRendering} is not supported.</li>
 *   <li>{@link VulkanBackendAdapter} records Lane 1 terrain layers through
 *       {@code VulkanDynamicRendering.beginRendering} / {@code endRendering} rather than
 *       {@code vkCmdBeginRenderPass} / {@code vkCmdEndRenderPass}.</li>
 *   <li>{@link org.soutalab.facet.vulkan.terrain.lane1.Lane1TerrainFrontend} builds its graphics
 *       pipelines against {@code VkPipelineRenderingCreateInfo} keyed by attachment formats
 *       (with stencil format synced via {@link VulkanDepthFormat#hasStencil(int)}) instead of a
 *       {@code VkRenderPass} handle.</li>
 * </ul>
 */
class Lane1DynamicRenderingContractTest {

    private static final String ADAPTER =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanBackendAdapter.java";
    private static final String FRONTEND =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java";
    private static final String CONTEXT =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanContext.java";

    private static String read(String repoRelative) throws IOException {
        Path direct = Paths.get(repoRelative);
        if (Files.exists(direct)) {
            return Files.readString(direct).replace("\r\n", "\n");
        }
        Path fromModule = Paths.get("..").resolve(repoRelative);
        if (Files.exists(fromModule)) {
            return Files.readString(fromModule).replace("\r\n", "\n");
        }
        throw new IllegalStateException("cannot locate " + repoRelative + " from "
                + Paths.get("").toAbsolutePath());
    }

    @Test
    @DisplayName("VulkanBackendAdapter Lane 1 terrain pass uses VulkanDynamicRendering with no legacy render pass calls")
    void adapterUsesDynamicRenderingForLane1() throws IOException {
        String source = read(ADAPTER);
        assertFalse(source.contains("vkCmdBeginRenderPass("),
                "VulkanBackendAdapter must not call vkCmdBeginRenderPass");
        assertFalse(source.contains("vkCmdEndRenderPass("),
                "VulkanBackendAdapter must not call vkCmdEndRenderPass");
        assertTrue(source.contains("VulkanDynamicRendering.beginRendering("),
                "Lane 1 terrain pass must open via VulkanDynamicRendering.beginRendering");
        assertTrue(source.contains("VulkanDynamicRendering.endRendering("),
                "Lane 1 terrain pass must close via VulkanDynamicRendering.endRendering");
        assertTrue(source.contains("VulkanDepthFormat.hasStencil(depthFormat)"),
                "Lane 1 dynamic rendering must pass stencil attachment presence from VulkanDepthFormat.hasStencil");
    }

    @Test
    @DisplayName("Lane1TerrainFrontend pipelines use VkPipelineRenderingCreateInfo keyed by attachment formats")
    void frontendPipelinesUsePipelineRenderingCreateInfo() throws IOException {
        String source = read(FRONTEND);
        assertTrue(source.contains("private record PipelineKey(int colorFormat, int depthFormat, int kindOrdinal, boolean general,"),
                "Lane 1 pipeline cache must key on (colorFormat, depthFormat, kindOrdinal, general, ...)");
        assertTrue(source.contains("VkPipelineRenderingCreateInfo"),
                "Lane 1 pipelines must declare attachment formats via VkPipelineRenderingCreateInfo");
        assertTrue(source.contains(".pNext(rendering.address())"),
                "VkPipelineRenderingCreateInfo must be chained on VkGraphicsPipelineCreateInfo.pNext");
        assertTrue(source.contains("VulkanDepthFormat.hasStencil(depthFormat)"),
                "Lane 1 pipeline stencilAttachmentFormat must follow VulkanDepthFormat.hasStencil");
        assertFalse(source.contains(".renderPass("),
                "Lane 1 pipelines must not bind a legacy VkRenderPass");
    }

    @Test
    @DisplayName("VulkanContext fails closed if dynamicRendering is unsupported on the selected device")
    void contextRequiresDynamicRendering() throws IOException {
        String source = read(CONTEXT);
        assertTrue(source.contains("if (!this.dynamicRenderingSupported)"),
                "VulkanContext must enforce a fail-closed dynamicRendering guard at device creation");
    }
}
