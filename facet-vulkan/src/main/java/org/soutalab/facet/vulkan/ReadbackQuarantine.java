package org.soutalab.facet.vulkan;

import static org.lwjgl.vulkan.VK10.vkDestroyBuffer;

import org.lwjgl.vulkan.VkDevice;

/**
 * Readback buffers whose submission was not confirmed complete, split out of {@code VulkanContext} (#449).
 * Behaviour is unchanged from the in-context original.
 * <p>
 * A fence wait that times out (or cannot confirm completion) quarantines the command buffer, because the queue may
 * still be reading the buffer it was copying into. The readback path's own buffer and memory are referenced by that
 * recording too, so freeing them in a finally block - which audit #364 found - is a use-after-free on a live
 * submission. They are held here and released at teardown instead, after the device-wide wait.
 */
final class ReadbackQuarantine {

    private final java.util.List<long[]> buffers = new java.util.concurrent.CopyOnWriteArrayList<>();

    /** How many readback buffers were quarantined rather than freed, for the verification line. */
    private long quarantines;

    /** Hands a readback buffer and its memory to the teardown list instead of freeing them. */
    void quarantine(long buffer, long memory, String why) {
        if (buffer == 0L && memory == 0L) {
            return;
        }
        this.quarantines++;
        this.buffers.add(new long[] {buffer, memory});
        if (this.quarantines <= 4) {
            System.out.println("[Facet] FACET_READBACK_QUARANTINED buffer=" + Long.toHexString(buffer)
                    + " memory=" + Long.toHexString(memory) + " why=" + why);
        }
    }

    /** {@return how many readback buffers were quarantined instead of freed}. */
    long count() {
        return this.quarantines;
    }

    /** Frees the quarantined readback buffers. Called at teardown, after the device-wide wait. */
    void releaseAll(VkDevice device) {
        for (long[] entry : this.buffers) {
            if (entry[0] != 0L) {
                vkDestroyBuffer(device, entry[0], null);
            }
            if (entry[1] != 0L) {
                VulkanContext.freeMemory(device, entry[1]);
            }
        }
        this.buffers.clear();
    }
}
