/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.vulkan.pack;

import org.lwjgl.vulkan.VkCommandBuffer;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Ordered batch of pre-recorded primary {@link VkCommandBuffer}s produced by worker-side pack
 * recording (P-1).
 *
 * <p>Eliminates mid-recording synchronous callbacks into
 * {@link PackFrameSink#spliceExternalPrimary(VkCommandBuffer)}: when a fullscreen pass chain
 * cache hits or records a cached primary buffer on the worker thread, the worker closes its own
 * primary segment, appends {@code [currentSegment, cachedPrimary]} to this batch, and opens a
 * fresh worker-owned auxiliary primary buffer. The main thread submits the completed batch in
 * order via {@link PackFrameSink#submitExternalBatch(List)} without touching
 * {@code FrameCoordinator} during recording.
 */
public final class PackCommandBatch {

    /**
     * Worker-local splice target used by {@link PackFrameExecutor} in place of
     * {@link PackFrameSink#spliceExternalPrimary(VkCommandBuffer)}.
     */
    @FunctionalInterface
    public interface SpliceTarget {
        /**
         * Ends {@code currentCmd}, appends {@code currentCmd} and {@code cachedPrimary} to the
         * worker batch in submission order, and returns a freshly begun worker-owned auxiliary
         * primary command buffer for the remainder of the frame, or {@code null} if aux buffers
         * are exhausted (falling back to inline recording).
         */
        VkCommandBuffer spliceExternalPrimary(VkCommandBuffer currentCmd, VkCommandBuffer cachedPrimary);
    }

    private final long frameId;
    private final int frameSlot;
    private final List<VkCommandBuffer> primaryBuffers;
    private final int spliceCount;

    public PackCommandBatch(long frameId, int frameSlot,
                            List<VkCommandBuffer> primaryBuffers, int spliceCount) {
        this(frameId, frameSlot, primaryBuffers, spliceCount, false);
    }

    /**
     * Ownership-taking form for {@link Builder#build()}: when {@code takeOwnership} is set the
     * caller hands over its list and must never touch it again (the builder enforces this by
     * going spent), so the defensive copy the public constructor performs can be skipped.
     */
    private PackCommandBatch(long frameId, int frameSlot,
                             List<VkCommandBuffer> primaryBuffers, int spliceCount,
                             boolean takeOwnership) {
        this.frameId = frameId;
        this.frameSlot = frameSlot;
        Objects.requireNonNull(primaryBuffers, "primaryBuffers");
        this.primaryBuffers = Collections.unmodifiableList(
                takeOwnership ? primaryBuffers : new ArrayList<>(primaryBuffers));
        this.spliceCount = Math.max(0, spliceCount);
    }

    public static PackCommandBatch empty(long frameId, int frameSlot) {
        return new PackCommandBatch(frameId, frameSlot, List.of(), 0);
    }

    public static PackCommandBatch single(long frameId, int frameSlot, VkCommandBuffer primary) {
        if (primary == null) {
            return empty(frameId, frameSlot);
        }
        return new PackCommandBatch(frameId, frameSlot, List.of(primary), 0);
    }

    public long frameId() {
        return frameId;
    }

    public int frameSlot() {
        return frameSlot;
    }

    /** Immutable list of ended primary command buffers in strict GPU submission order. */
    public List<VkCommandBuffer> primaryBuffers() {
        return primaryBuffers;
    }

    public int spliceCount() {
        return spliceCount;
    }

    public boolean isEmpty() {
        return primaryBuffers.isEmpty();
    }

    /**
     * Mutable builder owned exclusively by the pack worker thread while recording a single frame.
     */
    public static final class Builder {
        private final long frameId;
        private final int frameSlot;
        private final List<VkCommandBuffer> buffers = new ArrayList<>(4);
        private int splices;
        private boolean built;

        public Builder(long frameId, int frameSlot) {
            this.frameId = frameId;
            this.frameSlot = frameSlot;
        }

        private void requireNotBuilt() {
            if (built) {
                throw new IllegalStateException("PackCommandBatch.Builder already built");
            }
        }

        public void appendEndedSegment(VkCommandBuffer endedSegment) {
            requireNotBuilt();
            if (endedSegment != null) {
                buffers.add(endedSegment);
            }
        }

        public void appendSplicedPair(VkCommandBuffer endedCurrent, VkCommandBuffer cachedPrimary) {
            requireNotBuilt();
            if (endedCurrent != null) {
                buffers.add(endedCurrent);
            }
            if (cachedPrimary != null) {
                buffers.add(cachedPrimary);
                splices++;
            }
        }

        public int bufferCount() {
            return buffers.size();
        }

        public int spliceCount() {
            return splices;
        }

        /**
         * Builds the batch by transferring ownership of the builder's list (no copy). The
         * builder is single-use: after this call it is spent and any further append or build
         * throws, so the transferred list can never be mutated through the builder.
         */
        public PackCommandBatch build() {
            requireNotBuilt();
            built = true;
            return new PackCommandBatch(frameId, frameSlot, buffers, splices, true);
        }
    }
}
