package org.soutalab.facet.vulkan.terrain.lane1;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.geometry.GeneralQuad;
import org.soutalab.facet.core.geometry.PackedAxisQuad;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * A refused upload's partial allocations were never written or published:
 * the refusal is decided before any slab write, descriptor or copy names
 * them, so no GPU submission can read them and they must return to the
 * free runs at once. Parking them timeline-deferred (the resident-range
 * rule) lets every refused retry park another copy until collection
 * passes, so refusals consume the very free space whose absence refused
 * them - the amplification half of the 2026-12-21 pack-mode resident
 * collapse. {@code LodTileStore} already frees its partial allocation
 * immediately; the Lane 1 store must match.
 */
class RefusedUploadPartialAllocationContractTest {

    private static SectionGeometry oneAxisOneGeneralQuadSection() {
        PackedAxisQuad axis = PackedAxisQuad.of(0, 0, 0, 1, false, 1, 1, 3, 0, 0, 15, 15, 255, 0, 0, 0, 0);
        return new SectionGeometry(
                List.of(axis), List.of(), List.of(),
                List.of(new GeneralQuad(new float[12], 1, 0, 0, 0)), List.of(), List.of(),
                new short[]{42, 43});
    }

    @Test
    void refusedUploadLeavesNoParkedPartialAllocations() {
        // 4 bytes of aux space: the axis and general ranges allocate, then
        // the 16-byte corner-light column (2 quads) cannot fit and the
        // upload is refused.
        TerrainSectionStore store = new TerrainSectionStore(
                new HostSlabSpace(4096), new HostSlabSpace(4096), new HostSlabSpace(4));
        assertThrows(IllegalStateException.class,
                () -> store.upload(0, 0, 0, oneAxisOneGeneralQuadSection(), 7L));
        assertEquals(0L, store.axisUsedBytes(),
                "a refused upload's axis range was never published and must not stay parked");
        assertEquals(0L, store.generalUsedBytes(),
                "a refused upload's general range was never published and must not stay parked");
        assertEquals(0L, store.auxUsedBytes());
    }

    @Test
    void immediateReleaseMakesRangeReusableWithoutCollectionOnBothLedgers() {
        for (SlabAllocator ledger : java.util.List.of(
                new SlabRegion(4096), new RegionArena(4096))) {
            long a = ledger.allocate(1024, 16);
            long b = ledger.allocate(1024, 16);
            ledger.releaseImmediate(a, 1024);
            assertEquals(1024L, ledger.usedBytes(),
                    "usedBytes drops at once, no collectCompleted needed");
            assertEquals(0, ledger.pendingFreeCount(),
                    "an immediate release parks nothing");
            assertEquals(a, ledger.allocate(1024, 16),
                    "the range is reusable in the same frame");
            ledger.releaseDeferred(b, 1024, 9L);
            assertEquals(2048L, ledger.usedBytes(),
                    "a published range still parks until its timeline passes");
        }
    }

    @Test
    void repeatedRefusalsDoNotAccumulateParkedBytes() {
        TerrainSectionStore store = new TerrainSectionStore(
                new HostSlabSpace(4096), new HostSlabSpace(4096), new HostSlabSpace(4));
        for (int attempt = 0; attempt < 16; attempt++) {
            long timeline = 100L + attempt;
            assertThrows(IllegalStateException.class,
                    () -> store.upload(0, 0, 0, oneAxisOneGeneralQuadSection(), timeline));
        }
        assertEquals(0L, store.axisUsedBytes(),
                "16 refused retries park nothing: refusal must not amplify slab fill");
        assertEquals(0L, store.generalUsedBytes());
        assertEquals(0L, store.auxUsedBytes());
    }
}
