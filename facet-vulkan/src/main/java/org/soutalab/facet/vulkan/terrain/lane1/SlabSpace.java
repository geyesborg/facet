package org.soutalab.facet.vulkan.terrain.lane1;

import java.lang.foreign.MemorySegment;

/**
 * The memory behind one resident terrain slab (design V040-FINAL-PLAN section 2.1): a flat byte
 * range the {@link TerrainSectionStore} writes section geometry into and the terrain shaders read.
 * Two shapes exist: a host arena (tests, and any host-visible UMA path) and a Vulkan slab
 * allocation whose mapping the HAL owns. The store never sees the difference - it writes through
 * {@link #segment(long, long)} and lets the space decide what backs the bytes.
 */
public interface SlabSpace {

    /** Total bytes this space can hold. */
    long capacity();

    /**
     * A writable view of {@code [offset, offset + length)}. For the Vulkan shape this is the mapped
     * slab memory (host-visible write-through per the memory profile); a device-local space without
     * a mapping refuses here rather than handing out a wild pointer, and staged upload for that
     * shape is the frame executor's business, not the store's.
     */
    MemorySegment segment(long offset, long length);

    /**
     * A read-only view of the bytes already stored in {@code [offset, offset + length)}, for
     * inspection seats such as the watched-section presented census, or {@code null} when this
     * space cannot provide them without side effects. Unlike {@link #segment(long, long)}, a
     * read must never allocate, stage or file fresh memory: the default refuses, and a space
     * overrides only when its bytes are directly readable (host-backed spaces delegate to
     * {@code segment}; a transient device-local space has no CPU copy after {@code flushRange}
     * drops its staging chunk and keeps refusing).
     */
    default MemorySegment readSegment(long offset, long length) {
        return null;
    }

    /** The {@code VkBuffer} to bind for this space, or 0 when the space has no device side yet. */
    long bufferHandle();

    /** Byte offset to add to a space-relative offset when addressing {@link #bufferHandle()}. */
    long bufferBaseOffset();

    /**
     * Publishes a written byte range {@code [offset, offset + length)} to the device side.
     * Host-visible UMA / ReBAR spaces are write-through no-ops; {@link DeviceLocalSlabSpace}
     * queues an async {@code vkCmdCopyBuffer} via {@code VulkanContext.uploadToBuffer}.
     */
    default void flushRange(long offset, long length) {
    }
}
