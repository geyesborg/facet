/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.VkApplicationInfo;
import org.lwjgl.vulkan.VkBufferMemoryBarrier2;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkCommandBufferAllocateInfo;
import org.lwjgl.vulkan.VkCommandBufferBeginInfo;
import org.lwjgl.vulkan.VkCommandPoolCreateInfo;
import org.lwjgl.vulkan.VkComputePipelineCreateInfo;
import org.lwjgl.vulkan.VkDependencyInfo;
import org.lwjgl.vulkan.VkDescriptorBufferInfo;
import org.lwjgl.vulkan.VkDescriptorPoolCreateInfo;
import org.lwjgl.vulkan.VkDescriptorPoolSize;
import org.lwjgl.vulkan.VkDescriptorSetAllocateInfo;
import org.lwjgl.vulkan.VkDescriptorSetLayoutBinding;
import org.lwjgl.vulkan.VkDescriptorSetLayoutCreateInfo;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkDeviceCreateInfo;
import org.lwjgl.vulkan.VkDeviceQueueCreateInfo;
import org.lwjgl.vulkan.VkInstance;
import org.lwjgl.vulkan.VkInstanceCreateInfo;
import org.lwjgl.vulkan.VkPhysicalDevice;
import org.lwjgl.vulkan.VkPhysicalDeviceProperties;
import org.lwjgl.vulkan.VkPhysicalDeviceVulkan13Features;
import org.lwjgl.vulkan.VkPipelineLayoutCreateInfo;
import org.lwjgl.vulkan.VkPushConstantRange;
import org.lwjgl.vulkan.VkQueue;
import org.lwjgl.vulkan.VkQueueFamilyProperties;
import org.lwjgl.vulkan.VkShaderModuleCreateInfo;
import org.lwjgl.vulkan.VkSubmitInfo;
import org.lwjgl.vulkan.VkWriteDescriptorSet;
import org.soutalab.facet.core.shader.GlVertexLayout;
import org.soutalab.facet.core.shader.PackVertexRepack;
import org.soutalab.facet.vulkan.SpirvShaders;

import java.lang.foreign.MemorySegment;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;
import java.nio.LongBuffer;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.lwjgl.vulkan.VK13.*;

/**
 * Live Lavapipe A/B benchmark and bit-exact verification for {@link PackGpuVertexRepack}'s
 * single-dispatch megakernel batch mode ({@code BATCH_MODE_BIT | jobCount}) against the
 * legacy per-job dispatch loop ({@code jobCount} push constants + {@code jobCount} dispatches).
 */
class PackGpuVertexRepackLavapipeBenchmarkTest {

    private static final int JOB_COUNT = 256;
    private static final int WARMUP_ROUNDS = 5;
    private static final int MEASURE_ROUNDS = 25;

