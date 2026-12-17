package org.soutalab.facet.vulkan.terrain.lane1;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.geometry.GeneralQuad;
import org.soutalab.facet.core.geometry.PackedAxisQuad;
import org.soutalab.facet.core.geometry.SectionDesc;
import org.soutalab.facet.core.shader.TerrainVertexRequirements;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * #1822: {@code captureSlotTableSnapshot} runs once per frame on the pack
 * snapshot capture path and used to defensively clone eight slot-table arrays
 * on every call. The clone is now memoized on the store's mutation key
 * (generation / slotMutationSeq / translucentGeneration): while the slot
 * tables are unchanged the previous snapshot instance is returned, and every
 * mutation path - upload, removal, and the requirements switch's
 * replace-in-place descriptor rewrite (which does not bump the generation) -
 * must produce a fresh snapshot whose contents match the live tables.
 */
class SlotTableSnapshotMemoContractTest {

    private static final TerrainVertexRequirements MC_ENTITY =
            new TerrainVertexRequirements(true, false, false, false);

    private TerrainSectionStore newStore() {
        return new TerrainSectionStore(new HostSlabSpace(1 << 20), new HostSlabSpace(1 << 20),
                new HostSlabSpace(1 << 16));
    }

    private static PackedAxisQuad quad(int x) {
        return PackedAxisQuad.of(x, 0, 0, 1, false, 1, 1, 3, 0, 0, 15, 15, 255, 0, 0, 0, 0);
    }

    private static SectionGeometry geometry(int axisQuads, short[] ids) {
        List<PackedAxisQuad> solid = new ArrayList<>();
        for (int i = 0; i < axisQuads; i++) {
            solid.add(quad(i));
        }
        float[] positions = new float[12];
        return new SectionGeometry(solid, List.of(), List.of(),
                List.of(new GeneralQuad(positions, 1, 0, 0, 0)), List.of(), List.of(), ids);
    }

    @Test
    void steadyStateCaptureReturnsTheSameSnapshotInstance() {
        TerrainSectionStore store = newStore();
        store.upload(3, 1, 2, geometry(2, new short[0]), 1L);
        store.upload(0, 0, 0, geometry(4, new short[0]), 1L);

        TerrainSectionStore.SlotTableSnapshot first = store.captureSlotTableSnapshot();
        TerrainSectionStore.SlotTableSnapshot second = store.captureSlotTableSnapshot();
        assertSame(first, second,
                "an unchanged slot table must not be re-cloned on the next frame's capture");
        assertEquals(2, first.activeCount());
        assertEquals(first.slotMutationSeq(), store.slotMutationSeqVolatile());
    }

    @Test
    void uploadAndRemovalEachProduceAFreshSnapshot() {
        TerrainSectionStore store = newStore();
        store.upload(3, 1, 2, geometry(2, new short[0]), 1L);
        TerrainSectionStore.SlotTableSnapshot before = store.captureSlotTableSnapshot();

        store.upload(0, 0, 0, geometry(4, new short[0]), 1L);
        TerrainSectionStore.SlotTableSnapshot afterUpload = store.captureSlotTableSnapshot();
        assertNotSame(before, afterUpload, "an upload must invalidate the memoized snapshot");
        assertEquals(2, afterUpload.activeCount());
        // The earlier snapshot is a private clone: the upload must not leak into it.
        assertEquals(1, before.activeCount());

        store.remove(3, 1, 2, 2L);
        TerrainSectionStore.SlotTableSnapshot afterRemove = store.captureSlotTableSnapshot();
        assertNotSame(afterUpload, afterRemove, "a removal must invalidate the memoized snapshot");
        assertEquals(1, afterRemove.activeCount());
        assertEquals(2, afterUpload.activeCount(),
                "the pre-removal snapshot keeps its own cloned tables");

        assertSame(afterRemove, store.captureSlotTableSnapshot(),
                "steady state resumes returning the memoized instance after a mutation");
    }

    @Test
    void requirementsSwitchInvalidatesDespiteNoGenerationBump() {
        TerrainSectionStore store = newStore();
        // Since bundle L-I (general mc_Entity), the ids column covers every quad,
        // general ones included: 3 axis quads + the helper's 1 general quad = 4 entries.
        store.upload(1, 2, 3, geometry(3, new short[]{7, 8, 9, 0}), 1L);
        TerrainSectionStore.SlotTableSnapshot before = store.captureSlotTableSnapshot();
        long generationBefore = before.generation();
        SectionDesc descBefore = before.descs()[before.activeSlots()[0]];

        // The switch rewrites descriptors in place without a generation bump;
        // only slotMutationSeq advances, and the memo key must still miss.
        store.setRequirements(MC_ENTITY, 2L);
        TerrainSectionStore.SlotTableSnapshot after = store.captureSlotTableSnapshot();
        assertNotSame(before, after,
                "the requirements switch must invalidate the memoized snapshot");
        assertEquals(generationBefore, after.generation(),
                "the switch itself does not bump the generation - the seq term carries the key");
        SectionDesc descAfter = after.descs()[after.activeSlots()[0]];
        assertEquals(descBefore.sectionX(), descAfter.sectionX());
        org.junit.jupiter.api.Assertions.assertTrue(descAfter.hasAuxiliaryColumn(),
                "the fresh snapshot carries the rewritten descriptor, not the stale clone");
    }

    /**
     * Shallow bytes of the eight arrays {@code captureSlotTableSnapshot} clones,
     * derived from the snapshot's own recorded sizes: a 16 B header per array,
     * 4 B per reference/int element, 1 B per boolean element, and the coords
     * array at three ints per slot. The region allocator's span decides
     * slotHighWater, so the expectation is computed, not pinned to a geometry.
     */
    private static long shallowCloneBytes(TerrainSectionStore.SlotTableSnapshot snapshot) {
        long hw = snapshot.slotHighWater();
        return 8L * 16L + 4L * hw + 4L * hw + 4L * hw + 4L * hw
                + hw + 12L * hw + 4L * snapshot.activeCount() + 4L * snapshot.translucentCount();
    }

    @Test
    void mutationKeyCounterCountsOnlyKeyChangesAndTheirCloneBytes() {
        TerrainSectionStore store = newStore();
        store.upload(3, 1, 2, geometry(2, new short[0]), 1L);
        TerrainSectionStore.setSlotTableSnapshotCounterEnabledForTest(true);
        TerrainSectionStore.resetSlotTableSnapshotCounter();
        try {
            TerrainSectionStore.SlotTableSnapshot first = store.captureSlotTableSnapshot();
            store.captureSlotTableSnapshot();
            store.captureSlotTableSnapshot();
            long[] readings = TerrainSectionStore.slotTableSnapshotCounterReadings();
            assertEquals(3L, readings[0], "every capture is counted");
            assertEquals(1L, readings[1],
                    "only the first capture after the uploads pays the clone");
            long firstBytes = shallowCloneBytes(first);
            assertEquals(firstBytes, readings[2], "clone bytes follow the shallow array sizes");

            store.upload(0, 0, 0, geometry(4, new short[0]), 1L);
            TerrainSectionStore.SlotTableSnapshot second = store.captureSlotTableSnapshot();
            readings = TerrainSectionStore.slotTableSnapshotCounterReadings();
            assertEquals(4L, readings[0]);
            assertEquals(2L, readings[1], "a mutation bumps the change count exactly once");
            assertEquals(firstBytes + shallowCloneBytes(second), readings[2]);
        } finally {
            TerrainSectionStore.setSlotTableSnapshotCounterEnabledForTest(false);
            TerrainSectionStore.resetSlotTableSnapshotCounter();
        }
    }
}
