package org.soutalab.facet.vulkan.terrain.lane1;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.geometry.PackedAxisQuad;
import org.soutalab.facet.vulkan.SectionQuadCensus;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * R-125 instrument 2 against the real store: an upload to a watched section leaves a slab
 * census that aggregates the stored axis words by (cellU, cellV, texture), and removing
 * the section clears the reading. The quads are built with distinct cells and textures so
 * a census that read the upload's inputs instead of the slab - or aggregated on the wrong
 * fields - cannot pass. The production default watch list is empty (opt-in), so the
 * watched-section tests arm the exhibit section explicitly through
 * {@code SectionQuadCensus.setWatchedForTest} and restore the default in a finally block.
 */
class SectionQuadCensusStoreTest {

    private TerrainSectionStore newStore() {
        return new TerrainSectionStore(new HostSlabSpace(1 << 20), new HostSlabSpace(1 << 20),
                new HostSlabSpace(1 << 16));
    }

    private static PackedAxisQuad quad(int texture, int cellU, int cellV) {
        return PackedAxisQuad.of(0, 0, 0, 1, false, 1, 1, texture, cellU, cellV,
                15, 15, 255, 0, 0, 0, 0);
    }

    @Test
    void uploadToWatchedSectionLeavesSlabCensusAndRemoveClearsIt() {
        SectionQuadCensus.setWatchedForTest("14,3,12;13,2,13");
        TerrainSectionStore store = newStore();
        try {
            // Two quads on the concrete cell, one on the missing cell, one elsewhere.
            SectionGeometry geometry = new SectionGeometry(
                    List.of(quad(56, 7, 3), quad(56, 7, 3), quad(57, 0, 0), quad(58, 2, 9)),
                    List.of(), List.of(), List.of(), List.of(), List.of(), new short[0]);
            store.upload(14, 3, 12, geometry, 1L);
            String summary = SectionQuadCensus.summary();
            assertTrue(summary.contains("sectionCensus[14,3,12]=[slab=[quads=4 distinct=3"), summary);
            assertTrue(summary.contains("tex=56/cell=(7,3):2"), summary);
            assertTrue(summary.contains("tex=57/cell=(0,0):1"), summary);
            assertTrue(summary.contains("tex=58/cell=(2,9):1"), summary);

            store.remove(14, 3, 12, 2L);
            String cleared = SectionQuadCensus.summary();
            assertTrue(cleared.contains("sectionCensus[14,3,12]=[slab=[absent]"), cleared);
        } finally {
            SectionQuadCensus.clearSection(14, 3, 12);
            SectionQuadCensus.resetWatchedForTest();
        }
    }

    /**
     * R-125 discriminator instrument 1: the presented re-read observes the slab as it
     * stands at presentation time. Right after the upload it agrees with the upload
     * reading; after a direct write into the slab range the descriptor points at - a
     * write no upload made - the re-read shows the new cell while the upload reading
     * still shows the uploaded geometry, which is exactly the split the XA leg needs.
     */
    @Test
    void presentedReReadSeesSlabWritesTheUploadNeverMade() {
        SectionQuadCensus.setWatchedForTest("14,3,12;13,2,13");
        HostSlabSpace axis = new HostSlabSpace(1 << 20);
        TerrainSectionStore store = new TerrainSectionStore(axis,
                new HostSlabSpace(1 << 20), new HostSlabSpace(1 << 16));
        try {
            SectionGeometry geometry = new SectionGeometry(
                    List.of(quad(56, 11, 6), quad(56, 11, 6)),
                    List.of(), List.of(), List.of(), List.of(), List.of(), new short[0]);
            store.upload(14, 3, 12, geometry, 1L);
            org.soutalab.facet.core.geometry.SectionDesc desc = store.descriptor(14, 3, 12);

            assertTrue(store.capturePresentedSlab(14, 3, 12));
            String agreeing = SectionQuadCensus.summary();
            assertTrue(agreeing.contains("presented=[quads=2 distinct=1 match=true"), agreeing);
            assertTrue(agreeing.contains("tex=56/cell=(11,6):2"), agreeing);

            // Overwrite the first quad in place with a quad of another cell: no upload,
            // no census note - only the presented re-read can see it.
            java.lang.foreign.MemorySegment segment =
                    axis.segment(desc.axisSlabOffset(), PackedAxisQuad.BYTE_SIZE);
            quad(56, 26, 25).writeTo(segment, 0L);
            assertTrue(store.capturePresentedSlab(14, 3, 12));
            String diverged = SectionQuadCensus.summary();
            assertTrue(diverged.contains("presented=[quads=2 distinct=2 match=false"), diverged);
            assertTrue(diverged.contains("tex=56/cell=(26,25):1"), diverged);
            // The upload reading is untouched by the overwrite.
            assertTrue(diverged.contains("slab=[quads=2 distinct=1"), diverged);

            // A section that is not resident has nothing to re-read.
            assertFalse(store.capturePresentedSlab(1, 1, 1));
        } finally {
            SectionQuadCensus.clearSection(14, 3, 12);
            SectionQuadCensus.resetWatchedForTest();
        }
    }

    @Test
    void uploadToUnwatchedSectionLeavesNoReading() {
        TerrainSectionStore store = newStore();
        SectionGeometry geometry = new SectionGeometry(
                List.of(quad(56, 7, 3)), List.of(), List.of(),
                List.of(), List.of(), List.of(), new short[0]);
        store.upload(1, 1, 1, geometry, 1L);
        String summary = SectionQuadCensus.summary();
        assertTrue(!summary.contains("sectionCensus[1,1,1]"), summary);
    }
}
