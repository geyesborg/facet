/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.shader.compiler;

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
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;
import static org.lwjgl.vulkan.VK13.*;

/**
 * Unit contract + live Lavapipe 1280x720 A/B GPU benchmark and pixel-equivalence test for
 * {@link SpirvConstPowPass}.
 */
class SpirvConstPowPassLavapipeTest {

    private static final int WIDTH = 1280;
    private static final int HEIGHT = 720;
    private static final int WARMUP_ROUNDS = 4;
    private static final int MEASURE_ROUNDS = 15;

    private static final String FULLSCREEN_VERT = """
            #version 450
            layout(location = 0) out vec2 vUv;
            void main() {
                vec2 p = vec2((gl_VertexIndex & 1) * 4.0 - 1.0, (gl_VertexIndex & 2) * 2.0 - 1.0);
                vUv = p * 0.5 + 0.5;
                gl_Position = vec4(p, 0.0, 1.0);
            }
            """;

    /**
     * Realistic BSL/Complementary-style deferred lighting / specular / fog / gamma fragment
     * shader using constant-exponent pow() on scalar and vec3 values.
     */
    private static final String POW_HEAVY_FRAG = """
            #version 450
            layout(location = 0) in vec2 vUv;
            layout(location = 0) out vec4 outColor;
            void main() {
                vec3 col = vec3(vUv.x * 0.8 + 0.1, vUv.y * 0.8 + 0.1, 0.35 + 0.4 * vUv.x * vUv.y);
                float ndotl = clamp(vUv.x * 0.7 + vUv.y * 0.3, 0.01, 0.99);
                float fresnel = clamp(1.0 - ndotl, 0.01, 0.99);
                for (int i = 0; i < 8; i++) {
                    // Linearize (pow 2.0), specular (pow 8.0, 4.0), fresnel (pow 5.0),
                    // atmospheric scattering (pow 3.0, 6.0, 1.5, 2.5), gamma/invsqrt (pow 0.5, -0.5).
                    vec3 lin = pow(col, vec3(2.0));
                    float spec = pow(ndotl, 8.0) * 0.35 + pow(ndotl, 4.0) * 0.25 + pow(fresnel, 5.0) * 0.15
                            + pow(ndotl, 16.0) * 0.1 + pow(ndotl, 32.0) * 0.08 + pow(ndotl, 64.0) * 0.07;
                    float fog = pow(ndotl, 3.0) + pow(fresnel, 6.0) * 0.25;
                    float att = pow(ndotl + 0.2, 1.5) + pow(fresnel + 0.2, 2.5);
                    float invS = pow(ndotl + 0.5, -0.5) * 0.15 + pow(ndotl + 0.1, 0.25) * 0.1;
                    vec3 lit = lin * (0.6 + 0.2 * spec + 0.1 * fog + 0.05 * att + 0.05 * invS);
                    col = clamp(pow(max(lit, vec3(1e-4)), vec3(0.5)), vec3(0.02), vec3(0.98));
                    ndotl = clamp(col.r * 0.5 + col.g * 0.4 + 0.05, 0.01, 0.99);
                    fresnel = clamp(1.0 - ndotl, 0.01, 0.99);
                }
                // Non-supported exponent must stay untouched and match exactly.
                vec3 graded = pow(col, vec3(2.2));
                outColor = vec4(clamp(graded, 0.0, 1.0), 1.0);
            }
            """;

    @Test
    void rewritesAllSupportedScalarAndVectorExponentsIdempotently() {
        byte[] rawBytes = ModShaderCompiler.compile(POW_HEAVY_FRAG, false);
        int[] rawWords = bytesToWords(rawBytes);

        SpirvConstPowPass.Result first = SpirvConstPowPass.rewriteWithStats(rawWords);
        assertTrue(first.rewrittenCount() >= 8,
                "Expected >= 8 constant-exponent Pow ops rewritten, got " + first.rewrittenCount());
        assertEquals(1, countGlslPowOps(first.words()),
                "Only the non-supported pow(col, vec3(2.2)) should remain");

        // Idempotency: second run must be a no-op returning the same array.
        SpirvConstPowPass.Result second = SpirvConstPowPass.rewriteWithStats(first.words());
        assertEquals(0, second.rewrittenCount());
        assertSame(first.words(), second.words());
    }

