package org.soutalab.facet.vulkan.hal;

import org.lwjgl.vulkan.VkDevice;

import java.nio.LongBuffer;
import java.util.ArrayList;
import java.util.List;

import org.lwjgl.system.MemoryStack;

import static org.lwjgl.vulkan.VK10.VK_SUCCESS;
import static org.lwjgl.vulkan.VK10.vkAllocateMemory;
import static org.lwjgl.vulkan.VK10.vkFreeMemory;

/**
 * The one-allocation home for the pack path's transient attachments (design section 2.2: "one
 * slab, {@code vkAllocateMemory} per attachment = 0; while packs are off the transient slab is
 * 0 MB"). The slab owns {@code VkDeviceMemory} segments and hands out offsets into them; images
 * are created by the target pool (stage S5) and bound to these offsets, never given their own
 * allocation.
 * <p>
 * Growth has two forms, split by whether anything is live. While nothing is live, growth is
 * replacement: every segment is freed and one fresh allocation takes over (the first is 32 MiB,
 * later ones double the total capacity) - the frame discipline is that per-frame acquisitions
 * are released when their frame retires, so this is the only form the frame path ever sees,
 * and the slab falls back to a single allocation whenever it drains. While acquisitions are
 * live, the memory they are bound into cannot move, so growth instead appends one fresh
 * segment (sized to at least double the total capacity) and serves the new acquisition from
 * it; the resident consumers - the pack's uploaded textures, the post executor's scratch
 * images, the direct-GL sink's framebuffer attachments - hold acquisitions across arbitrarily
 * many later ones, so a set larger than the first backing is served, never refused. Segments
 * are freed at {@link #close()} or by the next replacement growth. The offset bookkeeping is a
 * first-fit free-list with coalescing, kept in {@link OffsetAllocator} where unit tests can
 * reach it without a GPU.
 */
public final class TransientAttachmentSlab implements AutoCloseable {

    static final long FIRST_ALLOCATION_BYTES = 32L * 1024 * 1024;

    /** The backing-memory seam: the Vulkan implementation below, a recording fake in tests. */
    public interface Backing {
        long allocate(long bytes);

        void free(long handle);
    }

    /** One backing segment: a single device-memory object and the offset bookkeeping over it. */
    private static final class Segment {
        final long memory;
        final OffsetAllocator allocator;

        Segment(long memory, long capacity) {
            this.memory = memory;
            this.allocator = new OffsetAllocator(capacity);
        }
    }

    private final Backing backing;
    private final List<Segment> segments = new ArrayList<>();
    private int liveAllocations;

    public TransientAttachmentSlab(VkDevice device, int memoryTypeIndex) {
        this(new Backing() {
            @Override
            public long allocate(long bytes) {
                try (MemoryStack stack = MemoryStack.stackPush()) {
                    org.lwjgl.vulkan.VkMemoryAllocateInfo info =
                            org.lwjgl.vulkan.VkMemoryAllocateInfo.calloc(stack).sType$Default()
                                    .allocationSize(bytes)
                                    .memoryTypeIndex(memoryTypeIndex);
                    LongBuffer handle = stack.longs(0);
                    int result = vkAllocateMemory(device, info, null, handle);
                    if (result != VK_SUCCESS) {
                        throw new IllegalStateException("vkAllocateMemory for the transient "
                                + "attachment slab failed with " + result);
                    }
                    return handle.get(0);
                }
            }

            @Override
            public void free(long handle) {
                vkFreeMemory(device, handle, null);
            }
        });
    }

    public TransientAttachmentSlab(Backing backing) {
        this.backing = backing;
    }

    /**
     * One live acquisition: an offset range inside one segment of the slab. {@code memory} is
     * that segment's device-memory handle - the handle an image acquired with this allocation
     * must be bound against ({@code vkBindImageMemory} at {@code offset}).
     */
    public record Allocation(long offset, long sizeBytes, long memory) {
    }

    public synchronized Allocation acquire(long sizeBytes, long alignment) {
        if (sizeBytes <= 0) {
            throw new IllegalArgumentException("sizeBytes must be positive: " + sizeBytes);
        }
        if (alignment <= 0 || (alignment & (alignment - 1)) != 0) {
            throw new IllegalArgumentException("alignment must be a power of two: " + alignment);
        }
        for (Segment segment : this.segments) {
            Long offset = segment.allocator.tryAllocate(sizeBytes, alignment);
            if (offset != null) {
                this.liveAllocations++;
                return new Allocation(offset, sizeBytes, segment.memory);
            }
        }
        Segment segment = grow(sizeBytes, alignment);
        Long offset = segment.allocator.tryAllocate(sizeBytes, alignment);
        if (offset == null) {
            throw new IllegalStateException("transient attachment slab could not satisfy "
                    + sizeBytes + " bytes after growth");
        }
        this.liveAllocations++;
        return new Allocation(offset, sizeBytes, segment.memory);
    }

