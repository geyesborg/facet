package org.soutalab.facet.vulkan.terrain.lane1;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.geometry.GeneralQuad;
import org.soutalab.facet.vulkan.SectionQuadCensus;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * R-125 sampling instrument Part C against the real store: the presented general
 * re-read aggregates the resident general range by (texture, rect-resolved cell) -
 * the reading the axis-only census never had - and the census summary prints it
 * beside the generation correspondence (the generation the residency was established
 * under against the one the re-read observes) and the store state tail. The rect
 * table is built so the two texture indices resolve to the exhibit's two cells, so a
 * re-read that indexed the slab wrong, resolved the rect with the wrong fallback, or
 * scaled by the wrong cell count cannot pass.
 */
class PresentedGeneralSlabStoreTest {

    private TerrainSectionStore newStore() {
        return new TerrainSectionStore(new HostSlabSpace(1 << 20), new HostSlabSpace(1 << 20),
                new HostSlabSpace(1 << 16));
    }

    private static GeneralQuad general(int textureIndex) {
        return new GeneralQuad(new float[12], textureIndex, 0, 0, 0);
    }

    /** A 16-entry rect table: index 5 sits on cell (11,6), index 9 on cell (26,25). */
    private static float[] rectTable() {
        float[] rects = new float[16 * 4];
        rects[5 * 4] = 11.0f / 64.0f;
        rects[5 * 4 + 1] = 6.0f / 32.0f;
        rects[9 * 4] = 26.0f / 64.0f;
        rects[9 * 4 + 1] = 25.0f / 32.0f;
        return rects;
    }

    @Test
    void presentedGeneralReReadResolvesCellsThroughTheRectTable() {
        SectionQuadCensus.setWatchedForTest("14,3,12;13,2,13");
        TerrainSectionStore store = newStore();
        try {
            SectionGeometry geometry = new SectionGeometry(
                    List.of(), List.of(), List.of(),
                    List.of(general(5), general(5), general(9)),
                    List.of(), List.of(), new short[0]);
            store.upload(14, 3, 12, geometry, 1L);

            assertTrue(store.capturePresentedGeneralSlab(14, 3, 12, rectTable(), 64.0f, 32.0f));
            String summary = SectionQuadCensus.summary();
            assertTrue(summary.contains("presentedGeneral=[quads=3 distinct=2"), summary);
            assertTrue(summary.contains("tex=5/cell=(11,6):2"), summary);
            assertTrue(summary.contains("tex=9/cell=(26,25):1"), summary);
            // One upload established the residency at generation 1, and the re-read
            // observes the same generation: the correspondence agrees.
            assertTrue(summary.contains("gens=[slab=1 presented=1 match=true]"), summary);

            // The store state tail rides the same summary.
            SectionQuadCensus.noteStoreReadings(2L, 3L, 4L, store.generation());
            String withStore = SectionQuadCensus.summary();
            assertTrue(withStore.contains("store=[refusedAxis=2 refusedGeneral=3 refusedAux=4 gen=1]"),
                    withStore);

            // A section that is not resident has nothing to re-read.
            assertFalse(store.capturePresentedGeneralSlab(1, 1, 1, rectTable(), 64.0f, 32.0f));
        } finally {
            SectionQuadCensus.clearSection(14, 3, 12);
            SectionQuadCensus.resetWatchedForTest();
        }
    }

    @Test
    void outOfTableTextureIndexFallsBackToRectZero() {
        SectionQuadCensus.setWatchedForTest("14,3,12;13,2,13");
        TerrainSectionStore store = newStore();
        try {
            // Index 40 is outside the 16-entry table: the vertex stage's rule resolves
            // it through rect 0, whose uvMin is (0,0) here - cell (0,0).
            SectionGeometry geometry = new SectionGeometry(
                    List.of(), List.of(), List.of(),
                    List.of(general(40)), List.of(), List.of(), new short[0]);
            store.upload(13, 2, 13, geometry, 1L);
            assertTrue(store.capturePresentedGeneralSlab(13, 2, 13, rectTable(), 64.0f, 32.0f));
            String summary = SectionQuadCensus.summary();
            assertTrue(summary.contains("presentedGeneral=[quads=1 distinct=1"), summary);
            assertTrue(summary.contains("tex=40/cell=(0,0):1"), summary);
        } finally {
            SectionQuadCensus.clearSection(13, 2, 13);
            SectionQuadCensus.resetWatchedForTest();
        }
    }
}