    @Test
    void lavapipeAbBenchmarkShowsSpeedupAndPixelEquivalence() {
        byte[] vertBytes = ModShaderCompiler.compile(FULLSCREEN_VERT, true);
        byte[] fragBaselineBytes = ModShaderCompiler.compile(POW_HEAVY_FRAG, false);
        int[] fragBaselineWords = bytesToWords(fragBaselineBytes);
        SpirvConstPowPass.Result optResult = SpirvConstPowPass.rewriteWithStats(fragBaselineWords);
        assertTrue(optResult.rewrittenCount() >= 8);
        byte[] fragOptBytes = wordsToBytes(optResult.words());

        VkInstance instance = null;
        VkDevice device = null;
        long cmdPool = 0L;
        long pipelineLayout = 0L;
        long pipeBase = 0L;
        long pipeOpt = 0L;
        long colorImage = 0L;
        long colorMem = 0L;
        long colorView = 0L;
        long readbackBuf = 0L;
        long readbackMem = 0L;

        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkApplicationInfo appInfo = VkApplicationInfo.calloc(stack)
                    .sType$Default()
                    .pApplicationName(stack.UTF8("facet-constpow-bench"))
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
            int gfxFamily = -1;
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
                    if ((qProps.get(q).queueFlags() & VK_QUEUE_GRAPHICS_BIT) != 0) {
                        fam = q;
                        break;
                    }
                }
                if (fam >= 0 && (phys == null || props.deviceType() == VK_PHYSICAL_DEVICE_TYPE_CPU)) {
                    phys = cand;
                    gfxFamily = fam;
                    deviceName = props.deviceNameString();
                    if (props.deviceType() == VK_PHYSICAL_DEVICE_TYPE_CPU) break;
                }
            }
            Assumptions.assumeTrue(phys != null && gfxFamily >= 0, "No graphics queue");

            VkPhysicalDeviceVulkan13Features f13 = VkPhysicalDeviceVulkan13Features.calloc(stack)
                    .sType$Default().dynamicRendering(true).synchronization2(true);
            VkDeviceQueueCreateInfo.Buffer qci = VkDeviceQueueCreateInfo.calloc(1, stack);
            qci.get(0).sType$Default().queueFamilyIndex(gfxFamily).pQueuePriorities(stack.floats(1.0f));
            VkDeviceCreateInfo dci = VkDeviceCreateInfo.calloc(stack)
                    .sType$Default().pNext(f13).pQueueCreateInfos(qci);
            PointerBuffer pDev = stack.mallocPointer(1);
            res = vkCreateDevice(phys, dci, null, pDev);
            Assumptions.assumeTrue(res == VK_SUCCESS, "Vulkan 1.3 device failed: " + res);
            device = new VkDevice(pDev.get(0), phys, dci);

            PointerBuffer pQueue = stack.mallocPointer(1);
            vkGetDeviceQueue(device, gfxFamily, 0, pQueue);
            VkQueue queue = new VkQueue(pQueue.get(0), device);

            LongBuffer handle = stack.mallocLong(1);
            assertEquals(VK_SUCCESS, vkCreateCommandPool(device,
                    VkCommandPoolCreateInfo.calloc(stack).sType$Default()
                            .flags(VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT)
                            .queueFamilyIndex(gfxFamily), null, handle));
            cmdPool = handle.get(0);
            PointerBuffer pCmd = stack.mallocPointer(1);
            assertEquals(VK_SUCCESS, vkAllocateCommandBuffers(device,
                    VkCommandBufferAllocateInfo.calloc(stack).sType$Default()
                            .commandPool(cmdPool).level(VK_COMMAND_BUFFER_LEVEL_PRIMARY)
                            .commandBufferCount(1), pCmd));
            VkCommandBuffer cmd = new VkCommandBuffer(pCmd.get(0), device);

            // Create 1280x720 RGBA8 color image
            VkPhysicalDeviceMemoryProperties memProps = VkPhysicalDeviceMemoryProperties.calloc(stack);
            vkGetPhysicalDeviceMemoryProperties(phys, memProps);
            assertEquals(VK_SUCCESS, vkCreateImage(device,
                    VkImageCreateInfo.calloc(stack).sType$Default()
                            .imageType(VK_IMAGE_TYPE_2D)
                            .format(VK_FORMAT_R8G8B8A8_UNORM)
                            .extent(e -> e.width(WIDTH).height(HEIGHT).depth(1))
                            .mipLevels(1).arrayLayers(1)
                            .samples(VK_SAMPLE_COUNT_1_BIT)
                            .tiling(VK_IMAGE_TILING_OPTIMAL)
                            .usage(VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT | VK_IMAGE_USAGE_TRANSFER_SRC_BIT)
                            .initialLayout(VK_IMAGE_LAYOUT_UNDEFINED), null, handle));
            colorImage = handle.get(0);
            VkMemoryRequirements req = VkMemoryRequirements.calloc(stack);
            vkGetImageMemoryRequirements(device, colorImage, req);
            assertEquals(VK_SUCCESS, vkAllocateMemory(device,
                    VkMemoryAllocateInfo.calloc(stack).sType$Default()
                            .allocationSize(req.size())
                            .memoryTypeIndex(findMemType(memProps, req.memoryTypeBits(),
                                    VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT)), null, handle));
            colorMem = handle.get(0);
            assertEquals(VK_SUCCESS, vkBindImageMemory(device, colorImage, colorMem, 0L));
            assertEquals(VK_SUCCESS, vkCreateImageView(device,
                    VkImageViewCreateInfo.calloc(stack).sType$Default()
                            .image(colorImage).viewType(VK_IMAGE_VIEW_TYPE_2D)
                            .format(VK_FORMAT_R8G8B8A8_UNORM)
                            .subresourceRange(r -> r.aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                                    .baseMipLevel(0).levelCount(1).baseArrayLayer(0).layerCount(1)),
                    null, handle));
            colorView = handle.get(0);

            long imgBytes = (long) WIDTH * HEIGHT * 4L;
            assertEquals(VK_SUCCESS, vkCreateBuffer(device,
                    VkBufferCreateInfo.calloc(stack).sType$Default()
                            .size(imgBytes).usage(VK_BUFFER_USAGE_TRANSFER_DST_BIT), null, handle));
            readbackBuf = handle.get(0);
            vkGetBufferMemoryRequirements(device, readbackBuf, req);
            assertEquals(VK_SUCCESS, vkAllocateMemory(device,
                    VkMemoryAllocateInfo.calloc(stack).sType$Default()
                            .allocationSize(req.size())
                            .memoryTypeIndex(findMemType(memProps, req.memoryTypeBits(),
                                    VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT)),
                    null, handle));
            readbackMem = handle.get(0);
            assertEquals(VK_SUCCESS, vkBindBufferMemory(device, readbackBuf, readbackMem, 0L));

            assertEquals(VK_SUCCESS, vkCreatePipelineLayout(device,
                    VkPipelineLayoutCreateInfo.calloc(stack).sType$Default(), null, handle));
            pipelineLayout = handle.get(0);

            pipeBase = createFullscreenPipeline(device, stack, pipelineLayout, vertBytes, fragBaselineBytes);
            pipeOpt = createFullscreenPipeline(device, stack, pipelineLayout, vertBytes, fragOptBytes);

            // 1. Pixel equivalence verification
            byte[] pixelsBase = renderAndReadback(device, queue, cmd, pipeBase, colorImage, colorView,
                    readbackBuf, readbackMem, (int) imgBytes);
            byte[] pixelsOpt = renderAndReadback(device, queue, cmd, pipeOpt, colorImage, colorView,
                    readbackBuf, readbackMem, (int) imgBytes);
            int maxDiff = 0;
            for (int p = 0; p < pixelsBase.length; p++) {
                int diff = Math.abs((pixelsBase[p] & 0xFF) - (pixelsOpt[p] & 0xFF));
                if (diff > maxDiff) maxDiff = diff;
            }
            assertTrue(maxDiff <= 1, "Optimized pixels must match baseline within 1 LSB, got maxDiff=" + maxDiff);

            // 2. Interleaved A/B timing on Lavapipe
            for (int w = 0; w < WARMUP_ROUNDS; w++) {
                renderOnly(queue, cmd, pipeBase, colorImage, colorView);
                renderOnly(queue, cmd, pipeOpt, colorImage, colorView);
            }
            long[] baseNs = new long[MEASURE_ROUNDS];
            long[] optNs = new long[MEASURE_ROUNDS];
            for (int r = 0; r < MEASURE_ROUNDS; r++) {
                if ((r & 1) == 0) {
                    long t0 = System.nanoTime();
                    renderOnly(queue, cmd, pipeBase, colorImage, colorView);
                    baseNs[r] = System.nanoTime() - t0;

                    long t1 = System.nanoTime();
                    renderOnly(queue, cmd, pipeOpt, colorImage, colorView);
                    optNs[r] = System.nanoTime() - t1;
                } else {
                    long t1 = System.nanoTime();
                    renderOnly(queue, cmd, pipeOpt, colorImage, colorView);
                    optNs[r] = System.nanoTime() - t1;

                    long t0 = System.nanoTime();
                    renderOnly(queue, cmd, pipeBase, colorImage, colorView);
                    baseNs[r] = System.nanoTime() - t0;
                }
            }
            Arrays.sort(baseNs);
            Arrays.sort(optNs);
            double baseP50 = baseNs[MEASURE_ROUNDS / 2] / 1_000_000.0;
            double optP50 = optNs[MEASURE_ROUNDS / 2] / 1_000_000.0;
            double speedup = baseP50 / optP50;
            double deltaPct = (optP50 - baseP50) / baseP50 * 100.0;
            System.out.printf(
                    "[Facet] LAVAPIPE_CONSTPOW_AB device=\"%s\" res=%dx%d rewritten=%d "
                            + "baselineP50=%.3fms optP50=%.3fms delta=%.1f%% speedup=%.2fx maxChannelDiff=%d%n",
                    deviceName, WIDTH, HEIGHT, optResult.rewrittenCount(),
                    baseP50, optP50, deltaPct, speedup, maxDiff);
            assertTrue(optP50 < baseP50, "SpirvConstPowPass should beat baseline Pow on Lavapipe");
        } finally {
            if (device != null) {
                vkDeviceWaitIdle(device);
                if (pipeBase != 0L) vkDestroyPipeline(device, pipeBase, null);
                if (pipeOpt != 0L) vkDestroyPipeline(device, pipeOpt, null);
                if (pipelineLayout != 0L) vkDestroyPipelineLayout(device, pipelineLayout, null);
                if (colorView != 0L) vkDestroyImageView(device, colorView, null);
                if (colorImage != 0L) vkDestroyImage(device, colorImage, null);
                if (colorMem != 0L) vkFreeMemory(device, colorMem, null);
                if (readbackBuf != 0L) vkDestroyBuffer(device, readbackBuf, null);
                if (readbackMem != 0L) vkFreeMemory(device, readbackMem, null);
                if (cmdPool != 0L) vkDestroyCommandPool(device, cmdPool, null);
                vkDestroyDevice(device, null);
            }
            if (instance != null) vkDestroyInstance(instance, null);
        }
    }

    private static void renderOnly(VkQueue queue, VkCommandBuffer cmd, long pipeline,
                                   long colorImage, long colorView) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            vkResetCommandBuffer(cmd, 0);
            vkBeginCommandBuffer(cmd, VkCommandBufferBeginInfo.calloc(stack)
                    .sType$Default().flags(VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT));

            VkImageMemoryBarrier2.Buffer toColor = VkImageMemoryBarrier2.calloc(1, stack);
            toColor.get(0).sType$Default()
                    .srcStageMask(VK_PIPELINE_STAGE_2_TOP_OF_PIPE_BIT).srcAccessMask(0L)
                    .dstStageMask(VK_PIPELINE_STAGE_2_COLOR_ATTACHMENT_OUTPUT_BIT)
                    .dstAccessMask(VK_ACCESS_2_COLOR_ATTACHMENT_WRITE_BIT)
                    .oldLayout(VK_IMAGE_LAYOUT_UNDEFINED)
                    .newLayout(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL)
                    .image(colorImage)
                    .subresourceRange(r -> r.aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                            .baseMipLevel(0).levelCount(1).baseArrayLayer(0).layerCount(1));
            vkCmdPipelineBarrier2(cmd, VkDependencyInfo.calloc(stack)
                    .sType$Default().pImageMemoryBarriers(toColor));

            VkRenderingAttachmentInfo.Buffer att = VkRenderingAttachmentInfo.calloc(1, stack);
            att.get(0).sType$Default().imageView(colorView)
                    .imageLayout(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL)
                    .loadOp(VK_ATTACHMENT_LOAD_OP_DONT_CARE)
                    .storeOp(VK_ATTACHMENT_STORE_OP_STORE);
            vkCmdBeginRendering(cmd, VkRenderingInfo.calloc(stack).sType$Default()
                    .renderArea(a -> a.offset(o -> o.set(0, 0)).extent(e -> e.width(WIDTH).height(HEIGHT)))
                    .layerCount(1).pColorAttachments(att));
            vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, pipeline);
            VkViewport.Buffer vp = VkViewport.calloc(1, stack);
            vp.get(0).x(0).y(0).width(WIDTH).height(HEIGHT).minDepth(0f).maxDepth(1f);
            vkCmdSetViewport(cmd, 0, vp);
            VkRect2D.Buffer sc = VkRect2D.calloc(1, stack);
            sc.get(0).offset(o -> o.set(0, 0)).extent(e -> e.width(WIDTH).height(HEIGHT));
            vkCmdSetScissor(cmd, 0, sc);
            vkCmdDraw(cmd, 3, 1, 0, 0);
            vkCmdEndRendering(cmd);
            vkEndCommandBuffer(cmd);
            vkQueueSubmit(queue, VkSubmitInfo.calloc(stack).sType$Default()
                    .pCommandBuffers(stack.pointers(cmd)), VK_NULL_HANDLE);
            vkQueueWaitIdle(queue);
        }
    }

    private static byte[] renderAndReadback(VkDevice device, VkQueue queue, VkCommandBuffer cmd,
                                            long pipeline, long colorImage, long colorView,
                                            long readbackBuf, long readbackMem, int byteLen) {
        renderOnly(queue, cmd, pipeline, colorImage, colorView);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            vkResetCommandBuffer(cmd, 0);
            vkBeginCommandBuffer(cmd, VkCommandBufferBeginInfo.calloc(stack)
                    .sType$Default().flags(VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT));
            VkImageMemoryBarrier2.Buffer toSrc = VkImageMemoryBarrier2.calloc(1, stack);
            toSrc.get(0).sType$Default()
                    .srcStageMask(VK_PIPELINE_STAGE_2_COLOR_ATTACHMENT_OUTPUT_BIT)
                    .srcAccessMask(VK_ACCESS_2_COLOR_ATTACHMENT_WRITE_BIT)
                    .dstStageMask(VK_PIPELINE_STAGE_2_TRANSFER_BIT)
                    .dstAccessMask(VK_ACCESS_2_TRANSFER_READ_BIT)
                    .oldLayout(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL)
                    .newLayout(VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL)
                    .image(colorImage)
                    .subresourceRange(r -> r.aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                            .baseMipLevel(0).levelCount(1).baseArrayLayer(0).layerCount(1));
            vkCmdPipelineBarrier2(cmd, VkDependencyInfo.calloc(stack)
                    .sType$Default().pImageMemoryBarriers(toSrc));

            VkBufferImageCopy.Buffer region = VkBufferImageCopy.calloc(1, stack);
            region.get(0).bufferOffset(0).bufferRowLength(0).bufferImageHeight(0)
                    .imageSubresource(s -> s.aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                            .mipLevel(0).baseArrayLayer(0).layerCount(1))
                    .imageOffset(o -> o.set(0, 0, 0))
                    .imageExtent(e -> e.width(WIDTH).height(HEIGHT).depth(1));
            vkCmdCopyImageToBuffer(cmd, colorImage, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, readbackBuf, region);
            vkEndCommandBuffer(cmd);
            vkQueueSubmit(queue, VkSubmitInfo.calloc(stack).sType$Default()
                    .pCommandBuffers(stack.pointers(cmd)), VK_NULL_HANDLE);
            vkQueueWaitIdle(queue);

            PointerBuffer pMap = stack.mallocPointer(1);
            assertEquals(VK_SUCCESS, vkMapMemory(device, readbackMem, 0, byteLen, 0, pMap));
            byte[] out = new byte[byteLen];
            MemoryUtil.memByteBuffer(pMap.get(0), byteLen).get(out);
            vkUnmapMemory(device, readbackMem);
            return out;
        }
    }

    private static long createFullscreenPipeline(VkDevice device, MemoryStack stack, long layout,
                                                 byte[] vertSpv, byte[] fragSpv) {
        LongBuffer handle = stack.mallocLong(1);
        ByteBuffer vBuf = MemoryUtil.memAlloc(vertSpv.length).put(vertSpv).flip();
        ByteBuffer fBuf = MemoryUtil.memAlloc(fragSpv.length).put(fragSpv).flip();
        long vm = 0L, fm = 0L;
        try {
            assertEquals(VK_SUCCESS, vkCreateShaderModule(device,
                    VkShaderModuleCreateInfo.calloc(stack).sType$Default().pCode(vBuf), null, handle));
            vm = handle.get(0);
            assertEquals(VK_SUCCESS, vkCreateShaderModule(device,
                    VkShaderModuleCreateInfo.calloc(stack).sType$Default().pCode(fBuf), null, handle));
            fm = handle.get(0);

            VkPipelineShaderStageCreateInfo.Buffer stages = VkPipelineShaderStageCreateInfo.calloc(2, stack);
            stages.get(0).sType$Default().stage(VK_SHADER_STAGE_VERTEX_BIT).module(vm).pName(stack.UTF8("main"));
            stages.get(1).sType$Default().stage(VK_SHADER_STAGE_FRAGMENT_BIT).module(fm).pName(stack.UTF8("main"));

            VkPipelineColorBlendAttachmentState.Buffer blendAtt = VkPipelineColorBlendAttachmentState.calloc(1, stack);
            blendAtt.get(0).colorWriteMask(0xF);
            VkPipelineRenderingCreateInfo rend = VkPipelineRenderingCreateInfo.calloc(stack)
                    .sType$Default().pColorAttachmentFormats(stack.ints(VK_FORMAT_R8G8B8A8_UNORM));
            VkGraphicsPipelineCreateInfo.Buffer gpci = VkGraphicsPipelineCreateInfo.calloc(1, stack);
            gpci.get(0).sType$Default().pNext(rend).pStages(stages)
                    .pVertexInputState(VkPipelineVertexInputStateCreateInfo.calloc(stack).sType$Default())
                    .pInputAssemblyState(VkPipelineInputAssemblyStateCreateInfo.calloc(stack).sType$Default()
                            .topology(VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST))
                    .pViewportState(VkPipelineViewportStateCreateInfo.calloc(stack).sType$Default()
                            .viewportCount(1).scissorCount(1))
                    .pRasterizationState(VkPipelineRasterizationStateCreateInfo.calloc(stack).sType$Default()
                            .polygonMode(VK_POLYGON_MODE_FILL).cullMode(VK_CULL_MODE_NONE).lineWidth(1.0f))
                    .pMultisampleState(VkPipelineMultisampleStateCreateInfo.calloc(stack).sType$Default()
                            .rasterizationSamples(VK_SAMPLE_COUNT_1_BIT))
                    .pColorBlendState(VkPipelineColorBlendStateCreateInfo.calloc(stack).sType$Default()
                            .pAttachments(blendAtt))
                    .pDynamicState(VkPipelineDynamicStateCreateInfo.calloc(stack).sType$Default()
                            .pDynamicStates(stack.ints(VK_DYNAMIC_STATE_VIEWPORT, VK_DYNAMIC_STATE_SCISSOR)))
                    .layout(layout);
            assertEquals(VK_SUCCESS, vkCreateGraphicsPipelines(device, VK_NULL_HANDLE, gpci, null, handle));
            return handle.get(0);
        } finally {
            if (vm != 0L) vkDestroyShaderModule(device, vm, null);
            if (fm != 0L) vkDestroyShaderModule(device, fm, null);
            MemoryUtil.memFree(vBuf);
            MemoryUtil.memFree(fBuf);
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

    private static int countGlslPowOps(int[] words) {
        int count = 0;
        int i = 5;
        while (i < words.length) {
            int wc = (words[i] >>> 16) & 0xFFFF;
            int op = words[i] & 0xFFFF;
            if (op == 12 && wc == 7 && words[i + 4] == 26) {
                count++;
            }
            i += wc;
        }
        return count;
    }

    private static int[] bytesToWords(byte[] bytes) {
        int[] words = new int[bytes.length / 4];
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().get(words);
        return words;
    }

    private static byte[] wordsToBytes(int[] words) {
        byte[] bytes = new byte[words.length * 4];
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().put(words);
        return bytes;
    }
}