    @Test
    void singleDispatchMegakernelMatchesPerJobBitExactAndBeatsLegacyOnLavapipe() {
        VkInstance instance = null;
        VkDevice device = null;
        long cmdPool = 0L;
        long dsl = 0L;
        long pl = 0L;
        long pipeline = 0L;
        long descPool = 0L;
        PackGpuBuffer rawBuf = null;
        PackGpuBuffer jobBuf = null;
        PackGpuBuffer outBuf = null;

        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkApplicationInfo appInfo = VkApplicationInfo.calloc(stack)
                    .sType$Default()
                    .pApplicationName(stack.UTF8("facet-repack-bench"))
                    .apiVersion(VK_API_VERSION_1_3);
            VkInstanceCreateInfo ici = VkInstanceCreateInfo.calloc(stack)
                    .sType$Default()
                    .pApplicationInfo(appInfo);
            PointerBuffer pInst = stack.mallocPointer(1);
            int res;
            try {
                res = vkCreateInstance(ici, null, pInst);
            } catch (Throwable t) {
                Assumptions.assumeTrue(false, "Vulkan loader unavailable: " + t.getMessage());
                return;
            }
            Assumptions.assumeTrue(res == VK_SUCCESS, "Vulkan instance unavailable: " + res);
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
                    if (props.deviceType() == VK_PHYSICAL_DEVICE_TYPE_CPU) {
                        break;
                    }
                }
            }
            Assumptions.assumeTrue(phys != null && computeFamily >= 0, "No compute queue");

            VkPhysicalDeviceVulkan13Features f13 = VkPhysicalDeviceVulkan13Features.calloc(stack)
                    .sType$Default()
                    .synchronization2(true);
            VkDeviceQueueCreateInfo.Buffer qci = VkDeviceQueueCreateInfo.calloc(1, stack);
            qci.get(0).sType$Default().queueFamilyIndex(computeFamily).pQueuePriorities(stack.floats(1.0f));
            VkDeviceCreateInfo dci = VkDeviceCreateInfo.calloc(stack)
                    .sType$Default()
                    .pNext(f13)
                    .pQueueCreateInfos(qci);
            PointerBuffer pDev = stack.mallocPointer(1);
            res = vkCreateDevice(phys, dci, null, pDev);
            Assumptions.assumeTrue(res == VK_SUCCESS, "Vulkan 1.3 device creation failed: " + res);
            device = new VkDevice(pDev.get(0), phys, dci);

            PointerBuffer pQueue = stack.mallocPointer(1);
            vkGetDeviceQueue(device, computeFamily, 0, pQueue);
            VkQueue queue = new VkQueue(pQueue.get(0), device);

            LongBuffer handle = stack.mallocLong(1);
            assertEquals(VK_SUCCESS, vkCreateCommandPool(device,
                    VkCommandPoolCreateInfo.calloc(stack).sType$Default()
                            .flags(VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT)
                            .queueFamilyIndex(computeFamily),
                    null, handle));
            cmdPool = handle.get(0);

            PointerBuffer pCmd = stack.mallocPointer(1);
            assertEquals(VK_SUCCESS, vkAllocateCommandBuffers(device,
                    VkCommandBufferAllocateInfo.calloc(stack).sType$Default()
                            .commandPool(cmdPool)
                            .level(VK_COMMAND_BUFFER_LEVEL_PRIMARY)
                            .commandBufferCount(1),
                    pCmd));
            VkCommandBuffer cmd = new VkCommandBuffer(pCmd.get(0), device);

            VkDescriptorSetLayoutBinding.Buffer bindings = VkDescriptorSetLayoutBinding.calloc(3, stack);
            for (int i = 0; i < 3; i++) {
                bindings.get(i).binding(i).descriptorType(VK_DESCRIPTOR_TYPE_STORAGE_BUFFER)
                        .descriptorCount(1).stageFlags(VK_SHADER_STAGE_COMPUTE_BIT);
            }
            assertEquals(VK_SUCCESS, vkCreateDescriptorSetLayout(device,
                    VkDescriptorSetLayoutCreateInfo.calloc(stack).sType$Default().pBindings(bindings),
                    null, handle));
            dsl = handle.get(0);

            VkPushConstantRange.Buffer pushRange = VkPushConstantRange.calloc(1, stack);
            pushRange.get(0).stageFlags(VK_SHADER_STAGE_COMPUTE_BIT).offset(0).size(4);
            assertEquals(VK_SUCCESS, vkCreatePipelineLayout(device,
                    VkPipelineLayoutCreateInfo.calloc(stack).sType$Default()
                            .pSetLayouts(stack.longs(dsl)).pPushConstantRanges(pushRange),
                    null, handle));
            pl = handle.get(0);

            ByteBuffer spirv = SpirvShaders.load("pack_vertex_repack.comp");
            long sm = 0L;
            try {
                assertEquals(VK_SUCCESS, vkCreateShaderModule(device,
                        VkShaderModuleCreateInfo.calloc(stack).sType$Default().pCode(spirv), null, handle));
                sm = handle.get(0);
                VkComputePipelineCreateInfo.Buffer cpInfo = VkComputePipelineCreateInfo.calloc(1, stack);
                cpInfo.get(0).sType$Default().layout(pl);
                cpInfo.get(0).stage().sType$Default().stage(VK_SHADER_STAGE_COMPUTE_BIT)
                        .module(sm).pName(stack.UTF8("main"));
                assertEquals(VK_SUCCESS, vkCreateComputePipelines(device, VK_NULL_HANDLE, cpInfo, null, handle));
                pipeline = handle.get(0);
            } finally {
                if (sm != 0L) vkDestroyShaderModule(device, sm, null);
                MemoryUtil.memFree(spirv);
            }

            VkDescriptorPoolSize.Buffer dpSize = VkDescriptorPoolSize.calloc(1, stack);
            dpSize.get(0).type(VK_DESCRIPTOR_TYPE_STORAGE_BUFFER).descriptorCount(3);
            assertEquals(VK_SUCCESS, vkCreateDescriptorPool(device,
                    VkDescriptorPoolCreateInfo.calloc(stack).sType$Default().maxSets(1).pPoolSizes(dpSize),
                    null, handle));
            descPool = handle.get(0);
            assertEquals(VK_SUCCESS, vkAllocateDescriptorSets(device,
                    VkDescriptorSetAllocateInfo.calloc(stack).sType$Default()
                            .descriptorPool(descPool).pSetLayouts(stack.longs(dsl)), handle));
            long descSet = handle.get(0);

            // Build 256 realistic Lane 2 entity/particle/GUI jobs (mix of small 72..240 expanded verts)
            List<PackVertexRepack.Attribute> attrs = List.of(
                    new PackVertexRepack.Attribute("iris_Vertex", 3, PackVertexRepack.Scalar.FLOAT, 0),
                    new PackVertexRepack.Attribute("iris_Color", 4, PackVertexRepack.Scalar.FLOAT, 1),
                    new PackVertexRepack.Attribute("iris_MultiTexCoord0", 2, PackVertexRepack.Scalar.FLOAT, 2),
                    new PackVertexRepack.Attribute("iris_MultiTexCoord1", 2, PackVertexRepack.Scalar.FLOAT, 3),
                    new PackVertexRepack.Attribute("iris_Normal", 3, PackVertexRepack.Scalar.FLOAT, 4),
                    new PackVertexRepack.Attribute("mc_midTexCoord", 2, PackVertexRepack.Scalar.FLOAT, 5),
                    new PackVertexRepack.Attribute("at_tangent", 4, PackVertexRepack.Scalar.FLOAT, 13)
            );
            int outStrideBytes = PackVertexRepack.expandedStrideBytes(attrs);
            int formatId = 8; // pos + tex + color + normal (28 bytes)
            int inStride = GlVertexLayout.layout(formatId).strideBytes();
            int[] expandedCounts = new int[JOB_COUNT];
            int[] vertCounts = new int[JOB_COUNT];
            long totalRawBytes = 0L;
            long totalOutBytes = 0L;
            int totalExpandedVerts = 0;
            Random rng = new Random(1207L);
            for (int j = 0; j < JOB_COUNT; j++) {
                int quads = 12 + (j % 28); // 12..39 quads -> 48..156 raw verts -> 72..234 expanded verts
                int vc = quads * 4;
                int exp = quads * 6;
                vertCounts[j] = vc;
                expandedCounts[j] = exp;
                totalRawBytes += ((long) vc * inStride + 3L) & ~3L;
                totalOutBytes += ((long) exp * outStrideBytes + 15L) & ~15L;
                totalExpandedVerts += exp;
            }

            rawBuf = new PackGpuBuffer(phys, device, totalRawBytes, PackGpuBuffer.USAGE_STORAGE);
            jobBuf = new PackGpuBuffer(phys, device, (long) JOB_COUNT * PackGpuVertexRepack.JOB_STRIDE_BYTES,
                    PackGpuBuffer.USAGE_STORAGE);
            outBuf = new PackGpuBuffer(phys, device, totalOutBytes,
                    PackGpuBuffer.USAGE_STORAGE | PackGpuBuffer.USAGE_VERTEX);

            VkDescriptorBufferInfo.Buffer bInfos = VkDescriptorBufferInfo.calloc(3, stack);
            bInfos.get(0).buffer(rawBuf.bufferHandle()).offset(0L).range(VK_WHOLE_SIZE);
            bInfos.get(1).buffer(jobBuf.bufferHandle()).offset(0L).range(VK_WHOLE_SIZE);
            bInfos.get(2).buffer(outBuf.bufferHandle()).offset(0L).range(VK_WHOLE_SIZE);
            VkWriteDescriptorSet.Buffer writes = VkWriteDescriptorSet.calloc(3, stack);
            for (int i = 0; i < 3; i++) {
                writes.get(i).sType$Default().dstSet(descSet).dstBinding(i)
                        .descriptorType(VK_DESCRIPTOR_TYPE_STORAGE_BUFFER)
                        .descriptorCount(1).pBufferInfo(bInfos.slice(i, 1));
            }
            vkUpdateDescriptorSets(device, writes, null);

            MemorySegment rawSeg = rawBuf.mapped();
            MemorySegment jobSeg = jobBuf.mapped();
            long rawOff = 0L;
            long outOff = 0L;
            int firstV = 0;
            for (int j = 0; j < JOB_COUNT; j++) {
                byte[] sample = buildQuadVertices(inStride, vertCounts[j], rng);
                MemorySegment.copy(MemorySegment.ofArray(sample), 0L, rawSeg, rawOff, sample.length);
                int endV = firstV + expandedCounts[j];
                PackGpuVertexRepack.writeJob(jobSeg, (long) j * PackGpuVertexRepack.JOB_STRIDE_BYTES,
                        (int) (rawOff >>> 2), (int) (outOff >>> 2),
                        vertCounts[j], expandedCounts[j], formatId, PackVertexRepack.GL_QUADS,
                        100 + j, -1, outStrideBytes >>> 2, attrs, PackVertexRepack.DrawConstants.NONE,
                        firstV, endV);
                rawOff += ((long) sample.length + 3L) & ~3L;
                outOff += ((long) expandedCounts[j] * outStrideBytes + 15L) & ~15L;
                firstV = endV;
            }

            // 1. Bit-exactness verification: Arm A (legacy per-job) vs Arm B (single-dispatch megakernel)
            byte[] outLegacy = new byte[(int) totalOutBytes];
            byte[] outBatched = new byte[(int) totalOutBytes];
            outBuf.mapped().fill((byte) 0xA5);
            runLegacyPerJob(cmd, queue, pipeline, pl, descSet, outBuf.bufferHandle(), totalOutBytes, expandedCounts);
            MemorySegment.copy(outBuf.mapped(), 0L, MemorySegment.ofArray(outLegacy), 0L, outLegacy.length);

            outBuf.mapped().fill((byte) 0x5A);
            runBatchedSingle(cmd, queue, pipeline, pl, descSet, outBuf.bufferHandle(), totalOutBytes,
                    JOB_COUNT, totalExpandedVerts);
            MemorySegment.copy(outBuf.mapped(), 0L, MemorySegment.ofArray(outBatched), 0L, outBatched.length);

            assertArrayEquals(outLegacy, outBatched,
                    "Single-dispatch megakernel output must be bit-identical to legacy per-job dispatch");

            // 2. Interleaved A/B timing on Lavapipe
            for (int w = 0; w < WARMUP_ROUNDS; w++) {
                runLegacyPerJob(cmd, queue, pipeline, pl, descSet, outBuf.bufferHandle(), totalOutBytes, expandedCounts);
                runBatchedSingle(cmd, queue, pipeline, pl, descSet, outBuf.bufferHandle(), totalOutBytes,
                        JOB_COUNT, totalExpandedVerts);
            }
            long[] legacyNs = new long[MEASURE_ROUNDS];
            long[] batchedNs = new long[MEASURE_ROUNDS];
            for (int r = 0; r < MEASURE_ROUNDS; r++) {
                if ((r & 1) == 0) {
                    long t0 = System.nanoTime();
                    runLegacyPerJob(cmd, queue, pipeline, pl, descSet, outBuf.bufferHandle(), totalOutBytes, expandedCounts);
                    legacyNs[r] = System.nanoTime() - t0;

                    long t1 = System.nanoTime();
                    runBatchedSingle(cmd, queue, pipeline, pl, descSet, outBuf.bufferHandle(), totalOutBytes,
                            JOB_COUNT, totalExpandedVerts);
                    batchedNs[r] = System.nanoTime() - t1;
                } else {
                    long t1 = System.nanoTime();
                    runBatchedSingle(cmd, queue, pipeline, pl, descSet, outBuf.bufferHandle(), totalOutBytes,
                            JOB_COUNT, totalExpandedVerts);
                    batchedNs[r] = System.nanoTime() - t1;

                    long t0 = System.nanoTime();
                    runLegacyPerJob(cmd, queue, pipeline, pl, descSet, outBuf.bufferHandle(), totalOutBytes, expandedCounts);
                    legacyNs[r] = System.nanoTime() - t0;
                }
            }
            Arrays.sort(legacyNs);
            Arrays.sort(batchedNs);
            double legacyP50 = legacyNs[MEASURE_ROUNDS / 2] / 1_000_000.0;
            double batchedP50 = batchedNs[MEASURE_ROUNDS / 2] / 1_000_000.0;
            double speedup = legacyP50 / batchedP50;
            double deltaPct = (batchedP50 - legacyP50) / legacyP50 * 100.0;
            System.out.printf(
                    "[Facet] LAVAPIPE_REPACK_MEGAKERNEL_AB device=\"%s\" jobs=%d verts=%d "
                            + "legacyP50=%.3fms batchedP50=%.3fms delta=%.1f%% speedup=%.2fx bitExact=true%n",
                    deviceName, JOB_COUNT, totalExpandedVerts, legacyP50, batchedP50, deltaPct, speedup);
            assertTrue(batchedP50 <= legacyP50 * 1.05,
                    "Batched single-dispatch should not regress vs per-job dispatch");
        } finally {
            if (device != null) {
                vkDeviceWaitIdle(device);
                if (rawBuf != null) rawBuf.close();
                if (jobBuf != null) jobBuf.close();
                if (outBuf != null) outBuf.close();
                if (pipeline != 0L) vkDestroyPipeline(device, pipeline, null);
                if (pl != 0L) vkDestroyPipelineLayout(device, pl, null);
                if (descPool != 0L) vkDestroyDescriptorPool(device, descPool, null);
                if (dsl != 0L) vkDestroyDescriptorSetLayout(device, dsl, null);
                if (cmdPool != 0L) vkDestroyCommandPool(device, cmdPool, null);
                vkDestroyDevice(device, null);
            }
            if (instance != null) {
                vkDestroyInstance(instance, null);
            }
        }
    }

    private static void runLegacyPerJob(VkCommandBuffer cmd, VkQueue queue, long pipeline, long pl,
                                        long descSet, long outBufHandle, long outBytes, int[] expandedCounts) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            vkResetCommandBuffer(cmd, 0);
            vkBeginCommandBuffer(cmd, VkCommandBufferBeginInfo.calloc(stack)
                    .sType$Default().flags(VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT));
            vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, pipeline);
            vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, pl, 0, stack.longs(descSet), null);
            IntBuffer push = stack.mallocInt(1);
            for (int j = 0; j < expandedCounts.length; j++) {
                push.put(0, j);
                vkCmdPushConstants(cmd, pl, VK_SHADER_STAGE_COMPUTE_BIT, 0, push);
                vkCmdDispatch(cmd, (expandedCounts[j] + 63) >>> 6, 1, 1);
            }
            emitHostReadBarrier(cmd, stack, outBufHandle, outBytes);
            vkEndCommandBuffer(cmd);
            vkQueueSubmit(queue, VkSubmitInfo.calloc(stack).sType$Default()
                    .pCommandBuffers(stack.pointers(cmd)), VK_NULL_HANDLE);
            vkQueueWaitIdle(queue);
        }
    }

    private static void runBatchedSingle(VkCommandBuffer cmd, VkQueue queue, long pipeline, long pl,
                                         long descSet, long outBufHandle, long outBytes,
                                         int jobCount, int totalExpandedVerts) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            vkResetCommandBuffer(cmd, 0);
            vkBeginCommandBuffer(cmd, VkCommandBufferBeginInfo.calloc(stack)
                    .sType$Default().flags(VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT));
            vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, pipeline);
            vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, pl, 0, stack.longs(descSet), null);
            vkCmdPushConstants(cmd, pl, VK_SHADER_STAGE_COMPUTE_BIT, 0,
                    stack.ints(PackGpuVertexRepack.BATCH_MODE_BIT | jobCount));
            vkCmdDispatch(cmd, (totalExpandedVerts + 63) >>> 6, 1, 1);
            emitHostReadBarrier(cmd, stack, outBufHandle, outBytes);
            vkEndCommandBuffer(cmd);
            vkQueueSubmit(queue, VkSubmitInfo.calloc(stack).sType$Default()
                    .pCommandBuffers(stack.pointers(cmd)), VK_NULL_HANDLE);
            vkQueueWaitIdle(queue);
        }
    }

    private static void emitHostReadBarrier(VkCommandBuffer cmd, MemoryStack stack, long outBuf, long outBytes) {
        VkBufferMemoryBarrier2.Buffer barrier = VkBufferMemoryBarrier2.calloc(1, stack);
        barrier.get(0)
                .sType$Default()
                .srcStageMask(VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT)
                .srcAccessMask(VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT)
                .dstStageMask(VK_PIPELINE_STAGE_2_HOST_BIT)
                .dstAccessMask(VK_ACCESS_2_HOST_READ_BIT)
                .srcQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                .dstQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                .buffer(outBuf)
                .offset(0L)
                .size(outBytes);
        vkCmdPipelineBarrier2(cmd, VkDependencyInfo.calloc(stack)
                .sType$Default().pBufferMemoryBarriers(barrier));
    }

    private static byte[] buildQuadVertices(int stride, int vertexCount, Random rng) {
        byte[] bytes = new byte[stride * vertexCount];
        ByteBuffer bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        for (int v = 0; v < vertexCount; v++) {
            int base = v * stride;
            int corner = v & 3;
            int group = v >>> 2;
            bb.putFloat(base, group * 1.5f + ((corner == 1 || corner == 2) ? 1.0f : 0.0f));
            bb.putFloat(base + 4, 64.0f + (group & 3));
            bb.putFloat(base + 8, ((corner == 2 || corner == 3) ? 1.0f : 0.0f));
            bb.putFloat(base + 12, (corner == 1 || corner == 2) ? 0.5f : 0.0f);
            bb.putFloat(base + 16, (corner == 2 || corner == 3) ? 0.5f : 0.0f);
            bb.put(base + 20, (byte) rng.nextInt(256));
            bb.put(base + 21, (byte) rng.nextInt(256));
            bb.put(base + 22, (byte) rng.nextInt(256));
            bb.put(base + 23, (byte) 255);
            bb.put(base + 24, (byte) 0);
            bb.put(base + 25, (byte) 127);
            bb.put(base + 26, (byte) 0);
            bb.put(base + 27, (byte) 0);
        }
        return bytes;
    }
}