    public synchronized void release(Allocation allocation) {
        if (allocation == null) {
            return;
        }
        for (Segment segment : this.segments) {
            if (segment.memory == allocation.memory()) {
                segment.allocator.release(allocation.offset(), allocation.sizeBytes());
                if (this.liveAllocations > 0) {
                    this.liveAllocations--;
                }
                return;
            }
        }
    }

    /** Bytes of backing memory currently owned (0 while nothing was ever acquired). */
    public synchronized long allocatedBytes() {
        long total = 0;
        for (Segment segment : this.segments) {
            total += segment.allocator.capacity();
        }
        return total;
    }

    public synchronized int liveAllocations() {
        return this.liveAllocations;
    }

    private long totalCapacity() {
        long total = 0;
        for (Segment segment : this.segments) {
            total += segment.allocator.capacity();
        }
        return total;
    }

    /**
     * Grows the slab so one more acquisition of {@code sizeBytes} fits, and returns the segment
     * serving it. While nothing is live the growth replaces every segment with one fresh
     * allocation (the original between-frames form, doubling the total capacity); while
     * acquisitions are live the existing segments are bound into live images and cannot move,
     * so one fresh segment is appended instead, sized to at least double the total capacity.
     */
    private Segment grow(long sizeBytes, long alignment) {
        long needed = sizeBytes + Math.max(0, alignment - 1);
        long total = totalCapacity();
        if (this.liveAllocations == 0) {
            long target = total == 0
                    ? Math.max(FIRST_ALLOCATION_BYTES, needed)
                    : Math.max(total * 2, total + needed);
            long fresh = this.backing.allocate(target);
            for (Segment segment : this.segments) {
                this.backing.free(segment.memory);
            }
            this.segments.clear();
            Segment segment = new Segment(fresh, target);
            this.segments.add(segment);
            return segment;
        }
        long target = Math.max(total, needed);
        long fresh = this.backing.allocate(target);
        Segment segment = new Segment(fresh, target);
        this.segments.add(segment);
        return segment;
    }

    @Override
    public synchronized void close() {
        while (!this.segments.isEmpty()) {
            Segment segment = this.segments.get(0);
            this.backing.free(segment.memory);
            this.segments.remove(0);
        }
        this.liveAllocations = 0;
    }

    /**
     * First-fit offset bookkeeping over a fixed capacity, with free-list coalescing. Pure
     * arithmetic: no Vulkan anywhere, so the slab's allocation policy is unit-tested directly.
     */
    static final class OffsetAllocator {
        private final long capacity;
        private final List<long[]> freeRanges = new ArrayList<>(); // each [offset, size), sorted by offset

        OffsetAllocator(long capacity) {
            this.capacity = capacity;
            if (capacity > 0) {
                this.freeRanges.add(new long[]{0, capacity});
            }
        }

        long capacity() {
            return this.capacity;
        }

        Long tryAllocate(long sizeBytes, long alignment) {
            if (alignment <= 0 || (alignment & (alignment - 1)) != 0) {
                throw new IllegalArgumentException("alignment must be a power of two: " + alignment);
            }
            for (int i = 0; i < this.freeRanges.size(); i++) {
                long[] range = this.freeRanges.get(i);
                long aligned = (range[0] + alignment - 1) & -alignment;
                long end = aligned + sizeBytes;
                long rangeEnd = range[0] + range[1];
                if (end > rangeEnd) {
                    continue;
                }
                this.freeRanges.remove(i);
                if (aligned > range[0]) {
                    this.freeRanges.add(i, new long[]{range[0], aligned - range[0]});
                    i++;
                }
                if (end < rangeEnd) {
                    this.freeRanges.add(i, new long[]{end, rangeEnd - end});
                }
                return aligned;
            }
            return null;
        }

        void release(long offset, long sizeBytes) {
            int at = 0;
            while (at < this.freeRanges.size() && this.freeRanges.get(at)[0] < offset) {
                at++;
            }
            this.freeRanges.add(at, new long[]{offset, sizeBytes});
            // Coalesce with the next range, then with the previous one.
            if (at + 1 < this.freeRanges.size()) {
                long[] mine = this.freeRanges.get(at);
                long[] next = this.freeRanges.get(at + 1);
                if (mine[0] + mine[1] == next[0]) {
                    mine[1] += next[1];
                    this.freeRanges.remove(at + 1);
                }
            }
            if (at > 0) {
                long[] previous = this.freeRanges.get(at - 1);
                long[] mine = this.freeRanges.get(at);
                if (previous[0] + previous[1] == mine[0]) {
                    previous[1] += mine[1];
                    this.freeRanges.remove(at);
                }
            }
        }
    }
}
