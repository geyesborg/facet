package org.soutalab.facet.vulkan.terrain.lane1;

import java.nio.LongBuffer;

import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkQueryPoolCreateInfo;
import org.soutalab.facet.vulkan.Discrim1494PresentProbe;
import org.soutalab.facet.vulkan.VulkanContext;

/**
 * #1494 K20c (facet-k20impl-1219, PREREG-K20 in
 * facet-1494next2282-1219/RESULT.md, issue #1494 comment 7853054836): a
 * one-query occlusion pool wrapping the frame's first sink-indirect batch
 * so the BLACK_AUDIT line can name how many fragments that draw produced
 * (k20Fragments). The query is polled and reset at the cull-dispatch seat
 * (outside dynamic rendering, where vkCmdResetQueryPool is legal) one
 * frame later, without ever waiting on the GPU; a not-ready result simply
 * leaves k20Fragments at -1 for that interval. Inert unless the
 * discrim1494present probe is enabled.
 */
final class K20OcclusionProbe {
    private final VulkanContext context;
    private long pool;
    private boolean begun;
    private boolean pendingPoll;
    // #1494 K23c: the identity of the batch the open/last query wraps, set
    // by tag() at the begin seat, so the poll one frame later can report
    // the value under the batch it actually measured (the untagged
    // k20Fragments value on an audit line belongs to the previous frame's
    // batch and was therefore never claimable for the black frame).
    private long tagFrame = -1L;
    private long tagIndexCount = -1L;
    private long tagFirstInstance = -1L;

    K20OcclusionProbe(VulkanContext context) {
        this.context = context;
    }

    private long pool() {
        if (pool == 0L) {
            try (MemoryStack stack = MemoryStack.stackPush()) {
                VkQueryPoolCreateInfo info = VkQueryPoolCreateInfo.calloc(stack).sType$Default()
                        .queryType(VK10.VK_QUERY_TYPE_OCCLUSION).queryCount(1);
                LongBuffer out = stack.mallocLong(1);
                if (VK10.vkCreateQueryPool(context.device(), info, null, out) == VK10.VK_SUCCESS) {
                    pool = out.get(0);
                }
            }
        }
        return pool;
    }

    /** Cull seat (outside rendering): poll last frame's query, then reset it for this frame. */
    void pollAndReset(VkCommandBuffer cmd) {
        if (!Discrim1494PresentProbe.enabled() || begun) return;
        long p = pool();
        if (p == 0L) return;
        if (pendingPoll) {
            try (MemoryStack stack = MemoryStack.stackPush()) {
                LongBuffer data = stack.mallocLong(1);
                int rc = VK10.vkGetQueryPoolResults(context.device(), p, 0, 1, data,
                        Long.BYTES, VK10.VK_QUERY_RESULT_64_BIT);
                if (rc == VK10.VK_SUCCESS) {
                    Discrim1494PresentProbe.noteK20Fragments(data.get(0));
                    Discrim1494PresentProbe.noteK23Occlusion(tagFrame, tagIndexCount,
                            tagFirstInstance, data.get(0));
                }
            }
            pendingPoll = false;
        }
        VK10.vkCmdResetQueryPool(cmd, p, 0, 1);
    }

    /** K23c seat: names the batch the query opened by {@link #begin} wraps. */
    void tag(long frameId, long indexCount, long firstInstance) {
        tagFrame = frameId;
        tagIndexCount = indexCount;
        tagFirstInstance = firstInstance;
    }

    /** Sink seat: open the query around the first sink-indirect batch of the frame. */
    boolean begin(VkCommandBuffer cmd) {
        if (!Discrim1494PresentProbe.enabled() || begun || pendingPoll) return false;
        long p = pool();
        if (p == 0L) return false;
        VK10.vkCmdBeginQuery(cmd, p, 0, 0);
        begun = true;
        return true;
    }

    /** Sink seat: close a query opened by {@link #begin}. */
    void end(VkCommandBuffer cmd) {
        if (!begun) return;
        VK10.vkCmdEndQuery(cmd, pool, 0);
        begun = false;
        pendingPoll = true;
    }

    void delete() {
        if (pool != 0L) {
            VK10.vkDestroyQueryPool(context.device(), pool, null);
            pool = 0L;
        }
        begun = false;
        pendingPoll = false;
    }
}
