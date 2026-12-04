package org.soutalab.facet.vulkan.terrain.lane1;

import java.nio.IntBuffer;
import java.nio.LongBuffer;

import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkPhysicalDeviceProperties;
import org.lwjgl.vulkan.VkQueryPoolCreateInfo;
import org.lwjgl.vulkan.VkQueueFamilyProperties;
import org.soutalab.facet.core.FacetDebugFlags;
import org.soutalab.facet.vulkan.GpuPassTimingReport;
import org.soutalab.facet.vulkan.VulkanContext;
import org.soutalab.facet.vulkan.hal.AsyncComputeQueue;

/** GPU pass timestamps on the compute family, reclaimed by its own timeline. */
final class HiZReductionTiming {
    private final VulkanContext context;
    private final long[] values;
    private final long[] frames;
    private long pool;
    private long timestampMask;
    private float period;

    static boolean enabled() {
        return GpuPassTimingReport.enabled() && !FacetDebugFlags.probeBool("facet.vulkan.forceNoTimestamps");
    }

    HiZReductionTiming(VulkanContext context, int slots) {
        this.context = context;
        this.values = new long[slots];
        this.frames = new long[slots];
        try (MemoryStack stack = MemoryStack.stackPush()) {
            IntBuffer count = stack.mallocInt(1);
            VK10.vkGetPhysicalDeviceQueueFamilyProperties(context.physicalDevice(), count, null);
            var families = VkQueueFamilyProperties.calloc(count.get(0), stack);
            VK10.vkGetPhysicalDeviceQueueFamilyProperties(context.physicalDevice(), count, families);
            int bits = families.get(context.computeQueueFamilyIndex()).timestampValidBits();
            var properties = VkPhysicalDeviceProperties.calloc(stack);
            VK10.vkGetPhysicalDeviceProperties(context.physicalDevice(), properties);
            period = properties.limits().timestampPeriod();
            if (bits == 0 || period <= 0.0f) {
                return;
            }
            timestampMask = -1L >>> (64 - bits);
            var info = VkQueryPoolCreateInfo.calloc(stack).sType$Default()
                    .queryType(VK10.VK_QUERY_TYPE_TIMESTAMP).queryCount(slots * 2);
            LongBuffer out = stack.mallocLong(1);
            if (VK10.vkCreateQueryPool(context.device(), info, null, out) == VK10.VK_SUCCESS) {
                pool = out.get(0);
            }
        }
    }

    boolean begin(VkCommandBuffer commandBuffer, AsyncComputeQueue async, int slot) {
        if (pool == VK10.VK_NULL_HANDLE) {
            return false;
        }
        if (values[slot] != 0L) {
            if (async.completedValue() < values[slot]) {
                return false;
            }
            report(slot);
        }
        VK10.vkCmdResetQueryPool(commandBuffer, pool, slot * 2, 2);
        VK10.vkCmdWriteTimestamp(commandBuffer, VK10.VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT, pool, slot * 2);
        return true;
    }

    void end(VkCommandBuffer commandBuffer, int slot) {
        VK10.vkCmdWriteTimestamp(commandBuffer, VK10.VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT, pool, slot * 2 + 1);
    }

    void submitted(int slot, long frame, long value) {
        frames[slot] = frame;
        values[slot] = value;
    }

    private void report(int slot) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            LongBuffer data = stack.mallocLong(2);
            int result = VK10.vkGetQueryPoolResults(context.device(), pool, slot * 2, 2, data,
                    Long.BYTES, VK10.VK_QUERY_RESULT_64_BIT);
            if (result == VK10.VK_SUCCESS) {
                long ticks = (data.get(1) - data.get(0)) & timestampMask;
                System.out.println("[Facet] FACET_HIZ_REDUCTION_GPU frame=" + frames[slot]
                        + " timeline=" + values[slot] + " us=" + (long) (ticks * (double) period / 1_000));
            }
            values[slot] = 0L;
        }
    }

    /** Called after the backend has drained both queues. */
    void delete() {
        if (pool != VK10.VK_NULL_HANDLE) {
            for (int slot = 0; slot < values.length; slot++) {
                if (values[slot] != 0L) {
                    report(slot);
                }
            }
            VK10.vkDestroyQueryPool(context.device(), pool, null);
            pool = VK10.VK_NULL_HANDLE;
        }
    }
}
