package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract test for {@code VUID-VkDeviceCreateInfo-pNext-02830}:
 * on Vulkan 1.2+ devices, {@code shaderFloat16} must be enabled through
 * {@code VkPhysicalDeviceVulkan12Features} rather than chaining a standalone
 * {@code VkPhysicalDeviceShaderFloat16Int8Features} alongside it.
 */
class Vulkan12PNextContractTest {

    @Test
    void standaloneShaderFloat16Int8FeaturesIsGuardedToPreVulkan12() throws Exception {
        Path src = Path.of("src/main/java/org/soutalab/facet/vulkan/VulkanContext.java");
        if (!Files.exists(src)) {
            src = Path.of("facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanContext.java");
        }
        String text = Files.readString(src);
        int guardIdx = text.indexOf("if (deviceProperties.apiVersion() < org.lwjgl.vulkan.VK12.VK_API_VERSION_1_2)");
        assertTrue(guardIdx >= 0, "Expected pre-Vulkan-1.2 guard around standalone VkPhysicalDeviceShaderFloat16Int8Features");
        int standaloneIdx = text.indexOf("VkPhysicalDeviceShaderFloat16Int8Features.calloc", guardIdx);
        assertTrue(standaloneIdx > guardIdx && standaloneIdx - guardIdx < 400,
                "Standalone VkPhysicalDeviceShaderFloat16Int8Features must live directly inside the pre-1.2 guard");
        int vk12Idx = text.indexOf("this.shaderFloat16Supported = supported12.shaderFloat16();");
        assertTrue(vk12Idx > standaloneIdx, "Vulkan 1.2 block must query supported12.shaderFloat16()");
        int publishIdx = text.indexOf("Fp16DeviceCap.publish(this.shaderFloat16Supported);", vk12Idx);
        assertTrue(publishIdx > vk12Idx && publishIdx - vk12Idx < 200,
                "Vulkan 1.2 block must publish Fp16DeviceCap");
    }
}
