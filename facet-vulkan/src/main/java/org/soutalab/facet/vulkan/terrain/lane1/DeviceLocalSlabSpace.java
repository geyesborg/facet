package org.soutalab.facet.vulkan.terrain.lane1;

import org.lwjgl.vulkan.VK10;
import org.soutalab.facet.vulkan.VulkanBuffer;
import org.soutalab.facet.vulkan.VulkanContext;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;

/**
 * A {@link SlabSpace} backed by a {@code DEVICE_LOCAL} {@link VulkanBuffer} for discrete GPUs
 * without ReBAR ({@link org.soutalab.facet.vulkan.hal.VulkanMemoryProfile#DGPU_STAGED}).
 *
 * <p>Writes land in a cached CPU shadow segment and {@link #flushRange(long, long)} enqueues a
 * batched async {@code vkCmdCopyBuffer} via {@link VulkanContext#uploadToBuffer} (flushed once per
 * frame before draws), keeping every Lane 1 terrain vertex pull in fast device-local VRAM instead
 * of traversing PCIe.
 */
public final class DeviceLocalSlabSpace implements SlabSpace, AutoCloseable {

    private final VulkanContext context;
    private final VulkanBuffer deviceBuffer;
    private final Arena shadowArena;
    private final MemorySegment shadow;
    private final long capacity;

    public DeviceLocalSlabSpace(VulkanContext context, long capacityBytes) {
        this.context = context;
        this.capacity = capacityBytes;
        this.deviceBuffer = new VulkanBuffer(context, capacityBytes,
                VK10.VK_BUFFER_USAGE_STORAGE_BUFFER_BIT
                        | VK10.VK_BUFFER_USAGE_TRANSFER_DST_BIT
                        | VK10.VK_BUFFER_USAGE_TRANSFER_SRC_BIT);
        this.shadowArena = Arena.ofShared();
        this.shadow = shadowArena.allocate(capacityBytes, 16L);
    }

    @Override
    public long capacity() {
        return capacity;
    }

    @Override
    public MemorySegment segment(long offset, long length) {
        if (offset < 0L || length < 0L || offset + length > capacity) {
            throw new IndexOutOfBoundsException("range [" + offset + ", +" + length
                    + ") is outside the device-local slab space of " + capacity + " bytes");
        }
        return shadow.asSlice(offset, length);
    }

    @Override
    public void flushRange(long offset, long length) {
        if (length <= 0L) {
            return;
        }
        if (offset < 0L || offset + length > capacity) {
            throw new IndexOutOfBoundsException("flush range [" + offset + ", +" + length
                    + ") is outside the device-local slab space of " + capacity + " bytes");
        }
        // vkCmdCopyBuffer / VulkanContext.uploadToBuffer requires 4-byte aligned destinationOffset
        // and pads length up to a multiple of 4. Expand to enclosing 4-byte boundaries in the
        // complete CPU shadow so 2-byte aligned aux ranges (e.g. mcEntityIds) never throw or
        // overwrite neighboring bytes with zero padding.
        long alignedStart = offset & ~3L;
        long alignedEnd = Math.min(capacity, (offset + length + 3L) & ~3L);
        long alignedLength = alignedEnd - alignedStart;
        context.uploadToBuffer(deviceBuffer, alignedStart, shadow.address() + alignedStart, alignedLength, 0);
    }

    @Override
    public long bufferHandle() {
        return deviceBuffer.buffer();
    }

    @Override
    public long bufferBaseOffset() {
        return 0L;
    }

    @Override
    public void close() {
        deviceBuffer.delete();
        shadowArena.close();
    }
}
