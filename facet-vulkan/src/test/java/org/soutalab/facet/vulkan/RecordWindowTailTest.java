package org.soutalab.facet.vulkan;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;
import org.soutalab.facet.vulkan.hal.LinearRingAllocator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins the give-back of a window's unwritten records (#2547). An inventory frame with the HUD
 * cache rebuilding opens 8 or 9 windows; each reserved the largest window's size (about 2,110
 * records), so the 16384-record region ran out and the screen's window lost most of its draws.
 */
class RecordWindowTailTest {
    private static final int REGION_RECORDS = 16384;
    private static final int RECORD = InstanceDataStore.RECORD_BYTES;

    private final ByteBuffer memory = MemoryUtil.memCalloc(REGION_RECORDS * RECORD);
    private final LinearRingAllocator region = new LinearRingAllocator((long) REGION_RECORDS * RECORD);
    private final InstanceDataStore store = new InstanceDataStore(new RegionSource(), 256L);

    @AfterEach
    void free() {
        MemoryUtil.memFree(this.memory);
    }

    /** The production allocator behind the store's seam, without a device. */
    private final class RegionSource implements InstanceDataStore.RingSource {
        @Override
        public int slots() {
            return 1;
        }

        @Override
        public long slotCapacity(int slot) {
            return RecordWindowTailTest.this.region.capacity();
        }

        @Override
        public long alloc(int slot, long size, long alignment) {
            return RecordWindowTailTest.this.region.alloc(size, alignment);
        }

        @Override
        public void trimTail(int slot, long end, long newEnd) {
            RecordWindowTailTest.this.region.trimTail(end, newEnd);
        }

        @Override
        public long mappedAddress(int slot, long offset) {
            return MemoryUtil.memAddress(RecordWindowTailTest.this.memory) + offset;
        }

        @Override
        public long buffer(int slot) {
            return 1L;
        }

        @Override
        public long descriptorBase(int slot) {
            return 0L;
        }

        @Override
        public String kind() {
            return "test";
        }

        @Override
        public long usedBytes(int slot) {
            return RecordWindowTailTest.this.region.used();
        }

        @Override
        public void beginSlot(int slot) {
            RecordWindowTailTest.this.region.reset();
        }

        @Override
        public void delete() {
        }
    }

    private static ByteBuffer push(int marker) {
        ByteBuffer block = ByteBuffer.allocateDirect(RECORD);
        for (int i = 0; i < RECORD; i++) {
            block.put(i, (byte) marker);
        }
        return block;
    }

    /** Opens a window of {@code count} records and returns the address of its first one. */
    private long window(int count, int marker) {
        this.store.selectSlot(0);
        ByteBuffer block = push(marker);
        for (int i = 0; i < count; i++) {
            assertEquals(i, this.store.record(block, -1), "record " + i + " of a " + count + "-record window");
        }
        return this.store.recordAddress(0);
    }

    @Test
    void aFrameOfManySmallWindowsStillServesItsLargestWindow() {
        for (int frame = 0; frame < 4; frame++) {
            this.store.beginFrame(0);
            for (int i = 0; i < 10; i++) {
                window(3, 1);
            }
            window(2120, 2);
        }
        assertEquals(0L, this.store.selectFailures(0));
        assertEquals((30L + 2120L) * RECORD, this.region.used() - unusedTail());
    }

    private long unusedTail() {
        // The last window's slice is still open, so its tail has not been given back.
        long used = this.region.used();
        this.store.reselectFallback();
        long written = this.region.used() - 16L * RECORD;
        return used - written;
    }

    @Test
    void earlierWindowsKeepTheirRecords() {
        this.store.beginFrame(0);
        window(2120, 9);
        this.store.beginFrame(0);
        List<Long> addresses = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            addresses.add(window(3 + i, 10 + i));
        }
        for (int i = 0; i < 12; i++) {
            for (int record = 0; record < 3 + i; record++) {
                assertEquals(10 + i, MemoryUtil.memGetByte(addresses.get(i) + (long) record * RECORD),
                        "window " + i + " record " + record);
            }
        }
    }

    @Test
    void aGrownWindowIsTrimmedToo() {
        this.store.beginFrame(0);
        window(300, 1);
        window(1, 2);
        // 256 abandoned by the growth, 300 written, then the open window's remembered demand.
        assertEquals((256L + 300L + 512L) * RECORD, this.region.used());
    }

    @Test
    void aNewFrameNeverTrimsTheFinishedFramesSlice() {
        this.store.beginFrame(0);
        window(5, 1);
        this.store.beginFrame(0);
        // Another tenant lands exactly where the old slice ended.
        this.region.alloc(256L * RECORD, 1L);
        window(1, 2);
        assertEquals(2L * 256L * RECORD, this.region.used());
    }

    @Test
    void onlyTheNewestSliceCanBeShortened() {
        LinearRingAllocator ring = new LinearRingAllocator(1024L);
        assertEquals(0L, ring.alloc(256L, 1L));
        assertEquals(256L, ring.alloc(256L, 1L));
        assertFalse(ring.trimTail(256L, 0L), "an older slice is left alone");
        assertEquals(512L, ring.used());
        assertTrue(ring.trimTail(512L, 300L));
        assertEquals(300L, ring.alloc(100L, 1L));
        assertThrows(IllegalArgumentException.class, () -> ring.trimTail(400L, 401L));
    }

    @Test
    void theReservedHeadIsNeverGivenBack() {
        LinearRingAllocator ring = new LinearRingAllocator(1024L);
        ring.reserveHead(512L);
        assertEquals(512L, ring.alloc(100L, 1L));
        assertThrows(IllegalArgumentException.class, () -> ring.trimTail(612L, 511L));
        assertTrue(ring.trimTail(612L, 512L));
        assertEquals(0L, ring.used());
    }
}
