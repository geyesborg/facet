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
    private final MemorySegment queue;
    private final MemorySegment buffer;
    private final MemorySegment staging;
    private final int slotBytes;
    private final int slots;
    private int slot = -1;
    private boolean closed;

    public GpuRingBuffer(MemorySegment device, MemorySegment queue, Arena arena,
            int slotBytes, int slots, long usage, String name) {
        if (slotBytes <= 0 || slots < 2) {
            throw new IllegalArgumentException("invalid ring geometry slotBytes=" + slotBytes + " slots=" + slots);
        }
        this.queue = queue;
        this.slotBytes = slotBytes;
        this.slots = slots;
        MemorySegment descriptor = arena.allocate(WGPUBufferDescriptor.layout()).fill((byte) 0);
        WGPUBufferDescriptor.usage(descriptor, usage | Wgpu.BUFFER_USAGE_COPY_DST);
        WGPUBufferDescriptor.size(descriptor, (long) slotBytes * slots);
        WGPUBufferDescriptor.mappedAtCreation(descriptor, 0);
        buffer = Wgpu.require(WebGPU.wgpuDeviceCreateBuffer(device, descriptor), name);
        staging = arena.allocate(slotBytes, 8);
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
    }
}
