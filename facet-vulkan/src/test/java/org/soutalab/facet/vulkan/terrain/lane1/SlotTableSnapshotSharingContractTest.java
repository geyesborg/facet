package org.soutalab.facet.vulkan.terrain.lane1;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.geometry.GeneralQuad;
import org.soutalab.facet.core.geometry.PackedAxisQuad;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * #1822: {@code captureSlotTableSnapshot} (pack snapshot capture, once per
 * packed frame) and {@code snapshotSlotView} (vis-mask uploads and the draw
 * stage's cache build, several times per frame) each used to defensively
 * clone the same eight slot-table arrays per slot-table mutation, so a
 * frame that touched both seats paid the clone twice. The two seats now
 * share one clone per mutation epoch: whichever seat clones first seeds
 * the other, and both keep their own invalidation keys, so a mutation
 * still produces fresh arrays for both and an older snapshot's arrays are
 * never rewritten by a later upload.
 */
class SlotTableSnapshotSharingContractTest {

    private TerrainSectionStore newStore() {
        return new TerrainSectionStore(new HostSlabSpace(1 << 20), new HostSlabSpace(1 << 20),
                new HostSlabSpace(1 << 16));
    }

    private static PackedAxisQuad quad(int x) {
        return PackedAxisQuad.of(x, 0, 0, 1, false, 1, 1, 3, 0, 0, 15, 15, 255, 0, 0, 0, 0);
    }

    private static SectionGeometry geometry(int axisQuads) {
        List<PackedAxisQuad> solid = new ArrayList<>();
        for (int i = 0; i < axisQuads; i++) {
            solid.add(quad(i));
        }
        return new SectionGeometry(solid, List.of(), List.of(),
                List.of(new GeneralQuad(new float[12], 1, 0, 0, 0)), List.of(), List.of(),
                new short[0]);
    }

    @Test
    void viewAfterCaptureWrapsTheCaptureClone() {
        TerrainSectionStore store = newStore();
        store.upload(3, 1, 2, geometry(2), 1L);
        store.upload(0, 0, 0, geometry(4), 1L);

        TerrainSectionStore.SlotTableSnapshot snap = store.captureSlotTableSnapshot();
        TerrainSectionStore.SlotView view = store.snapshotSlotView();

        assertSame(snap.descs(), view.descs);
        assertSame(snap.layers(), view.layers);
        assertSame(snap.axisFaceCounts(), view.axisFaceCounts);
        assertSame(snap.translucentCentroids(), view.translucentCentroids);
        assertSame(snap.translucentCoplanar(), view.translucentCoplanar);
        assertSame(snap.sectionCoords(), view.sectionCoords);
        assertSame(snap.activeSlots(), view.activeSlots);
        assertSame(snap.translucentSlots(), view.translucentSlots);
        assertEquals(snap.activeCount(), view.activeCount);
        assertEquals(snap.slotHighWater(), view.slotHighWater);
        assertSame(view, store.snapshotSlotView(),
                "the shared view is cached like the view seat's own clone was");
    }

    @Test
    void captureAfterViewReusesTheViewClone() {
        TerrainSectionStore store = newStore();
        store.upload(3, 1, 2, geometry(2), 1L);

        TerrainSectionStore.SlotView view = store.snapshotSlotView();
        TerrainSectionStore.SlotTableSnapshot snap = store.captureSlotTableSnapshot();

        assertSame(view.descs, snap.descs());
        assertSame(view.layers, snap.layers());
        assertSame(view.axisFaceCounts, snap.axisFaceCounts());
        assertSame(view.translucentCentroids, snap.translucentCentroids());
        assertSame(view.translucentCoplanar, snap.translucentCoplanar());
        assertSame(view.sectionCoords, snap.sectionCoords());
        assertSame(view.activeSlots, snap.activeSlots());
        assertSame(view.translucentSlots, snap.translucentSlots());
        assertEquals(view.activeCount, snap.activeCount());
        assertSame(snap, store.captureSlotTableSnapshot(),
                "the seeded capture is the memoized capture instance");
    }

    @Test
    void mutationProducesFreshSharedArraysAndLeavesTheOldCloneAlone() {
        TerrainSectionStore store = newStore();
        store.upload(3, 1, 2, geometry(2), 1L);
        TerrainSectionStore.SlotTableSnapshot before = store.captureSlotTableSnapshot();
        TerrainSectionStore.SlotView viewBefore = store.snapshotSlotView();
        assertSame(before.descs(), viewBefore.descs);

        store.upload(0, 0, 0, geometry(4), 1L);
        TerrainSectionStore.SlotView viewAfter = store.snapshotSlotView();
        TerrainSectionStore.SlotTableSnapshot after = store.captureSlotTableSnapshot();

        assertNotSame(viewBefore.descs, viewAfter.descs,
                "an upload must not hand the previous epoch's arrays to the view seat");
        assertSame(viewAfter.descs, after.descs(),
                "the new epoch's two seats share the new clone again");
        assertEquals(1, before.activeCount(),
                "the earlier snapshot keeps its own epoch's contents");
        assertEquals(2, after.activeCount());
    }
}
