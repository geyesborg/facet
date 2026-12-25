package org.soutalab.facet.vulkan.terrain.lane4;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.lod.LodQuad;
import org.soutalab.facet.core.lod.LodTileDesc;
import org.soutalab.facet.vulkan.terrain.lane1.SlabSpace;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The descriptor snapshot is the table the cull stage and the GPU both read
 * by the returned count, so both destinations must hold every resident tile.
 * A short destination used to publish a partial table: a too-small segment
 * threw mid-loop after the first descriptors were already written, and a
 * short outCopy silently kept stale slots while the count still named them.
 */
class LodTileStoreSnapshotContractTest {

    private static final class HeapSlabSpace implements SlabSpace {
        private final Arena arena = Arena.ofConfined();
        private final MemorySegment segment;

        HeapSlabSpace(long bytes) {
            this.segment = arena.allocate(bytes, 16L);
        }

        @Override
        public long capacity() {
            return segment.byteSize();
        }

        @Override
        public MemorySegment segment(long offset, long length) {
            return segment.asSlice(offset, length);
        }

        @Override
        public long bufferHandle() {
            return 1L;
        }

        @Override
        public long bufferBaseOffset() {
            return 0L;
        }

        void close() {
            arena.close();
        }
    }

    private static LodTileStore storeWithTwoTiles(HeapSlabSpace space) {
        LodTileStore store = new LodTileStore(space, 16);
        int[] op = {LodQuad.packWord0(0, 0, 64, 1, false, 4, 4),
                LodQuad.packWord1(100, 120, 80, 63, false, false),
                LodQuad.packWord2(15, 0, 0xFF, 1, 0)};
        assertTrue(store.uploadTile(new LodTileGeometryRaw(
                1, 0, 0, 0, 0, 0, 0, op, 1, new int[0], 0, 0, 64), 1L));
        assertTrue(store.uploadTile(new LodTileGeometryRaw(
                1, 1, 0, 32, 0, 0, 0, op, 1, new int[0], 0, 0, 64), 1L));
        assertEquals(2, store.tileCount());
        return store;
    }

    @Test
    void exactDestinationsReceiveEveryResidentDescriptor() {
        HeapSlabSpace space = new HeapSlabSpace(4096L);
        try (Arena arena = Arena.ofConfined()) {
            LodTileStore store = storeWithTwoTiles(space);
            MemorySegment dst = arena.allocate(2L * LodTileDesc.BYTE_SIZE, 8L);
            LodTileDesc[] outCopy = new LodTileDesc[2];
            assertEquals(2, store.snapshotDescriptors(dst, outCopy));
            assertNotNull(outCopy[0]);
            assertNotNull(outCopy[1]);
            assertEquals(outCopy[0].tileOriginX(),
                    LodTileDesc.readFrom(dst, 0L).tileOriginX());
            assertEquals(outCopy[1].tileOriginX(),
                    LodTileDesc.readFrom(dst, LodTileDesc.BYTE_SIZE).tileOriginX());
            // A null outCopy stays legal: the segment alone is the snapshot.
            assertEquals(2, store.snapshotDescriptors(dst, null));
        } finally {
            space.close();
        }
    }

    @Test
    void shortSegmentIsRefusedBeforeAnyDescriptorIsWritten() {
        HeapSlabSpace space = new HeapSlabSpace(4096L);
        try (Arena arena = Arena.ofConfined()) {
            LodTileStore store = storeWithTwoTiles(space);
            MemorySegment dst = arena.allocate(LodTileDesc.BYTE_SIZE, 8L);
            dst.fill((byte) 0x5A);
            LodTileDesc[] outCopy = new LodTileDesc[2];
            IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                    () -> store.snapshotDescriptors(dst, outCopy));
            assertTrue(e.getMessage().contains("48"), e.getMessage());
            assertTrue(e.getMessage().contains("96"), e.getMessage());
            for (long i = 0; i < dst.byteSize(); i++) {
                assertEquals((byte) 0x5A, dst.get(ValueLayout.JAVA_BYTE, i),
                        "refused snapshot must not publish a partial table");
            }
            assertNull(outCopy[0]);
            assertNull(outCopy[1]);
        } finally {
            space.close();
        }
    }

    @Test
    void shortOutCopyIsRefusedInsteadOfSilentlyTruncating() {
        HeapSlabSpace space = new HeapSlabSpace(4096L);
        try (Arena arena = Arena.ofConfined()) {
            LodTileStore store = storeWithTwoTiles(space);
            MemorySegment dst = arena.allocate(2L * LodTileDesc.BYTE_SIZE, 8L);
            dst.fill((byte) 0x5A);
            LodTileDesc[] outCopy = new LodTileDesc[1];
            IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                    () -> store.snapshotDescriptors(dst, outCopy));
            assertTrue(e.getMessage().contains("outCopy"), e.getMessage());
            assertNull(outCopy[0]);
            for (long i = 0; i < dst.byteSize(); i++) {
                assertEquals((byte) 0x5A, dst.get(ValueLayout.JAVA_BYTE, i),
                        "refused snapshot must not publish a partial table");
            }
        } finally {
            space.close();
        }
    }

    @Test
    void nullSegmentIsRefusedAndEmptyStoreSnapshotsToNothing() {
        HeapSlabSpace space = new HeapSlabSpace(4096L);
        try (Arena arena = Arena.ofConfined()) {
            LodTileStore empty = new LodTileStore(space, 16);
            assertEquals(0, empty.snapshotDescriptors(arena.allocate(0L, 8L), new LodTileDesc[0]));
            LodTileStore store = storeWithTwoTiles(space);
            assertThrows(IllegalArgumentException.class,
                    () -> store.snapshotDescriptors(null, new LodTileDesc[2]));
        } finally {
            space.close();
        }
    }
}
