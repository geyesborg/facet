/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.*;
import org.soutalab.facet.vulkan.shader.ModShaderCompiler;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;
import java.nio.LongBuffer;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.lwjgl.vulkan.VK13.*;
import static org.soutalab.facet.vulkan.pack.PackBilateralUpsamplerLavapipeBenchmarkTest.*;

/**
 * Draws the production fused half-res upsample shaders on a live device and compares the result
 * with the picture the pass would have produced at full resolution. The scene carries per-pixel
 * noise, as dithered volumetric clouds do; the half-res input is the pass run on the one guide
 * texel in four that the half-res draw fetches, with the {@code pow(color, 2.2)} that ends
 * Complementary's {@code composite1} plus a smooth added light.
 */
class PackGuidedUpsampleDetailLavapipeTest {

    /** Rows above are sky (depth 1), rows below one flat surface. */
    private static final int SKY_ROWS = FULL_H / 2;

    @Test
    void fusedTwoTargetUpsampleKeepsFullResolutionDetail() {
        assertDetailSurvives(PackBilateralUpsampler.fusedGuidedBilateralFragmentShaderSource(), 4);
    }

    @Test
    void fusedThreeTargetUpsampleKeepsFullResolutionDetail() {
        assertDetailSurvives(PackBilateralUpsampler.fusedGuided2BilateralFragmentShaderSource(), 5);
    }

    private static int guide(int x, int y, int channel) {
        int h = x * 374761393 + y * 668265263;
        h = (h ^ (h >>> 13)) * 1274126177;
        return 90 + channel * 25 + ((h ^ (h >>> 16)) & 63);
    }

    private static double pass(int x, int y, int channel) {
        double light = 0.05 * x / FULL_W;
        return Math.pow(guide(x, y, channel) / 255.0, 2.2) + light;
    }

    private static void assertDetailSurvives(String fragmentSource, int bindingCount) {
        byte[] out = render(fragmentSource, bindingCount);
        double sky = rmsError(out, 8, SKY_ROWS - 8);
        double surface = rmsError(out, SKY_ROWS + 8, FULL_H - 8);
        assertTrue(sky < 1.5, "Sky must match the full-resolution pass, RMS error " + sky + "/255.");
        assertTrue(surface < 1.5, "A flat surface must match the full-resolution pass, RMS error "
                + surface + "/255.");
    }

    private static double rmsError(byte[] out, int rowFrom, int rowTo) {
        double sum = 0.0;
        long count = 0;
        for (int y = rowFrom; y < rowTo; y++) {
            for (int x = 8; x < FULL_W - 8; x++) {
                for (int c = 0; c < 3; c++) {
                    double d = (out[(y * FULL_W + x) * 4 + c] & 0xFF) - pass(x, y, c) * 255.0;
                    sum += d * d;
                    count++;
                }
            }
        }
        return Math.sqrt(sum / count);
    }

