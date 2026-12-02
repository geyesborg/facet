package org.soutalab.facet.forge.terrain;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.SectionQuadCensus;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * R-125 instrument 5 against the real mesher: a build of a watched section counts the
 * watched states' emissions by path - axis for the canonical cube, general for the model
 * state - and a build of an unwatched section counts nothing. Uses
 * {@link SectionMesherTest}'s stub table: STONE (1) is a full cube, MODEL (6) carries
 * one general quad and no axis faces. The production default watch list is empty
 * (opt-in), so both tests arm the exhibit section explicitly through
 * {@code SectionQuadCensus.setWatchedForTest} and restore the default in a finally block.
 */
class SectionMesherPathCensusTest {

    private static final int STONE = 1;
    private static final int MODEL = 6;

    private static WorldSectionSnapshot snapshotAt(int x, int y, int z) {
        WorldSectionSnapshot snap = new WorldSectionSnapshot();
        snap.fill(x, y, z);
        java.util.Arrays.fill(snap.skyLight(), (byte) 15);
        java.util.Arrays.fill(snap.blockLight(), (byte) 0);
        return snap;
    }

    private static void set(WorldSectionSnapshot snap, int x, int y, int z, int state) {
        snap.states()[WorldSectionSnapshot.index(x + 1, y + 1, z + 1)] = state;
    }

    @Test
    void watchedSectionCountsAxisAndGeneralPerState() {
        SectionQuadCensus.setWatchedForTest("14,3,12;13,2,13");
        SectionQuadCensus.noteWatchedStates(new int[]{STONE, MODEL});
        try {
            WorldSectionSnapshot snap = snapshotAt(14, 3, 12);
            set(snap, 8, 8, 8, STONE);
            set(snap, 3, 4, 5, MODEL);
            new SectionMesher().mesh(snap, new SectionMesherTest.Stub(), MesherOptions.PACK_OFF,
                    new MeshBuffers());
            String summary = SectionQuadCensus.summary();
            assertTrue(summary.contains("path=[state=1 axis=6 general=0 state=6 axis=0 general=1]"),
                    summary);
        } finally {
            SectionQuadCensus.noteWatchedStates(new int[0]);
            SectionQuadCensus.clearSection(14, 3, 12);
            SectionQuadCensus.resetWatchedForTest();
        }
    }

    @Test
    void unwatchedSectionCountsNothing() {
        SectionQuadCensus.setWatchedForTest("14,3,12;13,2,13");
        SectionQuadCensus.noteWatchedStates(new int[]{STONE});
        try {
            WorldSectionSnapshot snap = snapshotAt(0, 0, 0);
            set(snap, 8, 8, 8, STONE);
            new SectionMesher().mesh(snap, new SectionMesherTest.Stub(), MesherOptions.PACK_OFF,
                    new MeshBuffers());
            String summary = SectionQuadCensus.summary();
            assertTrue(!summary.contains("sectionCensus[0,0,0]"), summary);
            assertTrue(summary.contains("sectionCensus[14,3,12]=[slab=[absent] shape=[absent] stamp=[absent] path=[absent] emittedGeneral=[absent] presented=[absent] cmds=[absent] presentedGeneral=[absent] gens=[absent]]"),
                    summary);
        } finally {
            SectionQuadCensus.noteWatchedStates(new int[0]);
            SectionQuadCensus.clearSection(14, 3, 12);
            SectionQuadCensus.resetWatchedForTest();
        }
    }
}
