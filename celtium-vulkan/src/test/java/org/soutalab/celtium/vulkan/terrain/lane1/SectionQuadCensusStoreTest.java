package org.soutalab.celtium.vulkan.terrain.lane1;

import org.junit.jupiter.api.Test;
import org.soutalab.celtium.core.geometry.PackedAxisQuad;
import org.soutalab.celtium.vulkan.SectionQuadCensus;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * R-125 instrument 2 against the real store: an upload to a watched section leaves a slab
 * census that aggregates the stored axis words by (cellU, cellV, texture), and removing
 * the section clears the reading. The quads are built with distinct cells and textures so
 * a census that read the upload's inputs instead of the slab - or aggregated on the wrong
 * fields - cannot pass.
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