    private static byte[] render(String fragmentSource, int bindingCount) {
        byte[] vertSpv = ModShaderCompiler.compile(PackBilateralUpsampler.vertexShaderSource(), true);
        byte[] fragSpv = ModShaderCompiler.compile(fragmentSource, false);
        VkInstance instance = null;
        VkDevice device = null;
        List<Runnable> cleanup = new ArrayList<>();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkInstanceCreateInfo ici = VkInstanceCreateInfo.calloc(stack).sType$Default()
                    .pApplicationInfo(VkApplicationInfo.calloc(stack).sType$Default()
                            .apiVersion(VK_API_VERSION_1_3));
            PointerBuffer pointer = stack.mallocPointer(1);
            int created;
            try {
                created = vkCreateInstance(ici, null, pointer);
            } catch (Throwable t) {
                Assumptions.assumeTrue(false, "Vulkan loader unavailable: " + t.getMessage());
                return new byte[0];
            }
            Assumptions.assumeTrue(created == VK_SUCCESS, "Vulkan unavailable: " + created);
            instance = new VkInstance(pointer.get(0), ici);

            VkPhysicalDevice phys = pickDevice(instance, stack);
            Assumptions.assumeTrue(phys != null, "No Vulkan device.");
            int family = graphicsFamily(phys, stack);
            Assumptions.assumeTrue(family >= 0, "No graphics queue.");
            VkDeviceQueueCreateInfo.Buffer qci = VkDeviceQueueCreateInfo.calloc(1, stack);
            qci.get(0).sType$Default().queueFamilyIndex(family).pQueuePriorities(stack.floats(1.0f));
            VkDeviceCreateInfo dci = VkDeviceCreateInfo.calloc(stack).sType$Default()
                    .pNext(VkPhysicalDeviceVulkan13Features.calloc(stack).sType$Default()
                            .dynamicRendering(true).synchronization2(true))
                    .pQueueCreateInfos(qci);
            created = vkCreateDevice(phys, dci, null, pointer);
            Assumptions.assumeTrue(created == VK_SUCCESS, "Device creation failed: " + created);
            VkDevice dev = new VkDevice(pointer.get(0), phys, dci);
            device = dev;
            vkGetDeviceQueue(dev, family, 0, pointer);
            VkQueue queue = new VkQueue(pointer.get(0), dev);

            LongBuffer handle = stack.mallocLong(1);
            assertEquals(VK_SUCCESS, vkCreateCommandPool(dev,
                    VkCommandPoolCreateInfo.calloc(stack).sType$Default()
                            .flags(VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT)
                            .queueFamilyIndex(family), null, handle));
            long commandPool = handle.get(0);
            cleanup.add(() -> vkDestroyCommandPool(dev, commandPool, null));
            assertEquals(VK_SUCCESS, vkAllocateCommandBuffers(dev,
                    VkCommandBufferAllocateInfo.calloc(stack).sType$Default().commandPool(commandPool)
                            .level(VK_COMMAND_BUFFER_LEVEL_PRIMARY).commandBufferCount(1), pointer));
            VkCommandBuffer cmd = new VkCommandBuffer(pointer.get(0), dev);
            VkPhysicalDeviceMemoryProperties memory = VkPhysicalDeviceMemoryProperties.calloc(stack);
            vkGetPhysicalDeviceMemoryProperties(phys, memory);

            int sampled = VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT;
            long[] half = image(dev, stack, memory, HALF_W, HALF_H, VK_FORMAT_R8G8B8A8_UNORM, sampled, cleanup);
            long[] depth = image(dev, stack, memory, FULL_W, FULL_H, VK_FORMAT_R32_SFLOAT, sampled, cleanup);
            long[] guide = image(dev, stack, memory, FULL_W, FULL_H, VK_FORMAT_R8G8B8A8_UNORM, sampled, cleanup);
            long[] target = image(dev, stack, memory, FULL_W, FULL_H, VK_FORMAT_R8G8B8A8_UNORM,
                    VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT | VK_IMAGE_USAGE_TRANSFER_SRC_BIT, cleanup);

            int bytes = FULL_W * FULL_H * 4;
            assertEquals(VK_SUCCESS, vkCreateBuffer(dev, VkBufferCreateInfo.calloc(stack).sType$Default()
                    .size(bytes).usage(VK_BUFFER_USAGE_TRANSFER_SRC_BIT | VK_BUFFER_USAGE_TRANSFER_DST_BIT),
                    null, handle));
            long staging = handle.get(0);
            cleanup.add(() -> vkDestroyBuffer(dev, staging, null));
            VkMemoryRequirements req = VkMemoryRequirements.calloc(stack);
            vkGetBufferMemoryRequirements(dev, staging, req);
            assertEquals(VK_SUCCESS, vkAllocateMemory(dev, VkMemoryAllocateInfo.calloc(stack).sType$Default()
                    .allocationSize(req.size()).memoryTypeIndex(findMemType(memory, req.memoryTypeBits(),
                            VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT)),
                    null, handle));
            long stagingMemory = handle.get(0);
            cleanup.add(() -> vkFreeMemory(dev, stagingMemory, null));
            assertEquals(VK_SUCCESS, vkBindBufferMemory(dev, staging, stagingMemory, 0L));

            assertEquals(VK_SUCCESS, vkMapMemory(dev, stagingMemory, 0, bytes, 0, pointer));
            ByteBuffer pixels = MemoryUtil.memByteBuffer(pointer.get(0), bytes).order(ByteOrder.LITTLE_ENDIAN);
            for (int y = 0; y < HALF_H; y++) {
                for (int x = 0; x < HALF_W; x++) {
                    for (int c = 0; c < 3; c++) {
                        pixels.put((byte) Math.round(pass(2 * x + 1, 2 * y + 1, c) * 255.0));
                    }
                    pixels.put((byte) 255);
                }
            }
            copyStagingToSampled(cmd, queue, staging, half[0], HALF_W, HALF_H);
            pixels.clear();
            for (int y = 0; y < FULL_H; y++) {
                for (int x = 0; x < FULL_W; x++) {
                    for (int c = 0; c < 3; c++) {
                        pixels.put((byte) guide(x, y, c));
                    }
                    pixels.put((byte) 255);
                }
            }
            copyStagingToSampled(cmd, queue, staging, guide[0], FULL_W, FULL_H);
            pixels.clear();
            for (int i = 0; i < FULL_W * FULL_H; i++) {
                pixels.putFloat(i < SKY_ROWS * FULL_W ? 1.0f : 0.9f);
            }
            copyStagingToSampled(cmd, queue, staging, depth[0], FULL_W, FULL_H);
            vkUnmapMemory(dev, stagingMemory);

            VkDescriptorSetLayoutBinding.Buffer bindings =
                    VkDescriptorSetLayoutBinding.calloc(bindingCount, stack);
            for (int i = 0; i < bindingCount; i++) {
                bindings.get(i).binding(i).descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                        .descriptorCount(1).stageFlags(VK_SHADER_STAGE_FRAGMENT_BIT);
            }
            assertEquals(VK_SUCCESS, vkCreateDescriptorSetLayout(dev, VkDescriptorSetLayoutCreateInfo
                    .calloc(stack).sType$Default().pBindings(bindings), null, handle));
            long setLayout = handle.get(0);
            cleanup.add(() -> vkDestroyDescriptorSetLayout(dev, setLayout, null));
            VkPushConstantRange.Buffer push = VkPushConstantRange.calloc(1, stack);
            push.get(0).stageFlags(VK_SHADER_STAGE_FRAGMENT_BIT).size(24);
            assertEquals(VK_SUCCESS, vkCreatePipelineLayout(dev, VkPipelineLayoutCreateInfo.calloc(stack)
                    .sType$Default().pSetLayouts(stack.longs(setLayout)).pPushConstantRanges(push), null, handle));
            long layout = handle.get(0);
            cleanup.add(() -> vkDestroyPipelineLayout(dev, layout, null));
            assertEquals(VK_SUCCESS, vkCreateSampler(dev, VkSamplerCreateInfo.calloc(stack).sType$Default()
                    .magFilter(VK_FILTER_LINEAR).minFilter(VK_FILTER_LINEAR)
                    .addressModeU(VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE)
                    .addressModeV(VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE)
                    .addressModeW(VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE), null, handle));
            long sampler = handle.get(0);
            cleanup.add(() -> vkDestroySampler(dev, sampler, null));
            VkDescriptorPoolSize.Buffer size = VkDescriptorPoolSize.calloc(1, stack);
            size.get(0).type(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER).descriptorCount(bindingCount);
            assertEquals(VK_SUCCESS, vkCreateDescriptorPool(dev, VkDescriptorPoolCreateInfo.calloc(stack)
                    .sType$Default().maxSets(1).pPoolSizes(size), null, handle));
            long descriptorPool = handle.get(0);
            cleanup.add(() -> vkDestroyDescriptorPool(dev, descriptorPool, null));
            assertEquals(VK_SUCCESS, vkAllocateDescriptorSets(dev, VkDescriptorSetAllocateInfo.calloc(stack)
                    .sType$Default().descriptorPool(descriptorPool).pSetLayouts(stack.longs(setLayout)), handle));
            long set = handle.get(0);
            long[] views = {half[2], depth[2], guide[2], half[2], half[2]};
            VkWriteDescriptorSet.Buffer writes = VkWriteDescriptorSet.calloc(bindingCount, stack);
            for (int i = 0; i < bindingCount; i++) {
                VkDescriptorImageInfo.Buffer info = VkDescriptorImageInfo.calloc(1, stack);
                info.get(0).sampler(sampler).imageView(views[i])
                        .imageLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
                writes.get(i).sType$Default().dstSet(set).dstBinding(i).descriptorCount(1)
                        .descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER).pImageInfo(info);
            }
            vkUpdateDescriptorSets(dev, writes, null);
            long pipeline = createPipeline(dev, stack, layout, vertSpv, fragSpv);
            cleanup.add(() -> vkDestroyPipeline(dev, pipeline, null));
            return drawAndReadback(dev, queue, cmd, layout, set, pipeline, target[0], target[2],
                    staging, stagingMemory, bytes);
        } finally {
            if (device != null) {
                vkDeviceWaitIdle(device);
                for (int i = cleanup.size() - 1; i >= 0; i--) {
                    cleanup.get(i).run();
                }
                vkDestroyDevice(device, null);
            }
            if (instance != null) {
                vkDestroyInstance(instance, null);
            }
        }
    }

    private static long[] image(VkDevice device, MemoryStack stack, VkPhysicalDeviceMemoryProperties memory,
                                int width, int height, int format, int usage, List<Runnable> cleanup) {
        long[] image = createImage2D(device, stack, memory, width, height, format, usage);
        cleanup.add(() -> {
            vkDestroyImageView(device, image[2], null);
            vkDestroyImage(device, image[0], null);
            vkFreeMemory(device, image[1], null);
        });
        return image;
    }

    /** The first software device (Lavapipe), else the first device with a graphics queue. */
    private static VkPhysicalDevice pickDevice(VkInstance instance, MemoryStack stack) {
        IntBuffer count = stack.ints(0);
        vkEnumeratePhysicalDevices(instance, count, null);
        if (count.get(0) == 0) {
            return null;
        }
        PointerBuffer handles = stack.mallocPointer(count.get(0));
        vkEnumeratePhysicalDevices(instance, count, handles);
        VkPhysicalDevice picked = null;
        for (int i = 0; i < count.get(0); i++) {
            VkPhysicalDevice candidate = new VkPhysicalDevice(handles.get(i), instance);
            VkPhysicalDeviceProperties properties = VkPhysicalDeviceProperties.calloc(stack);
            vkGetPhysicalDeviceProperties(candidate, properties);
            if (graphicsFamily(candidate, stack) < 0) {
                continue;
            }
            if (properties.deviceType() == VK_PHYSICAL_DEVICE_TYPE_CPU) {
                return candidate;
            }
            if (picked == null) {
                picked = candidate;
            }
        }
        return picked;
    }

    private static int graphicsFamily(VkPhysicalDevice device, MemoryStack stack) {
        IntBuffer count = stack.ints(0);
        vkGetPhysicalDeviceQueueFamilyProperties(device, count, null);
        VkQueueFamilyProperties.Buffer families = VkQueueFamilyProperties.calloc(count.get(0), stack);
        vkGetPhysicalDeviceQueueFamilyProperties(device, count, families);
        for (int i = 0; i < count.get(0); i++) {
            if ((families.get(i).queueFlags() & VK_QUEUE_GRAPHICS_BIT) != 0) {
                return i;
            }
        }
        return -1;
    }
}
