package org.soutalab.facet.vulkan.terrain.lane4;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class Lane4DynamicRenderingContractTest {
    private static final String VULKAN_SOURCES =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/";

    @Test
    void optionAPipelinesDeriveFromColorDepthAndBlendMode() throws IOException {
        String source = readSource("terrain/lane4/Lane4LodFrontend.java");
        assertFalse(source.contains("long renderPass"));
        assertFalse(source.contains(".renderPass("));
        assertTrue(source.contains("new VanillaPipelineKey(colorFormat, depthFormat, translucent, zeroToOne)"));
        assertTrue(source.contains("createGraphicsPipeline(k.colorFormat(), k.depthFormat(), "
                + "fragVanillaModule, k.translucent(),"));
        assertTrue(source.contains("false, lodDepthCompareOp(k.reversedDepth())"));
        assertTrue(source.contains("VulkanDynamicRendering.pipelineRenderingInfo(stack, colorFormat, 1, depthFormat)"));
        assertTrue(source.contains(".pNext(rendering.address())"));

        String optionA = source.substring(source.indexOf("public boolean recordOptionAPrePass("),
                source.indexOf("public void recordPackComposePass("));
        int opaque = optionA.indexOf("vanillaPipelineFor(colorTargetFormat, depthTargetFormat, false, zeroToOne)");
        int translucent = optionA.indexOf("vanillaPipelineFor(colorTargetFormat, depthTargetFormat, true, zeroToOne)");
        int clear = optionA.indexOf("vkCmdClearAttachments(cmd, clearAtt, clearRect)");
        assertTrue(opaque >= 0 && opaque < translucent && translucent < clear);
        assertTrue(optionA.contains("clearAtt.aspectMask(VK10.VK_IMAGE_ASPECT_DEPTH_BIT)"));
        assertTrue(optionA.contains("clearAtt.clearValue().depthStencil().depth(farClearDepth(zeroToOne))"));
        assertFalse(optionA.contains("beginRendering(") || optionA.contains("vkCmdBeginRendering("));
        assertFalse(optionA.contains("endRendering(") || optionA.contains("vkCmdEndRendering("));
        assertFalse(optionA.contains("ensureTransientLodDepth("));
    }

    @Test
    void backendRecordsOptionAInThePackOffSolidScopeAfterSkyFlush() throws IOException {
        String source = readSource("VulkanBackendAdapter.java");
        String layerDraw = source.substring(source.indexOf("public void facet$lane1DrawLayer("),
                source.indexOf("void facet$lane1PrepareFrame("));
        int skyFlush = layerDraw.indexOf("this.funnel.facet$preflushBeforeTerrain()");
        int begin = layerDraw.indexOf("VulkanDynamicRendering.beginRendering(");
        int lod = layerDraw.indexOf("this.lane4.recordOptionAPrePass(");
        int solid = layerDraw.indexOf("frontend.recordPass(");
        int end = layerDraw.indexOf("VulkanDynamicRendering.endRendering(");
        assertTrue(skyFlush >= 0 && skyFlush < begin && begin < lod && lod < solid && solid < end);
        assertTrue(layerDraw.substring(begin, lod).contains("TerrainPassKind.MAIN_SOLID"));
        assertTrue(layerDraw.substring(begin, lod)
                .contains("this.lane4Enabled && this.lane4 != null && !ShaderPackRuntime.builtInPackActive()"));
        assertTrue(layerDraw.substring(lod, solid).contains("commandBuffer, colorFormat, depthFormat,"));
    }

    private static String readSource(String relative) throws IOException {
        Path path = Path.of(VULKAN_SOURCES, relative);
        return Files.readString(Files.isRegularFile(path) ? path : Path.of("..").resolve(path));
    }
}
