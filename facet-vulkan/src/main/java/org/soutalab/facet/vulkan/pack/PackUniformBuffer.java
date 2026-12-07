/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.vulkan.pack;

import org.soutalab.facet.core.shader.PackExecutionPlan;
import org.soutalab.facet.core.shader.PackStageSlice;

import java.lang.foreign.MemorySegment;

/**
 * The pack uniform block: one host-visible buffer with one slot per frame in flight. Each
 * slot holds one copy of the plan's {@code PackUniformLayout} block per stage slice
 * ({@link PackStageSlice}): the fixed-function matrix aliases are stage-relative, so the
 * shadow stage must not read the gbuffer stage's copy (diagnosis T0-4b). The program set
 * fills every slice of a slot through {@code updateFrameUniforms}; the weather feed (below)
 * then writes the weather contract fields into the same slices before any pass records.
 */
final class PackUniformBuffer implements AutoCloseable {

    private static final int SLICE_COUNT = PackStageSlice.values().length;

    private final PackGpuBuffer buffer;
    private final int blockSizeBytes;
    private final int slots;
    private final long sliceStride;
    private final long slotStride;
    private final MemorySegment[] stageSegments;

    PackUniformBuffer(org.lwjgl.vulkan.VkPhysicalDevice physicalDevice,
                      org.lwjgl.vulkan.VkDevice device,
                      PackExecutionPlan plan, int slots) {
        this.blockSizeBytes = Math.max(plan.uniformLayout().blockSizeBytes(), 16);
        this.slots = slots;
        // UBO ranges are bound per slice; keep slices 256-byte aligned for drivers that
        // require aligned dynamic offsets even though this executor binds with a plain offset.
        this.sliceStride = align(blockSizeBytes, 256L);
        this.slotStride = sliceStride * SLICE_COUNT;
        this.buffer = new PackGpuBuffer(physicalDevice, device,
                slotStride * slots, PackGpuBuffer.USAGE_UNIFORM);
        this.stageSegments = new MemorySegment[slots * SLICE_COUNT];
        for (int s = 0; s < slots; s++) {
            long slotBase = slotStride * s;
            for (int sl = 0; sl < SLICE_COUNT; sl++) {
                this.stageSegments[s * SLICE_COUNT + sl] =
                        buffer.slice(slotBase + sliceStride * sl, blockSizeBytes);
            }
        }
    }

    private static long align(long value, long alignment) {
        return (value + alignment - 1L) & ~(alignment - 1L);
    }

    /** The byte offset of one stage slice inside the buffer, wrapping the slot ring. */
    static long stageOffsetOf(int slot, PackStageSlice slice, int slots, long sliceStride) {
        long slotBase = sliceStride * SLICE_COUNT * Math.floorMod(slot, slots);
        return slotBase + sliceStride * slice.ordinal();
    }

    int blockSizeBytes() {
        return blockSizeBytes;
    }

    long bufferHandle() {
        return buffer.bufferHandle();
    }

    /** The byte offset of one stage slice of one frame slot. */
    long stageOffset(int slot, PackStageSlice slice) {
        return stageOffsetOf(slot, slice, slots, sliceStride);
    }

    /** The writable UBO view of one stage slice of one frame slot, sized to the plan block. */
    MemorySegment stageSegment(int slot, PackStageSlice slice) {
        return stageSegments[Math.floorMod(slot, slots) * SLICE_COUNT + slice.ordinal()];
    }

    long slotOffset(int slot) {
        return stageOffset(slot, PackStageSlice.GBUFFER);
    }

    /** The writable UBO view of one frame slot's gbuffer slice, sized exactly to the plan block. */
    MemorySegment slotSegment(int slot) {
        return stageSegment(slot, PackStageSlice.GBUFFER);
    }

    @Override
    public void close() {
        buffer.close();
    }
}
