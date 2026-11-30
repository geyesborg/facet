package org.soutalab.facet.forge.terrain;

import org.soutalab.facet.vulkan.terrain.lane1.SlabSpace;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;

/**
 * A {@link SlabSpace} backed by one off-heap arena segment, for forge122 tests that drive a
 * {@code TerrainSectionStore} without a Vulkan device. This is the forge122-local copy of the
 * fixture facet-vulkan keeps in its own test sources ({@code HostSlabSpace}, same shape): the
 * production jar carries no host-backed space - production drives {@code VulkanSlabSpace}
 * only - so each module's tests hold their own copy instead of reaching across.
 */
public final class TestSlabSpace implements SlabSpace, AutoCloseable {

    private final Arena arena;
    private final MemorySegment segment;

    public TestSlabSpace(long capacityBytes) {
        this.arena = Arena.ofAuto();
        this.segment = arena.allocate(capacityBytes, 256L);
    }

    @Override
    public long capacity() {
        return segment.byteSize();
    }

    @Override
    public MemorySegment segment(long offset, long length) {
        if (offset < 0L || length < 0L || offset + length > segment.byteSize()) {
            throw new IndexOutOfBoundsException("range [" + offset + ", +" + length
                    + ") is outside the slab space of " + segment.byteSize() + " bytes");
        }
        return segment.asSlice(offset, length);
    }

    @Override
    public long bufferHandle() {
        return 0L;
    }

    @Override
    public long bufferBaseOffset() {
        return 0L;
    }

    @Override
    public void close() {
        // Arena.ofAuto segments are GC-managed; nothing to release explicitly. The method exists
        // so callers can hold the space in try-with-resources uniformly with the Vulkan shape.
    }
}
