package org.soutalab.facet.vulkan.pack;

import org.lwjgl.vulkan.VkCommandBuffer;

/**
 * Worker-owned splice state for one recorded pack frame (#1822).
 *
 * <p>{@code PackRenderWorker.VulkanPrimaryBatchBackend.recordFrame} used to allocate
 * three throwaway holders per recorded pack frame — an {@code int[]{1}} segment index,
 * a {@code VkCommandBuffer[]{...}} active-buffer cell, and a capturing splice lambda —
 * purely so the splice callback could mutate state owned by the enclosing frame. This
 * cursor holds exactly that state instead: the backend owns one instance for its whole
 * lifetime and rebinds it to each frame via {@link #beginFrame}. The backend is used
 * exclusively by the single pack worker thread and records frames sequentially, so no
 * frame's state can leak into the next: {@code beginFrame} resets the segment index and
 * the active buffer, and the batch builder is replaced per frame.
 *
 * <p>The Vulkan begin/end operations are injected once by the backend as a
 * {@link SegmentOps}; the cursor itself never calls Vulkan, which keeps it testable
 * without a device.
 */
final class PackSegmentSpliceCursor implements PackCommandBatch.SpliceTarget {

    /** Begin/end operations on worker-owned primary command buffers. */
    interface SegmentOps {
        void endPrimary(VkCommandBuffer cmd);

        void beginPrimary(VkCommandBuffer cmd);
    }

    private final SegmentOps ops;
    private VkCommandBuffer[] segments;
    private PackCommandBatch.Builder batchBuilder;
    private int nextSegment;
    private VkCommandBuffer active;

    PackSegmentSpliceCursor(SegmentOps ops) {
        this.ops = java.util.Objects.requireNonNull(ops, "ops");
    }

    /**
     * Rebinds the cursor to a new frame: segment index and active buffer reset.
     * The whole binding is validated before any field moves, so a refused
     * rebind leaves the previous frame's binding intact instead of half-bound
     * (segments replaced, then a bare array-index error on an empty table, or
     * a null builder that only fails inside a splice after the current
     * primary was already ended).
     */
    void beginFrame(VkCommandBuffer[] segments, PackCommandBatch.Builder batchBuilder) {
        java.util.Objects.requireNonNull(segments, "segments");
        java.util.Objects.requireNonNull(batchBuilder, "batchBuilder");
        if (segments.length == 0) {
            throw new IllegalArgumentException("segments must hold at least the first segment");
        }
        for (int i = 0; i < segments.length; i++) {
            if (segments[i] == null) {
                throw new IllegalArgumentException("segments[" + i + "] must not be null");
            }
        }
        this.segments = segments;
        this.batchBuilder = batchBuilder;
        this.nextSegment = 1;
        this.active = segments[0];
    }

    /** The segment currently being recorded into (segments[0] until the first splice). */
    VkCommandBuffer active() {
        return active;
    }

    @Override
    public VkCommandBuffer spliceExternalPrimary(VkCommandBuffer currentCmd, VkCommandBuffer cachedPrimary) {
        if (cachedPrimary == null) {
            return null;
        }
        if (segments == null) {
            throw new IllegalStateException("splice before beginFrame bound a frame");
        }
        if (nextSegment >= segments.length) {
            return null;
        }
        if (currentCmd == null) {
            throw new IllegalArgumentException("currentCmd must not be null");
        }
        ops.endPrimary(currentCmd);
        batchBuilder.appendSplicedPair(currentCmd, cachedPrimary);
        VkCommandBuffer next = segments[nextSegment++];
        ops.beginPrimary(next);
        active = next;
        return next;
    }
}
