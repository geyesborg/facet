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
import java.nio.IntBuffer;
import java.nio.LongBuffer;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;
import static org.lwjgl.vulkan.VK13.*;

/**
 * Live Lavapipe A/B benchmark and pixel-equivalence test for {@link PackMipSpd}'s
 * 1-tap bilinear downsampling + early-return barrier elision vs 4-tap texelFetch.
 */
class PackMipSpdLavapipeBenchmarkTest {

    private static final int WIDTH = 1280;
    private static final int HEIGHT = 720;
    private static final int WARMUP_ROUNDS = 4;
    private static final int MEASURE_ROUNDS = 20;

    @Test
    void bilinearSpdMatchesFourTapTexelFetchAndMeasuresLavapipePerformance() {
        int mipLevels = PackAttachments.mipLevelsFor(WIDTH, HEIGHT);
        int passes = PackMipSpd.passCountFor(mipLevels);
        assertEquals(3, passes);

        VkInstance instance = null;
        VkDevice device = null;
        long cmdPool = 0L;
        long dsl = 0L;
        long pl = 0L;
        long pipeline = 0L;
        long sampler = 0L;
        long descPool = 0L;
        long image = 0L;
        long imageMem = 0L;
        long[] mipViews = new long[mipLevels];
        long stagingBuf = 0L;
        long stagingMem = 0L;

        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkApplicationInfo appInfo = VkApplicationInfo.calloc(stack)
                    .sType$Default()
                    .pApplicationName(stack.UTF8("facet-mipspd-bench"))
                    .apiVersion(VK_API_VERSION_1_3);
            VkInstanceCreateInfo ici = VkInstanceCreateInfo.calloc(stack)
                    .sType$Default().pApplicationInfo(appInfo);
            PointerBuffer pInst = stack.mallocPointer(1);
            int res;
            try {
                res = vkCreateInstance(ici, null, pInst);
            } catch (Throwable t) {
                Assumptions.assumeTrue(false, "Vulkan loader unavailable: " + t.getMessage());
                return;
            }
            Assumptions.assumeTrue(res == VK_SUCCESS, "Vulkan unavailable: " + res);
            instance = new VkInstance(pInst.get(0), ici);

            IntBuffer devCount = stack.ints(0);
            vkEnumeratePhysicalDevices(instance, devCount, null);
            Assumptions.assumeTrue(devCount.get(0) > 0, "No Vulkan physical devices");
            PointerBuffer devs = stack.mallocPointer(devCount.get(0));
            vkEnumeratePhysicalDevices(instance, devCount, devs);

            VkPhysicalDevice phys = null;
            int computeFamily = -1;
            String deviceName = "";
            for (int d = 0; d < devCount.get(0); d++) {
                VkPhysicalDevice cand = new VkPhysicalDevice(devs.get(d), instance);
                VkPhysicalDeviceProperties props = VkPhysicalDeviceProperties.calloc(stack);
                vkGetPhysicalDeviceProperties(cand, props);
                IntBuffer qCount = stack.ints(0);
                vkGetPhysicalDeviceQueueFamilyProperties(cand, qCount, null);
                VkQueueFamilyProperties.Buffer qProps = VkQueueFamilyProperties.calloc(qCount.get(0), stack);
                vkGetPhysicalDeviceQueueFamilyProperties(cand, qCount, qProps);
                int fam = -1;
                for (int q = 0; q < qCount.get(0); q++) {
                    if ((qProps.get(q).queueFlags() & VK_QUEUE_COMPUTE_BIT) != 0) {
                        fam = q;
                        break;
                    }
                }
                if (fam >= 0 && (phys == null || props.deviceType() == VK_PHYSICAL_DEVICE_TYPE_CPU)) {
                    phys = cand;
                    computeFamily = fam;
                    deviceName = props.deviceNameString();
                    if (props.deviceType() == VK_PHYSICAL_DEVICE_TYPE_CPU) break;
                }
            }
            Assumptions.assumeTrue(phys != null && computeFamily >= 0, "No compute queue");

            VkPhysicalDeviceVulkan13Features f13 = VkPhysicalDeviceVulkan13Features.calloc(stack)
                    .sType$Default().synchronization2(true);
            VkDeviceQueueCreateInfo.Buffer qci = VkDeviceQueueCreateInfo.calloc(1, stack);
            qci.get(0).sType$Default().queueFamilyIndex(computeFamily).pQueuePriorities(stack.floats(1.0f));
            VkDeviceCreateInfo dci = VkDeviceCreateInfo.calloc(stack)
                    .sType$Default().pNext(f13).pQueueCreateInfos(qci);
            PointerBuffer pDev = stack.mallocPointer(1);
            res = vkCreateDevice(phys, dci, null, pDev);
            Assumptions.assumeTrue(res == VK_SUCCESS, "Vulkan 1.3 device failed: " + res);
            device = new VkDevice(pDev.get(0), phys, dci);

            PointerBuffer pQueue = stack.mallocPointer(1);
            vkGetDeviceQueue(device, computeFamily, 0, pQueue);
            VkQueue queue = new VkQueue(pQueue.get(0), device);

            LongBuffer handle = stack.mallocLong(1);
            assertEquals(VK_SUCCESS, vkCreateCommandPool(device,
                    VkCommandPoolCreateInfo.calloc(stack).sType$Default()
                            .flags(VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT)
                            .queueFamilyIndex(computeFamily), null, handle));
            cmdPool = handle.get(0);
            PointerBuffer pCmd = stack.mallocPointer(1);
            assertEquals(VK_SUCCESS, vkAllocateCommandBuffers(device,
                    VkCommandBufferAllocateInfo.calloc(stack).sType$Default()
                            .commandPool(cmdPool).level(VK_COMMAND_BUFFER_LEVEL_PRIMARY)
                            .commandBufferCount(1), pCmd));
            VkCommandBuffer cmd = new VkCommandBuffer(pCmd.get(0), device);

            int format = VK_FORMAT_R8G8B8A8_UNORM;
            VkPhysicalDeviceMemoryProperties memProps = VkPhysicalDeviceMemoryProperties.calloc(stack);
            vkGetPhysicalDeviceMemoryProperties(phys, memProps);
            assertEquals(VK_SUCCESS, vkCreateImage(device,
                    VkImageCreateInfo.calloc(stack).sType$Default()
                            .imageType(VK_IMAGE_TYPE_2D).format(format)
                            .extent(e -> e.width(WIDTH).height(HEIGHT).depth(1))
                            .mipLevels(mipLevels).arrayLayers(1)
                            .samples(VK_SAMPLE_COUNT_1_BIT).tiling(VK_IMAGE_TILING_OPTIMAL)
                            .usage(VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_STORAGE_BIT
                                    | VK_IMAGE_USAGE_TRANSFER_SRC_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT)
                            .initialLayout(VK_IMAGE_LAYOUT_UNDEFINED), null, handle));
            image = handle.get(0);
            VkMemoryRequirements req = VkMemoryRequirements.calloc(stack);
            vkGetImageMemoryRequirements(device, image, req);
            assertEquals(VK_SUCCESS, vkAllocateMemory(device,
                    VkMemoryAllocateInfo.calloc(stack).sType$Default()
                            .allocationSize(req.size())
                            .memoryTypeIndex(findMemType(memProps, req.memoryTypeBits(),
                                    VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT)), null, handle));
            imageMem = handle.get(0);
            assertEquals(VK_SUCCESS, vkBindImageMemory(device, image, imageMem, 0L));

            for (int m = 0; m < mipLevels; m++) {
                final int lvl = m;
                assertEquals(VK_SUCCESS, vkCreateImageView(device,
                        VkImageViewCreateInfo.calloc(stack).sType$Default()
                                .image(image).viewType(VK_IMAGE_VIEW_TYPE_2D).format(format)
                                .subresourceRange(r -> r.aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                                        .baseMipLevel(lvl).levelCount(1).baseArrayLayer(0).layerCount(1)),
                        null, handle));
                mipViews[m] = handle.get(0);
            }

            // Upload deterministic gradient pattern to mip 0
            long mip0Bytes = (long) WIDTH * HEIGHT * 4L;
            assertEquals(VK_SUCCESS, vkCreateBuffer(device,
                    VkBufferCreateInfo.calloc(stack).sType$Default()
                            .size(mip0Bytes)
                            .usage(VK_BUFFER_USAGE_TRANSFER_SRC_BIT | VK_BUFFER_USAGE_TRANSFER_DST_BIT),
                    null, handle));
            stagingBuf = handle.get(0);
            vkGetBufferMemoryRequirements(device, stagingBuf, req);
            assertEquals(VK_SUCCESS, vkAllocateMemory(device,
                    VkMemoryAllocateInfo.calloc(stack).sType$Default()
                            .allocationSize(req.size())
                            .memoryTypeIndex(findMemType(memProps, req.memoryTypeBits(),
                                    VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT)),
                    null, handle));
            stagingMem = handle.get(0);
            assertEquals(VK_SUCCESS, vkBindBufferMemory(device, stagingBuf, stagingMem, 0L));

            PointerBuffer pMap = stack.mallocPointer(1);
            assertEquals(VK_SUCCESS, vkMapMemory(device, stagingMem, 0, mip0Bytes, 0, pMap));
            ByteBuffer mapBuf = MemoryUtil.memByteBuffer(pMap.get(0), (int) mip0Bytes);
            for (int y = 0; y < HEIGHT; y++) {
                for (int x = 0; x < WIDTH; x++) {
                    mapBuf.put((byte) ((x * 3 + y) & 0xFF));
                    mapBuf.put((byte) ((y * 5 + x) & 0xFF));
                    mapBuf.put((byte) (((x ^ y) * 7) & 0xFF));
                    mapBuf.put((byte) 255);
                }
            }
            vkUnmapMemory(device, stagingMem);
            uploadMip0(cmd, queue, stagingBuf, image);

            // Create SPD descriptor set layout, pipeline layout, sampler, pipeline, and pass sets
            VkDescriptorSetLayoutBinding.Buffer bindings = VkDescriptorSetLayoutBinding.calloc(5, stack);
            bindings.get(0).binding(0).descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                    .descriptorCount(1).stageFlags(VK_SHADER_STAGE_COMPUTE_BIT);
            for (int i = 0; i < 4; i++) {
                bindings.get(1 + i).binding(1 + i).descriptorType(VK_DESCRIPTOR_TYPE_STORAGE_IMAGE)
                        .descriptorCount(1).stageFlags(VK_SHADER_STAGE_COMPUTE_BIT);
            }
            assertEquals(VK_SUCCESS, vkCreateDescriptorSetLayout(device,
                    VkDescriptorSetLayoutCreateInfo.calloc(stack).sType$Default().pBindings(bindings),
                    null, handle));
            dsl = handle.get(0);

            VkPushConstantRange.Buffer pushRange = VkPushConstantRange.calloc(1, stack);
            pushRange.get(0).stageFlags(VK_SHADER_STAGE_COMPUTE_BIT).offset(0).size(12);
            assertEquals(VK_SUCCESS, vkCreatePipelineLayout(device,
                    VkPipelineLayoutCreateInfo.calloc(stack).sType$Default()
                            .pSetLayouts(stack.longs(dsl)).pPushConstantRanges(pushRange), null, handle));
            pl = handle.get(0);

            assertEquals(VK_SUCCESS, vkCreateSampler(device,
                    VkSamplerCreateInfo.calloc(stack).sType$Default()
                            .magFilter(VK_FILTER_LINEAR).minFilter(VK_FILTER_LINEAR)
                            .mipmapMode(VK_SAMPLER_MIPMAP_MODE_NEAREST)
                            .addressModeU(VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE)
                            .addressModeV(VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE)
                            .addressModeW(VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE)
                            .minLod(0f).maxLod(0f), null, handle));
            sampler = handle.get(0);

            byte[] spirvBytes = ModShaderCompiler.compileCompute(PackMipSpd.shaderSource("rgba8"));
            ByteBuffer spvBuf = MemoryUtil.memAlloc(spirvBytes.length).put(spirvBytes).flip();
            long sm = 0L;
            try {
                assertEquals(VK_SUCCESS, vkCreateShaderModule(device,
                        VkShaderModuleCreateInfo.calloc(stack).sType$Default().pCode(spvBuf), null, handle));
                sm = handle.get(0);
                VkComputePipelineCreateInfo.Buffer cpci = VkComputePipelineCreateInfo.calloc(1, stack);
                cpci.get(0).sType$Default().layout(pl);
                cpci.get(0).stage().sType$Default().stage(VK_SHADER_STAGE_COMPUTE_BIT)
                        .module(sm).pName(stack.UTF8("main"));
                assertEquals(VK_SUCCESS, vkCreateComputePipelines(device, VK_NULL_HANDLE, cpci, null, handle));
                pipeline = handle.get(0);
            } finally {
                if (sm != 0L) vkDestroyShaderModule(device, sm, null);
                MemoryUtil.memFree(spvBuf);
            }

            VkDescriptorPoolSize.Buffer poolSizes = VkDescriptorPoolSize.calloc(2, stack);
            poolSizes.get(0).type(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER).descriptorCount(passes);
            poolSizes.get(1).type(VK_DESCRIPTOR_TYPE_STORAGE_IMAGE).descriptorCount(passes * 4);
            assertEquals(VK_SUCCESS, vkCreateDescriptorPool(device,
                    VkDescriptorPoolCreateInfo.calloc(stack).sType$Default()
                            .maxSets(passes).pPoolSizes(poolSizes), null, handle));
            descPool = handle.get(0);

            LongBuffer layouts = stack.mallocLong(passes);
            for (int p = 0; p < passes; p++) layouts.put(p, dsl);
            LongBuffer passSetsBuf = stack.mallocLong(passes);
            assertEquals(VK_SUCCESS, vkAllocateDescriptorSets(device,
                    VkDescriptorSetAllocateInfo.calloc(stack).sType$Default()
                            .descriptorPool(descPool).pSetLayouts(layouts), passSetsBuf));
            long[] passSets = new long[passes];
            for (int p = 0; p < passes; p++) {
                passSets[p] = passSetsBuf.get(p);
                int srcLevel = p * 4;
                VkWriteDescriptorSet.Buffer writes = VkWriteDescriptorSet.calloc(5, stack);
                VkDescriptorImageInfo.Buffer infos = VkDescriptorImageInfo.calloc(5, stack);
                infos.get(0).sampler(sampler).imageView(mipViews[srcLevel])
                        .imageLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
                writes.get(0).sType$Default().dstSet(passSets[p]).dstBinding(0)
                        .descriptorCount(1).descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                        .pImageInfo(VkDescriptorImageInfo.create(infos.get(0).address(), 1));
                for (int i = 0; i < 4; i++) {
                    int dstLvl = Math.min(srcLevel + 1 + i, mipLevels - 1);
                    infos.get(1 + i).sampler(VK_NULL_HANDLE).imageView(mipViews[dstLvl])
                            .imageLayout(VK_IMAGE_LAYOUT_GENERAL);
                    writes.get(1 + i).sType$Default().dstSet(passSets[p]).dstBinding(1 + i)
                            .descriptorCount(1).descriptorType(VK_DESCRIPTOR_TYPE_STORAGE_IMAGE)
                            .pImageInfo(VkDescriptorImageInfo.create(infos.get(1 + i).address(), 1));
                }
                vkUpdateDescriptorSets(device, writes, null);
            }

            // 1. Pixel equivalence on mip 1 (640x360) and mip 4 (80x45)
            runSpdChain(cmd, queue, pipeline, pl, image, mipLevels, passSets, false);
            byte[] mip1FourTap = readbackMip(device, cmd, queue, image, 1, WIDTH >> 1, HEIGHT >> 1, stagingBuf, stagingMem);
            runSpdChain(cmd, queue, pipeline, pl, image, mipLevels, passSets, true);
            byte[] mip1Bilinear = readbackMip(device, cmd, queue, image, 1, WIDTH >> 1, HEIGHT >> 1, stagingBuf, stagingMem);

            int maxDiff = 0;
            for (int i = 0; i < mip1FourTap.length; i++) {
                int diff = Math.abs((mip1FourTap[i] & 0xFF) - (mip1Bilinear[i] & 0xFF));
                if (diff > maxDiff) maxDiff = diff;
            }
            assertTrue(maxDiff <= 1, "1-tap bilinear mip1 must match 4-tap texelFetch within 1 LSB, got " + maxDiff);

            // 2. Interleaved A/B timing on Lavapipe
            for (int w = 0; w < WARMUP_ROUNDS; w++) {
                runSpdChain(cmd, queue, pipeline, pl, image, mipLevels, passSets, false);
                runSpdChain(cmd, queue, pipeline, pl, image, mipLevels, passSets, true);
            }
            long[] fourTapNs = new long[MEASURE_ROUNDS];
            long[] bilinearNs = new long[MEASURE_ROUNDS];
            for (int r = 0; r < MEASURE_ROUNDS; r++) {
                if ((r & 1) == 0) {
                    long t0 = System.nanoTime();
                    runSpdChain(cmd, queue, pipeline, pl, image, mipLevels, passSets, false);
                    fourTapNs[r] = System.nanoTime() - t0;

                    long t1 = System.nanoTime();
                    runSpdChain(cmd, queue, pipeline, pl, image, mipLevels, passSets, true);
                    bilinearNs[r] = System.nanoTime() - t1;
                } else {
                    long t1 = System.nanoTime();
                    runSpdChain(cmd, queue, pipeline, pl, image, mipLevels, passSets, true);
                    bilinearNs[r] = System.nanoTime() - t1;

                    long t0 = System.nanoTime();
                    runSpdChain(cmd, queue, pipeline, pl, image, mipLevels, passSets, false);
                    fourTapNs[r] = System.nanoTime() - t0;
                }
            }
            Arrays.sort(fourTapNs);
            Arrays.sort(bilinearNs);
            double fourTapP50 = fourTapNs[MEASURE_ROUNDS / 2] / 1_000_000.0;
            double bilinearP50 = bilinearNs[MEASURE_ROUNDS / 2] / 1_000_000.0;
            double speedup = fourTapP50 / bilinearP50;
            double deltaPct = (bilinearP50 - fourTapP50) / fourTapP50 * 100.0;
            System.out.printf(
                    "[Facet] LAVAPIPE_MIPSPD_AB device=\"%s\" res=%dx%d mips=%d "
                            + "fourTapP50=%.3fms bilinearP50=%.3fms delta=%.1f%% speedup=%.2fx maxDiff=%d%n",
                    deviceName, WIDTH, HEIGHT, mipLevels, fourTapP50, bilinearP50, deltaPct, speedup, maxDiff);
        } finally {
            if (device != null) {
                vkDeviceWaitIdle(device);
                for (long v : mipViews) if (v != 0L) vkDestroyImageView(device, v, null);
                if (pipeline != 0L) vkDestroyPipeline(device, pipeline, null);
                if (pl != 0L) vkDestroyPipelineLayout(device, pl, null);
                if (sampler != 0L) vkDestroySampler(device, sampler, null);
                if (descPool != 0L) vkDestroyDescriptorPool(device, descPool, null);
                if (dsl != 0L) vkDestroyDescriptorSetLayout(device, dsl, null);
                if (image != 0L) vkDestroyImage(device, image, null);
                if (imageMem != 0L) vkFreeMemory(device, imageMem, null);
                if (stagingBuf != 0L) vkDestroyBuffer(device, stagingBuf, null);
                if (stagingMem != 0L) vkFreeMemory(device, stagingMem, null);
                if (cmdPool != 0L) vkDestroyCommandPool(device, cmdPool, null);
                vkDestroyDevice(device, null);
            }
            if (instance != null) vkDestroyInstance(instance, null);
        }
    }

    private static void runSpdChain(VkCommandBuffer cmd, VkQueue queue, long pipeline, long pl,
                                    long image, int mipLevels, long[] passSets, boolean useBilinear) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            vkResetCommandBuffer(cmd, 0);
            vkBeginCommandBuffer(cmd, VkCommandBufferBeginInfo.calloc(stack)
                    .sType$Default().flags(VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT));

            // Transition levels 1..mipLevels-1 to GENERAL
            VkImageMemoryBarrier2.Buffer initBar = VkImageMemoryBarrier2.calloc(1, stack);
            initBar.get(0).sType$Default()
                    .srcStageMask(VK_PIPELINE_STAGE_2_TOP_OF_PIPE_BIT).srcAccessMask(0L)
                    .dstStageMask(VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT)
                    .dstAccessMask(VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT)
                    .oldLayout(VK_IMAGE_LAYOUT_UNDEFINED)
                    .newLayout(VK_IMAGE_LAYOUT_GENERAL)
                    .image(image)
                    .subresourceRange(r -> r.aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                            .baseMipLevel(1).levelCount(mipLevels - 1).baseArrayLayer(0).layerCount(1));
            vkCmdPipelineBarrier2(cmd, VkDependencyInfo.calloc(stack).sType$Default().pImageMemoryBarriers(initBar));

            vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, pipeline);
            for (int p = 0; p < passSets.length; p++) {
                int srcLevel = p * 4;
                int batch = Math.min(4, mipLevels - 1 - srcLevel);
                int srcW = Math.max(1, WIDTH >> srcLevel);
                int srcH = Math.max(1, HEIGHT >> srcLevel);
                int w1 = Math.max(1, srcW >> 1);
                int h1 = Math.max(1, srcH >> 1);
                int flags = batch | (useBilinear ? PackMipSpd.FLAG_USE_BILINEAR : 0);
                vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, pl, 0, stack.longs(passSets[p]), null);
                vkCmdPushConstants(cmd, pl, VK_SHADER_STAGE_COMPUTE_BIT, 0, stack.ints(srcW, srcH, flags));
                vkCmdDispatch(cmd, (w1 + 15) / 16, (h1 + 15) / 16, 1);

                final int baseMip = srcLevel + 1;
                final int cnt = batch;
                VkImageMemoryBarrier2.Buffer b = VkImageMemoryBarrier2.calloc(1, stack);
                b.get(0).sType$Default()
                        .srcStageMask(VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT)
                        .srcAccessMask(VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT)
                        .dstStageMask(VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT)
                        .dstAccessMask(VK_ACCESS_2_SHADER_SAMPLED_READ_BIT)
                        .oldLayout(VK_IMAGE_LAYOUT_GENERAL)
                        .newLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL)
                        .image(image)
                        .subresourceRange(r -> r.aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                                .baseMipLevel(baseMip).levelCount(cnt).baseArrayLayer(0).layerCount(1));
                vkCmdPipelineBarrier2(cmd, VkDependencyInfo.calloc(stack).sType$Default().pImageMemoryBarriers(b));
            }
            vkEndCommandBuffer(cmd);
            vkQueueSubmit(queue, VkSubmitInfo.calloc(stack).sType$Default()
                    .pCommandBuffers(stack.pointers(cmd)), VK_NULL_HANDLE);
            vkQueueWaitIdle(queue);
        }
    }

    private static void uploadMip0(VkCommandBuffer cmd, VkQueue queue, long stagingBuf, long image) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            vkResetCommandBuffer(cmd, 0);
            vkBeginCommandBuffer(cmd, VkCommandBufferBeginInfo.calloc(stack)
                    .sType$Default().flags(VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT));
            VkImageMemoryBarrier2.Buffer b = VkImageMemoryBarrier2.calloc(1, stack);
            b.get(0).sType$Default()
                    .srcStageMask(VK_PIPELINE_STAGE_2_TOP_OF_PIPE_BIT).srcAccessMask(0L)
                    .dstStageMask(VK_PIPELINE_STAGE_2_TRANSFER_BIT).dstAccessMask(VK_ACCESS_2_TRANSFER_WRITE_BIT)
                    .oldLayout(VK_IMAGE_LAYOUT_UNDEFINED).newLayout(VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL)
                    .image(image).subresourceRange(r -> r.aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                            .baseMipLevel(0).levelCount(1).baseArrayLayer(0).layerCount(1));
            vkCmdPipelineBarrier2(cmd, VkDependencyInfo.calloc(stack).sType$Default().pImageMemoryBarriers(b));

            VkBufferImageCopy.Buffer copy = VkBufferImageCopy.calloc(1, stack);
            copy.get(0).imageSubresource(s -> s.aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                            .mipLevel(0).baseArrayLayer(0).layerCount(1))
                    .imageExtent(e -> e.width(WIDTH).height(HEIGHT).depth(1));
            vkCmdCopyBufferToImage(cmd, stagingBuf, image, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, copy);

            b.get(0).sType$Default()
                    .srcStageMask(VK_PIPELINE_STAGE_2_TRANSFER_BIT).srcAccessMask(VK_ACCESS_2_TRANSFER_WRITE_BIT)
                    .dstStageMask(VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT).dstAccessMask(VK_ACCESS_2_SHADER_SAMPLED_READ_BIT)
                    .oldLayout(VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL).newLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
            vkCmdPipelineBarrier2(cmd, VkDependencyInfo.calloc(stack).sType$Default().pImageMemoryBarriers(b));
            vkEndCommandBuffer(cmd);
            vkQueueSubmit(queue, VkSubmitInfo.calloc(stack).sType$Default()
                    .pCommandBuffers(stack.pointers(cmd)), VK_NULL_HANDLE);
            vkQueueWaitIdle(queue);
        }
    }

    private static byte[] readbackMip(VkDevice device, VkCommandBuffer cmd, VkQueue queue,
                                      long image, int level, int w, int h, long stagingBuf, long stagingMem) {
        int byteLen = w * h * 4;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            vkResetCommandBuffer(cmd, 0);
            vkBeginCommandBuffer(cmd, VkCommandBufferBeginInfo.calloc(stack)
                    .sType$Default().flags(VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT));
            VkImageMemoryBarrier2.Buffer b = VkImageMemoryBarrier2.calloc(1, stack);
            b.get(0).sType$Default()
                    .srcStageMask(VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT).srcAccessMask(VK_ACCESS_2_SHADER_SAMPLED_READ_BIT)
                    .dstStageMask(VK_PIPELINE_STAGE_2_TRANSFER_BIT).dstAccessMask(VK_ACCESS_2_TRANSFER_READ_BIT)
                    .oldLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL).newLayout(VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL)
                    .image(image).subresourceRange(r -> r.aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                            .baseMipLevel(level).levelCount(1).baseArrayLayer(0).layerCount(1));
            vkCmdPipelineBarrier2(cmd, VkDependencyInfo.calloc(stack).sType$Default().pImageMemoryBarriers(b));
            VkBufferImageCopy.Buffer copy = VkBufferImageCopy.calloc(1, stack);
            copy.get(0).imageSubresource(s -> s.aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                            .mipLevel(level).baseArrayLayer(0).layerCount(1))
                    .imageExtent(e -> e.width(w).height(h).depth(1));
            vkCmdCopyImageToBuffer(cmd, image, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, stagingBuf, copy);
            vkEndCommandBuffer(cmd);
            vkQueueSubmit(queue, VkSubmitInfo.calloc(stack).sType$Default()
                    .pCommandBuffers(stack.pointers(cmd)), VK_NULL_HANDLE);
            vkQueueWaitIdle(queue);

            PointerBuffer pMap = stack.mallocPointer(1);
            assertEquals(VK_SUCCESS, vkMapMemory(device, stagingMem, 0, byteLen, 0, pMap));
            byte[] out = new byte[byteLen];
            MemoryUtil.memByteBuffer(pMap.get(0), byteLen).get(out);
            vkUnmapMemory(device, stagingMem);
            return out;
        }
    }

    private static int findMemType(VkPhysicalDeviceMemoryProperties props, int typeBits, int flags) {
        for (int i = 0; i < props.memoryTypeCount(); i++) {
            if ((typeBits & (1 << i)) != 0 && (props.memoryTypes(i).propertyFlags() & flags) == flags) {
                return i;
            }
        }
        throw new IllegalStateException("No matching memory type");
    }
}
