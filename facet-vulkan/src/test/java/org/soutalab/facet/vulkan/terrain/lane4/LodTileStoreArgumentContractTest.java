package org.soutalab.facet.vulkan.terrain.lane4;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.lod.LodQuad;
import org.soutalab.facet.vulkan.terrain.lane1.SlabSpace;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Store entry points name their bad arguments instead of failing unnamed or
 * silently: a null slab used to NPE inside the constructor, a non-positive
 * tile cap built a store that refused every upload forever, a null geometry
 * NPE'd on key(), and an out-of-field near-overlap mask was silently dropped
 * when the tile was not resident while the same mask threw on a resident
 * tile.
 */
class LodTileStoreArgumentContractTest {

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

    @Test
    void nullSlabAndNonPositiveCapAreRefusedByName() {
        IllegalArgumentException nullSlab = assertThrows(IllegalArgumentException.class,
                () -> new LodTileStore(null, 16));
        assertTrue(nullSlab.getMessage().contains("slabSpace"), nullSlab.getMessage());
        HeapSlabSpace space = new HeapSlabSpace(4096L);
        try {
            for (int cap : new int[]{0, -1, Integer.MIN_VALUE}) {
                IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                        () -> new LodTileStore(space, cap));
                assertTrue(e.getMessage().contains("maxTiles"), e.getMessage());
                assertTrue(e.getMessage().contains(String.valueOf(cap)), e.getMessage());
            }
            // The smallest legal cap still builds and holds its one tile.
            LodTileStore store = new LodTileStore(space, 1);
            int[] op = {LodQuad.packWord0(0, 0, 64, 1, false, 4, 4),
                    LodQuad.packWord1(100, 120, 80, 63, false, false),
                    LodQuad.packWord2(15, 0, 0xFF, 1, 0)};
            assertTrue(store.uploadTile(new LodTileGeometryRaw(
                    1, 0, 0, 0, 0, 0, 0, op, 1, new int[0], 0, 0, 64), 1L));
            assertEquals(1, store.tileCount());
        } finally {
            space.close();
        }
    }

    @Test
    void nullGeometryIsRefusedByName() {
        HeapSlabSpace space = new HeapSlabSpace(4096L);
        try {
            LodTileStore store = new LodTileStore(space, 16);
            IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                    () -> store.uploadTile(null, 1L));
            assertTrue(e.getMessage().contains("raw"), e.getMessage());
            assertEquals(0, store.tileCount());
            assertEquals(0L, store.refusalCount());
        } finally {
            space.close();
        }
    }

    @Test
    void outOfFieldMaskIsRefusedWhetherOrNotTheTileIsResident() {
        HeapSlabSpace space = new HeapSlabSpace(4096L);
        try {
            LodTileStore store = new LodTileStore(space, 16);
            for (int mask : new int[]{-1, 0x10000, Integer.MAX_VALUE}) {
                IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                        () -> store.updateNearOverlapMask(1, 9, 9, mask));
                assertTrue(e.getMessage().contains("nearOverlapMask16"), e.getMessage());
            }
            // A legal mask on an absent tile stays a plain false, and the
            // boundary masks stay legal on a resident tile.
            assertFalse(store.updateNearOverlapMask(1, 9, 9, 0xFFFF));
            int[] op = {LodQuad.packWord0(0, 0, 64, 1, false, 4, 4),
                    LodQuad.packWord1(100, 120, 80, 63, false, false),
                    LodQuad.packWord2(15, 0, 0xFF, 1, 0)};
            assertTrue(store.uploadTile(new LodTileGeometryRaw(
                    1, 0, 0, 0, 0, 0, 0, op, 1, new int[0], 0, 0, 64), 1L));
            assertTrue(store.updateNearOverlapMask(1, 0, 0, 0xFFFF));
            assertTrue(store.updateNearOverlapMask(1, 0, 0, 0));
        } finally {
            space.close();
        }
    }
}
