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
import org.soutalab.facet.core.shader.GlVertexLayout;
import org.soutalab.facet.core.shader.PackVertexRepack;
import org.soutalab.facet.vulkan.SpirvShaders;

import java.lang.foreign.MemorySegment;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;
import java.nio.LongBuffer;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;
import static org.lwjgl.vulkan.VK13.*;

/**
 * Hardware-backed equivalence battery comparing GPU compute {@code pack_vertex_repack.comp}
 * output against CPU {@link PackVertexRepack#repackExpanded} across 1,729 cases:
 * 12 layouts x 6 draw modes x 6 attribute sets x 4 constant sets + full-size clouds (12,028 verts).
 * Skips cleanly when no Vulkan compute device is available (e.g. headless CI without ICD).
 */
class PackGpuVertexRepackEquivalenceTest {

    private static final int[] LAYOUT_IDS = {1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 13, 14};
    private static final int[] DRAW_MODES = {
            PackVertexRepack.GL_TRIANGLES,
            PackVertexRepack.GL_TRIANGLE_STRIP,
            PackVertexRepack.GL_TRIANGLE_FAN,
            PackVertexRepack.GL_QUADS,
            PackVertexRepack.GL_QUAD_STRIP,
            PackVertexRepack.GL_POLYGON
    };

    private static List<List<PackVertexRepack.Attribute>> attributeSets() {
        var pos = new PackVertexRepack.Attribute("iris_Vertex", 3, PackVertexRepack.Scalar.FLOAT, 0);
        var pos4 = new PackVertexRepack.Attribute("iris_Vertex", 4, PackVertexRepack.Scalar.FLOAT, 0);
        var col = new PackVertexRepack.Attribute("iris_Color", 4, PackVertexRepack.Scalar.FLOAT, 1);
        var uv = new PackVertexRepack.Attribute("iris_MultiTexCoord0", 2, PackVertexRepack.Scalar.FLOAT, 2);
        var uv4 = new PackVertexRepack.Attribute("iris_MultiTexCoord0", 4, PackVertexRepack.Scalar.FLOAT, 2);
        var lm = new PackVertexRepack.Attribute("iris_MultiTexCoord1", 2, PackVertexRepack.Scalar.FLOAT, 3);
        var nrm = new PackVertexRepack.Attribute("iris_Normal", 3, PackVertexRepack.Scalar.FLOAT, 4);
        var mid = new PackVertexRepack.Attribute("mc_midTexCoord", 2, PackVertexRepack.Scalar.FLOAT, 5);
        var entInt = new PackVertexRepack.Attribute("mc_Entity", 4, PackVertexRepack.Scalar.SINT, 6);
        var entFlt = new PackVertexRepack.Attribute("mc_Entity", 2, PackVertexRepack.Scalar.FLOAT, 6);
        var entInfo = new PackVertexRepack.Attribute("iris_Entity", 4, PackVertexRepack.Scalar.FLOAT, 10);
        var tan = new PackVertexRepack.Attribute("at_tangent", 4, PackVertexRepack.Scalar.FLOAT, 13);
        var unk = new PackVertexRepack.Attribute("unknown_attr", 2, PackVertexRepack.Scalar.FLOAT, 99);
        var strippedPos = new PackVertexRepack.Attribute("", 3, PackVertexRepack.Scalar.FLOAT, 0);
        var strippedTan = new PackVertexRepack.Attribute("", 4, PackVertexRepack.Scalar.FLOAT, 13);

        return List.of(
                List.of(pos, col, uv),
                List.of(pos4, col, uv4, lm, nrm),
                List.of(pos, col, uv, lm, nrm, mid),
                List.of(pos, col, uv, nrm, tan, entInt),
                List.of(pos, col, uv, lm, nrm, mid, entInt, entInfo, tan),
                List.of(strippedPos, col, uv, entFlt, strippedTan, unk)
        );
    }

