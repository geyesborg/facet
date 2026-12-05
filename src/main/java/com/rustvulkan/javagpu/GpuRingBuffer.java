/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan.javagpu;

import com.rustvulkan.wgpu.WebGPU;
import com.rustvulkan.wgpu.WGPUBufferDescriptor;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;

/**
 * A small CPU-write/GPU-read ring for per-frame dynamic data. The caller writes
 * {@link #staging()} with no allocation, then {@link #uploadNext()} rotates to a
 * slot that ordinary frames-in-flight no longer use and returns its GPU offset.
 * The device and queue are borrowed; the buffer and staging memory are owned.
 */
public final class GpuRingBuffer implements AutoCloseable {
    private final MemorySegment device;
    private final MemorySegment queue;
    private final long usage;
    private final String name;
    private MemorySegment buffer;
    private Arena stagingArena;
    private MemorySegment staging;
    private int slotBytes;
    private final int slots;
    private int generation;
    private int slot = -1;
    private boolean closed;

    public GpuRingBuffer(MemorySegment device, MemorySegment queue, Arena arena,
            int slotBytes, int slots, long usage, String name) {
        if (slotBytes <= 0 || slots < 2) {
            throw new IllegalArgumentException("invalid ring geometry slotBytes=" + slotBytes + " slots=" + slots);
        }
        this.device = device;
        this.queue = queue;
        this.usage = usage;
        this.name = name;
        this.slotBytes = slotBytes;
        this.slots = slots;
        buffer = createBuffer(slotBytes);
        stagingArena = Arena.ofShared();
        staging = stagingArena.allocate(slotBytes, 8);
    }

    private MemorySegment createBuffer(int bytesPerSlot) {
        try (Arena scratch = Arena.ofConfined()) {
            MemorySegment descriptor = scratch.allocate(WGPUBufferDescriptor.layout()).fill((byte) 0);
            WGPUBufferDescriptor.usage(descriptor, usage | Wgpu.BUFFER_USAGE_COPY_DST);
            WGPUBufferDescriptor.size(descriptor, (long) bytesPerSlot * slots);
            WGPUBufferDescriptor.mappedAtCreation(descriptor, 0);
            return Wgpu.require(WebGPU.wgpuDeviceCreateBuffer(device, descriptor), name);
        }
    }

    /** Grows the slot (at least doubling, 256-byte aligned, at most
     * {@code maxSlotBytes}) so {@code neededBytes} fit, keeping the staged
     * bytes. Returns false when they can't fit. A growth bumps
     * {@link #generation}: bind groups holding {@link #buffer} must be rebuilt.
     * The old buffer is released, not destroyed, so frames already submitted
     * keep it until the GPU is done. */
    public boolean ensure(long neededBytes, long maxSlotBytes) {
        if (neededBytes <= slotBytes) {
            return true;
        }
        long grown = Math.max(neededBytes, (long) slotBytes * 2);
        grown = Math.min((grown + 255) & ~255L, maxSlotBytes & ~255L);
        if (grown < neededBytes || grown > Integer.MAX_VALUE) {
            return false;
        }
        MemorySegment next = createBuffer((int) grown);
        Arena nextArena = Arena.ofShared();
        MemorySegment nextStaging = nextArena.allocate(grown, 8);
        MemorySegment.copy(staging, 0, nextStaging, 0, slotBytes);
        WebGPU.wgpuBufferRelease(buffer);
        stagingArena.close();
        buffer = next;
        stagingArena = nextArena;
        staging = nextStaging;
        slotBytes = (int) grown;
        slot = -1;
        generation++;
        return true;
    }

    public int generation() {
        return generation;
    }

    public MemorySegment staging() {
        return staging;
    }

    public long uploadNext() {
        return uploadNext(slotBytes);
    }

    /** Rotates the slot and uploads only the first {@code bytes} of staging. */
    public long uploadNext(long bytes) {
        if (bytes < 0 || bytes > slotBytes) {
            throw new IllegalArgumentException("bytes=" + bytes + " slotBytes=" + slotBytes);
        }
        slot = (slot + 1) % slots;
        long offset = (long) slot * slotBytes;
        WebGPU.wgpuQueueWriteBuffer(queue, buffer, offset, staging, bytes);
        return offset;
    }

    public MemorySegment buffer() {
        return buffer;
    }

    public int slotBytes() {
        return slotBytes;
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        WebGPU.wgpuBufferDestroy(buffer);
        WebGPU.wgpuBufferRelease(buffer);
        stagingArena.close();
    }
}
