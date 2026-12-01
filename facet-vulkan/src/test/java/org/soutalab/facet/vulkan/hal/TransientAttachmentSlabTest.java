package org.soutalab.facet.vulkan.hal;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class TransientAttachmentSlabTest {

    private static final class RecordingBacking implements TransientAttachmentSlab.Backing {
        final List<Long> allocations = new ArrayList<>();
        final List<Long> frees = new ArrayList<>();
        private long nextHandle = 100;

        @Override
        public long allocate(long bytes) {
            this.allocations.add(bytes);
            return this.nextHandle++;
        }

        @Override
        public void free(long handle) {
            this.frees.add(handle);
        }
    }

    @Test
    void allocatorAlignsAndSplitsRanges() {
        TransientAttachmentSlab.OffsetAllocator allocator =
                new TransientAttachmentSlab.OffsetAllocator(1024);
        assertEquals(0L, allocator.tryAllocate(100, 1));
        assertEquals(256L, allocator.tryAllocate(100, 256));
        assertEquals(100L, allocator.tryAllocate(50, 1));
        assertNull(allocator.tryAllocate(2048, 1));
    }

    @Test
    void allocatorCoalescesReleasedRanges() {
        TransientAttachmentSlab.OffsetAllocator allocator =
                new TransientAttachmentSlab.OffsetAllocator(512);
        Long a = allocator.tryAllocate(128, 1);
        Long b = allocator.tryAllocate(128, 1);
        allocator.release(a, 128);
        allocator.release(b, 128);
        assertEquals(0L, allocator.tryAllocate(512, 1));
    }

    @Test
    void slabStartsAtZeroBytesAndGrowsWithOneAllocation() {
        RecordingBacking backing = new RecordingBacking();
        try (TransientAttachmentSlab slab = new TransientAttachmentSlab(backing)) {
            assertEquals(0, slab.allocatedBytes());
            TransientAttachmentSlab.Allocation first = slab.acquire(1024, 256);
            assertEquals(0, first.offset());
            // One backing allocation, at the first-allocation size - not one per acquire.
            assertEquals(List.of(TransientAttachmentSlab.FIRST_ALLOCATION_BYTES), backing.allocations);
            slab.acquire(2048, 256);
            assertEquals(1, backing.allocations.size());
            assertEquals(TransientAttachmentSlab.FIRST_ALLOCATION_BYTES, slab.allocatedBytes());
        }
    }

    @Test
    void slabAppendsASegmentWhileAllocationsAreLive() {
        RecordingBacking backing = new RecordingBacking();
        try (TransientAttachmentSlab slab = new TransientAttachmentSlab(backing)) {
            TransientAttachmentSlab.Allocation first = slab.acquire(1024, 1);
            // The first acquisition is live, so its memory cannot move: growth appends a
            // fresh segment instead of replacing the backing, and frees nothing.
            TransientAttachmentSlab.Allocation second =
                    slab.acquire(TransientAttachmentSlab.FIRST_ALLOCATION_BYTES + 1, 1);
            assertEquals(2, backing.allocations.size());
            assertEquals(List.of(), backing.frees);
            assertEquals(100, first.memory());
            assertEquals(101, second.memory());
            assertEquals(0, second.offset());
            assertEquals(TransientAttachmentSlab.FIRST_ALLOCATION_BYTES
                    + TransientAttachmentSlab.FIRST_ALLOCATION_BYTES + 1, slab.allocatedBytes());
            assertEquals(2, slab.liveAllocations());
        }
    }

    @Test
    void slabServesAResidentSetBeyondTheFirstBacking() {
        // The R-247 contract, in PackTextures' shape: acquisitions are held for the owner's
        // lifetime, so a texture set past the first 32 MiB backing must be served, never
        // refused - each 20 MiB claim below lands in its own segment.
        RecordingBacking backing = new RecordingBacking();
        try (TransientAttachmentSlab slab = new TransientAttachmentSlab(backing)) {
            long claim = 20L * 1024 * 1024;
            List<TransientAttachmentSlab.Allocation> held = new ArrayList<>();
            for (int i = 0; i < 3; i++) {
                held.add(slab.acquire(claim, 1));
            }
            assertEquals(3, slab.liveAllocations());
            assertEquals(3, backing.allocations.size());
            assertEquals(List.of(), backing.frees);
            // Once the set drains, a claim no single segment can serve (the segments are
            // 32/32/64 MiB - appended segments double the total capacity) grows by
            // replacement again: every segment is freed and one fresh backing takes over.
            for (TransientAttachmentSlab.Allocation allocation : held) {
                slab.release(allocation);
            }
            slab.acquire(96L * 1024 * 1024, 1);
            assertEquals(4, backing.allocations.size());
            assertEquals(3, backing.frees.size());
        }
    }

    @Test
    void releaseRoutesToTheOwningSegment() {
        RecordingBacking backing = new RecordingBacking();
        try (TransientAttachmentSlab slab = new TransientAttachmentSlab(backing)) {
            long claim = 20L * 1024 * 1024;
            slab.acquire(claim, 1);
            TransientAttachmentSlab.Allocation appended = slab.acquire(claim, 1);
            slab.release(appended);
            // The freed range is in the appended segment: a same-size claim reuses it there
            // (the first segment has only 12 MiB free), not in the first segment.
            TransientAttachmentSlab.Allocation reused = slab.acquire(claim, 1);
            assertEquals(appended.memory(), reused.memory());
            assertEquals(appended.offset(), reused.offset());
        }
    }

    @Test
    void slabRegrowsBetweenFramesAndFreesTheOldBacking() {
        RecordingBacking backing = new RecordingBacking();
        try (TransientAttachmentSlab slab = new TransientAttachmentSlab(backing)) {
            TransientAttachmentSlab.Allocation first = slab.acquire(1024, 1);
            slab.release(first);
            slab.acquire(TransientAttachmentSlab.FIRST_ALLOCATION_BYTES + 4096, 1);
            assertEquals(2, backing.allocations.size());
            assertEquals(1, backing.frees.size());
        }
    }
}