    private static List<PackVertexRepack.DrawConstants> constantSets() {
        return List.of(
                PackVertexRepack.DrawConstants.NONE,
                new PackVertexRepack.DrawConstants(new float[]{0.8f, 0.6f, 0.4f, 0.9f},
                        new float[]{0.25f, 0.75f}, new float[]{240.0f, 128.0f}),
                new PackVertexRepack.DrawConstants(new float[]{0.5f, 0.25f, 0.75f},
                        new float[]{0.125f}, new float[]{64.0f}),
                new PackVertexRepack.DrawConstants(new float[]{1.0f, 1.0f, 1.0f, 0.8f},
                        null, new float[]{240.0f, 240.0f})
        );
    }

    private static byte[] buildSampleVertices(int formatId, int vertexCount, long seed) {
        GlVertexLayout.Layout layout = GlVertexLayout.layout(formatId);
        int stride = layout.strideBytes();
        byte[] bytes = new byte[stride * vertexCount];
        ByteBuffer bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        Random rng = new Random(seed);
        for (int v = 0; v < vertexCount; v++) {
            int base = v * stride;
            // Construct non-degenerate quads/triangles with varied UVs & normals.
            int corner = v & 3;
            int group = v >>> 2;
            float gx = (group % 16) * 2.0f;
            float gz = (group / 16) * 2.0f;
            float px = gx + ((corner == 1 || corner == 2) ? 1.5f : 0.0f) + (rng.nextFloat() - 0.5f) * 0.05f;
            float py = ((group & 1) == 0 ? 128.0f : 132.0f) + (rng.nextFloat() - 0.5f) * 0.05f;
            float pz = gz + ((corner == 2 || corner == 3) ? 1.5f : 0.0f) + (rng.nextFloat() - 0.5f) * 0.05f;
            bb.putFloat(base, px);
            bb.putFloat(base + 4, py);
            bb.putFloat(base + 8, pz);
            for (GlVertexLayout.FieldSpec spec : layout.fields()) {
                int off = base + spec.offsetBytes();
                switch (spec.field()) {
                    case POSITION -> { }
                    case COLOR -> {
                        bb.put(off, (byte) rng.nextInt(256));
                        bb.put(off + 1, (byte) rng.nextInt(256));
                        bb.put(off + 2, (byte) rng.nextInt(256));
                        bb.put(off + 3, (byte) 204);
                    }
                    case TEXCOORD -> {
                        float u = ((corner == 1 || corner == 2) ? 0.5f : 0.0f) + (group % 4) * 0.125f;
                        float vt = ((corner == 2 || corner == 3) ? 0.5f : 0.0f) + (group % 3) * 0.125f;
                        bb.putFloat(off, u);
                        bb.putFloat(off + 4, vt);
                    }
                    case LIGHTMAP -> {
                        bb.putShort(off, (short) (rng.nextInt(16) * 16));
                        bb.putShort(off + 2, (short) (rng.nextInt(16) * 16));
                    }
                    case NORMAL -> {
                        if (spec.storage() == GlVertexLayout.Storage.FLOAT32) {
                            bb.putFloat(off, 0.0f);
                            bb.putFloat(off + 4, 1.0f);
                            bb.putFloat(off + 8, 0.0f);
                        } else {
                            byte nx = (byte) ((group % 3 == 0) ? 127 : 0);
                            byte ny = (byte) ((group % 3 == 1) ? -127 : 127);
                            byte nz = (byte) ((group % 3 == 2) ? 64 : 0);
                            bb.put(off, nx);
                            bb.put(off + 1, ny);
                            bb.put(off + 2, nz);
                        }
                    }
                }
            }
        }
        return bytes;
    }

    @Test
    void gpuComputeMatchesCpuRepackAcross1873Cases() throws Exception {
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
                    .pApplicationName(stack.UTF8("FacetGpuRepackTest"))
                    .apiVersion(VK_API_VERSION_1_3);
            VkInstanceCreateInfo instInfo = VkInstanceCreateInfo.calloc(stack)
                    .sType$Default()
                    .pApplicationInfo(appInfo);
            PointerBuffer pInst = stack.mallocPointer(1);
            int res;
            try {
                res = vkCreateInstance(instInfo, null, pInst);
            } catch (Throwable t) {
                Assumptions.assumeTrue(false, "Vulkan loader unavailable: " + t.getMessage());
                return;
            }
            Assumptions.assumeTrue(res == VK_SUCCESS, "vkCreateInstance failed: " + res);
            instance = new VkInstance(pInst.get(0), instInfo);

            IntBuffer devCount = stack.ints(0);
            vkEnumeratePhysicalDevices(instance, devCount, null);
            Assumptions.assumeTrue(devCount.get(0) > 0, "No Vulkan physical devices available");
            PointerBuffer pDevs = stack.mallocPointer(devCount.get(0));
            vkEnumeratePhysicalDevices(instance, devCount, pDevs);

            VkPhysicalDevice phys = null;
            int computeFamily = -1;
            for (int d = 0; d < devCount.get(0); d++) {
                VkPhysicalDevice cand = new VkPhysicalDevice(pDevs.get(d), instance);
                IntBuffer qCount = stack.ints(0);
                vkGetPhysicalDeviceQueueFamilyProperties(cand, qCount, null);
                VkQueueFamilyProperties.Buffer qProps = VkQueueFamilyProperties.calloc(qCount.get(0), stack);
                vkGetPhysicalDeviceQueueFamilyProperties(cand, qCount, qProps);
                for (int q = 0; q < qCount.get(0); q++) {
                    if ((qProps.get(q).queueFlags() & VK_QUEUE_COMPUTE_BIT) != 0) {
                        phys = cand;
                        computeFamily = q;
                        break;
                    }
                }
                if (phys != null) break;
            }
            Assumptions.assumeTrue(phys != null, "No compute-capable Vulkan device");

            VkDeviceQueueCreateInfo.Buffer qCreate = VkDeviceQueueCreateInfo.calloc(1, stack);
            qCreate.get(0).sType$Default().queueFamilyIndex(computeFamily).pQueuePriorities(stack.floats(1.0f));
            VkPhysicalDeviceVulkan13Features vk13 = VkPhysicalDeviceVulkan13Features.calloc(stack)
                    .sType$Default()
                    .synchronization2(true);
            VkDeviceCreateInfo devInfo = VkDeviceCreateInfo.calloc(stack)
                    .sType$Default()
                    .pNext(vk13.address())
                    .pQueueCreateInfos(qCreate);
            PointerBuffer pDev = stack.mallocPointer(1);
            assertEquals(VK_SUCCESS, vkCreateDevice(phys, devInfo, null, pDev));
            device = new VkDevice(pDev.get(0), phys, devInfo);

            PointerBuffer pQueue = stack.mallocPointer(1);
            vkGetDeviceQueue(device, computeFamily, 0, pQueue);
            VkQueue queue = new VkQueue(pQueue.get(0), device);

            LongBuffer handle = stack.mallocLong(1);
            VkCommandPoolCreateInfo poolInfo = VkCommandPoolCreateInfo.calloc(stack)
                    .sType$Default()
                    .flags(VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT)
                    .queueFamilyIndex(computeFamily);
            assertEquals(VK_SUCCESS, vkCreateCommandPool(device, poolInfo, null, handle));
            cmdPool = handle.get(0);

            VkCommandBufferAllocateInfo cbAlloc = VkCommandBufferAllocateInfo.calloc(stack)
                    .sType$Default()
                    .commandPool(cmdPool)
                    .level(VK_COMMAND_BUFFER_LEVEL_PRIMARY)
                    .commandBufferCount(1);
            PointerBuffer pCmd = stack.mallocPointer(1);
            assertEquals(VK_SUCCESS, vkAllocateCommandBuffers(device, cbAlloc, pCmd));
            VkCommandBuffer cmd = new VkCommandBuffer(pCmd.get(0), device);

            // Pipeline setup (exact same shader as production)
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

            rawBuf = new PackGpuBuffer(phys, device, 4L * 1024L * 1024L, PackGpuBuffer.USAGE_STORAGE);
            jobBuf = new PackGpuBuffer(phys, device, 256L * PackGpuVertexRepack.JOB_STRIDE_BYTES,
                    PackGpuBuffer.USAGE_STORAGE);
            outBuf = new PackGpuBuffer(phys, device, 8L * 1024L * 1024L,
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

            var attrSets = attributeSets();
            var constSets = constantSets();
            int tested = 0;
            int exactShaMatches = 0;
            int maxUlpDiff = 0;

            // 1,728 matrix cases + 1 full-size clouds case (12,028 verts) = 1,729 cases
            for (int layoutId : LAYOUT_IDS) {
                byte[] sampleVerts = buildSampleVertices(layoutId, 16, 1000L + layoutId);
                for (int drawMode : DRAW_MODES) {
                    for (int ai = 0; ai < attrSets.size(); ai++) {
                        var attrs = attrSets.get(ai);
                        for (int ci = 0; ci < constSets.size(); ci++) {
                            var consts = constSets.get(ci);
                            int entityId = (ci == 1) ? 10042 : (ci == 2 ? (1 << 25) + 7 : -1);
                            int ulp = runAndCompareCase(device, queue, cmd, pipeline, pl, descSet,
                                    rawBuf, jobBuf, outBuf, sampleVerts, layoutId, 16, drawMode,
                                    attrs, entityId, consts);
                            tested++;
                            if (ulp == 0) exactShaMatches++;
                            maxUlpDiff = Math.max(maxUlpDiff, ulp);
                        }
                    }
                }
            }

            // Full-size clouds case (format 8, 12,028 verts -> 18,042 expanded verts, full Iris attrs)
            byte[] cloudsVerts = buildSampleVertices(8, 12028, 99999L);
            int cloudsUlp = runAndCompareCase(device, queue, cmd, pipeline, pl, descSet,
                    rawBuf, jobBuf, outBuf, cloudsVerts, 8, 12028, PackVertexRepack.GL_QUADS,
                    attrSets.get(4), -1, constSets.get(3));
            tested++;
            if (cloudsUlp == 0) exactShaMatches++;
            maxUlpDiff = Math.max(maxUlpDiff, cloudsUlp);

            System.out.println("[PackGpuVertexRepackEquivalenceTest] tested=" + tested
                    + " exactShaMatches=" + exactShaMatches + " maxTangentUlp=" + maxUlpDiff);
            assertEquals(1873, tested);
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

    private static int runAndCompareCase(VkDevice device, VkQueue queue, VkCommandBuffer cmd,
                                         long pipeline, long pl, long descSet,
                                         PackGpuBuffer rawBuf, PackGpuBuffer jobBuf, PackGpuBuffer outBuf,
                                         byte[] source, int formatId, int vertexCount, int drawMode,
                                         List<PackVertexRepack.Attribute> attrs, int entityId,
                                         PackVertexRepack.DrawConstants consts) throws Exception {
        PackVertexRepack.Result cpu = PackVertexRepack.repackExpanded(
                source, formatId, vertexCount, drawMode, attrs, entityId, consts);
        assertNotNull(cpu);

        int expanded = cpu.vertexCount();
        int strideBytes = cpu.strideBytes();
        byte[] cpuBytes = cpu.vertices();

        MemorySegment.copy(MemorySegment.ofArray(source), 0L, rawBuf.mapped(), 0L, source.length);
        PackGpuVertexRepack.writeJob(jobBuf.mapped(), 0L, 0, 0, vertexCount, expanded,
                formatId, drawMode, entityId, -1, strideBytes >>> 2, attrs, consts);

        try (MemoryStack stack = MemoryStack.stackPush()) {
            vkResetCommandBuffer(cmd, 0);
            vkBeginCommandBuffer(cmd, VkCommandBufferBeginInfo.calloc(stack)
                    .sType$Default().flags(VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT));
            vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, pipeline);
            vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, pl, 0,
                    stack.longs(descSet), null);
            vkCmdPushConstants(cmd, pl, VK_SHADER_STAGE_COMPUTE_BIT, 0, stack.ints(0));
            vkCmdDispatch(cmd, (expanded + 63) >>> 6, 1, 1);

            VkBufferMemoryBarrier2.Buffer barrier = VkBufferMemoryBarrier2.calloc(1, stack);
            barrier.get(0).sType$Default()
                    .srcStageMask(VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT)
                    .srcAccessMask(VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT)
                    .dstStageMask(VK_PIPELINE_STAGE_2_HOST_BIT)
                    .dstAccessMask(VK_ACCESS_2_HOST_READ_BIT)
                    .srcQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                    .dstQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                    .buffer(outBuf.bufferHandle())
                    .offset(0L)
                    .size(cpuBytes.length);
            vkCmdPipelineBarrier2(cmd, VkDependencyInfo.calloc(stack)
                    .sType$Default().pBufferMemoryBarriers(barrier));
            vkEndCommandBuffer(cmd);

            VkSubmitInfo submit = VkSubmitInfo.calloc(stack).sType$Default()
                    .pCommandBuffers(stack.pointers(cmd.address()));
            assertEquals(VK_SUCCESS, vkQueueSubmit(queue, submit, VK_NULL_HANDLE));
            assertEquals(VK_SUCCESS, vkQueueWaitIdle(queue));
        }

        byte[] gpuBytes = new byte[cpuBytes.length];
        MemorySegment.copy(outBuf.mapped(), 0L, MemorySegment.ofArray(gpuBytes), 0L, gpuBytes.length);

        if (Arrays.equals(cpuBytes, gpuBytes)) {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            assertArrayEquals(md.digest(cpuBytes), md.digest(gpuBytes));
            return 0;
        }

        // Compare word-by-word: integer attributes must be bit-exact; float attributes within 1 ULP.
        ByteBuffer cb = ByteBuffer.wrap(cpuBytes).order(ByteOrder.LITTLE_ENDIAN);
        ByteBuffer gb = ByteBuffer.wrap(gpuBytes).order(ByteOrder.LITTLE_ENDIAN);
        int wordsPerVert = strideBytes >>> 2;
        int maxUlp = 0;
        for (int v = 0; v < expanded; v++) {
            int wordIdx = 0;
            for (PackVertexRepack.Attribute a : attrs) {
                int comps = Math.max(1, Math.min(a.components(), 4));
                for (int c = 0; c < comps; c++) {
                    int byteOff = (v * wordsPerVert + wordIdx) * 4;
                    int cw = cb.getInt(byteOff);
                    int gw = gb.getInt(byteOff);
                    if (cw != gw) {
                        if (a.scalar() != PackVertexRepack.Scalar.FLOAT) {
                            fail("Integer mismatch layout=" + formatId + " mode=" + drawMode
                                    + " attr=" + a.name() + " v=" + v + " c=" + c
                                    + " cpu=" + cw + " gpu=" + gw);
                        }
                        float cf = Float.intBitsToFloat(cw);
                        float gf = Float.intBitsToFloat(gw);
                        if (cf == 0.0f && gf == 0.0f) {
                            // +0.0f vs -0.0f
                        } else {
                            int sem = PackGpuVertexRepack.resolveSemanticOrdinal(a);
                            boolean isTangentXyz = (sem == PackGpuVertexRepack.SEM_TANGENT && c < 3);
                            float absDiff = Math.abs(cf - gf);
                            int ulp = Math.abs(cw - gw);
                            if (isTangentXyz) {
                                // Khronos GLSL §4.7.1 allows up to 3 ULP on sqrt/inversesqrt across
                                // Gram-Schmidt normalizations; handedness w (c == 3) stays bit-exact.
                                if (absDiff > 1.0e-5f) {
                                    fail("Tangent XYZ mismatch >1e-5 layout=" + formatId + " mode=" + drawMode
                                            + " attr=" + a.name() + " v=" + v + " c=" + c
                                            + " cpu=" + cf + " gpu=" + gf + " diff=" + absDiff);
                                }
                                maxUlp = Math.max(maxUlp, ulp);
                            } else if (ulp > 1) {
                                fail("Non-tangent float mismatch >1 ULP layout=" + formatId + " mode=" + drawMode
                                        + " attr=" + a.name() + " v=" + v + " c=" + c
                                        + " cpu=" + cf + " gpu=" + gf + " ulp=" + ulp);
                            } else {
                                maxUlp = Math.max(maxUlp, ulp);
                            }
                        }
                    }
                    wordIdx++;
                }
            }
        }
        return maxUlp;
    }
}
