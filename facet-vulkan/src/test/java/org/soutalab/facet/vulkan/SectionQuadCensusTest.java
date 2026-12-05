package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract of the R-125 section census (instruments 2, 4 and 5): the watch list parses,
 * each reading renders the values noted for a watched section - slab aggregation ordered
 * by count, build stamp, path counts - and clearing a section returns every reading to
 * absent. The production default watch list is empty (opt-in); the tests that render
 * readings arm the exhibit sections (14,3,12) and (13,2,13) explicitly through
 * {@code setWatchedForTest} and restore the default in a finally block.
 */
class SectionQuadCensusTest {

    @Test
    void parseWatchedReadsTriplesAndSkipsMalformedEntries() {
        List<Long> keys = SectionQuadCensus.parseWatched("14,3,12; junk ;13,2,13;1,2");
        assertEquals(List.of(SectionQuadCensus.key(14, 3, 12), SectionQuadCensus.key(13, 2, 13)), keys);
        assertTrue(SectionQuadCensus.parseWatched(null).isEmpty());
        assertTrue(SectionQuadCensus.parseWatched("").isEmpty());
    }

    @Test
    void defaultWatchListIsEmpty() {
        assertFalse(SectionQuadCensus.isWatched(14, 3, 12));
        assertFalse(SectionQuadCensus.isWatched(13, 2, 13));
        assertTrue(SectionQuadCensus.watchedSections().isEmpty());
    }

    @Test
    void captureGateRequiresAParsedSection() {
        try {
            SectionQuadCensus.setWatchedForTest("malformed");
            assertFalse(SectionQuadCensus.hasWatchedSections());
            SectionQuadCensus.setWatchedForTest("malformed;14,3,12");
            assertTrue(SectionQuadCensus.hasWatchedSections());
        } finally {
            SectionQuadCensus.resetWatchedForTest();
        }
    }

    @Test
    void slabStampAndPathRenderAndClear() {
        SectionQuadCensus.setWatchedForTest("14,3,12;13,2,13");
        try {
            Map<Long, Integer> aggregation = Map.of(
                    SectionQuadCensus.aggKey(56, 7, 3), 980,
                    SectionQuadCensus.aggKey(57, 0, 0), 12,
                    SectionQuadCensus.aggKey(56, 0, 0), 44);
            SectionQuadCensus.noteSlab(14, 3, 12, aggregation, 1036);
            SectionQuadCensus.noteBuildStamp(14, 3, 12, 2, 123456L);
            SectionQuadCensus.notePathCounts(14, 3, 12, Map.of(1234, new long[]{980, 0}));
            SectionQuadCensus.noteEmittedGeneral(14, 3, 12,
                    Map.of((1234L << 32) | 30L, new int[]{164, 7}));

            String summary = SectionQuadCensus.summary();
            assertTrue(summary.contains("sectionCensus[14,3,12]=[slab=[quads=1036 distinct=3"), summary);
            // Ordered by count descending: the (7,3) entry first, then (0,0)/tex56, then tex57.
            int first = summary.indexOf("tex=56/cell=(7,3):980");
            int second = summary.indexOf("tex=56/cell=(0,0):44");
            int third = summary.indexOf("tex=57/cell=(0,0):12");
            assertTrue(first >= 0 && second > first && third > second, summary);
            assertTrue(summary.contains("stamp=[gen=2 tick=123456]"), summary);
            assertTrue(summary.contains("path=[state=1234 axis=980 general=0]"), summary);
            assertTrue(summary.contains(
                    "emittedGeneral=[state=1234 tex=30 out=164 culled=7]"), summary);
            // The neighbour section was never noted: its readings are absent, not stale.
            assertTrue(summary.contains("sectionCensus[13,2,13]=[slab=[absent] shape=[absent] stamp=[absent] path=[absent] emittedGeneral=[absent] presented=[absent] cmds=[absent] presentedGeneral=[absent] gens=[absent]]"),
                    summary);

            SectionQuadCensus.clearSection(14, 3, 12);
            String cleared = SectionQuadCensus.summary();
            assertTrue(cleared.contains("sectionCensus[14,3,12]=[slab=[absent] shape=[absent] stamp=[absent] path=[absent] emittedGeneral=[absent] presented=[absent] cmds=[absent] presentedGeneral=[absent] gens=[absent]]"),
                    cleared);
        } finally {
            SectionQuadCensus.clearSection(14, 3, 12);
            SectionQuadCensus.resetWatchedForTest();
        }
    }

    @Test
    void presentedSlabRendersBesideTheUploadReadingWithItsMatch() {
        SectionQuadCensus.setWatchedForTest("14,3,12;13,2,13");
        try {
            Map<Long, Integer> upload = Map.of(SectionQuadCensus.aggKey(56, 11, 6), 900);
            SectionQuadCensus.noteSlab(14, 3, 12, upload, 900);
            SectionQuadCensus.notePresentedSlab(14, 3, 12, upload, 900);
            String agreeing = SectionQuadCensus.summary();
            assertTrue(agreeing.contains("presented=[quads=900 distinct=1 match=true"), agreeing);
            assertTrue(agreeing.contains("tex=56/cell=(11,6):900"), agreeing);

            // A bucket the upload reading does not have: the presented range was
            // overwritten after upload, and the match flag says so without argument.
            SectionQuadCensus.notePresentedSlab(14, 3, 12,
                    Map.of(SectionQuadCensus.aggKey(56, 11, 6), 800,
                            SectionQuadCensus.aggKey(56, 26, 25), 100), 900);
            String diverged = SectionQuadCensus.summary();
            assertTrue(diverged.contains("presented=[quads=900 distinct=2 match=false"), diverged);
            assertTrue(diverged.contains("tex=56/cell=(26,25):100"), diverged);

            SectionQuadCensus.clearSection(14, 3, 12);
            assertTrue(SectionQuadCensus.summary().contains("presented=[absent]"),
                    SectionQuadCensus.summary());
        } finally {
            SectionQuadCensus.clearSection(14, 3, 12);
            SectionQuadCensus.resetWatchedForTest();
        }
    }

    @Test
    void issuedCommandsRenderPerLayerAndStreamWithTheirPath() {
        SectionQuadCensus.setWatchedForTest("14,3,12;13,2,13");
        try {
            SectionQuadCensus.noteIssuedCommand(14, 3, 12, 0, 0, 1234, 900, 7, false);
            SectionQuadCensus.noteIssuedCommand(14, 3, 12, 0, 1, 55, 12, 7, false);
            SectionQuadCensus.noteIssuedCommand(14, 3, 12, 2, 0, 77, 3, 7, false);
            String cpu = SectionQuadCensus.summary();
            assertTrue(cpu.contains("cmds=[path=cpu l0/axis fq=1234 n=900 slot=7"
                    + " l0/general fq=55 n=12 slot=7 l2/axis fq=77 n=3 slot=7]"), cpu);

            // The GPU path replaces the tag; a new upload clears the reading entirely.
            SectionQuadCensus.noteIssuedCommand(14, 3, 12, 1, 0, 9, 4, 7, true);
            assertTrue(SectionQuadCensus.summary().contains("cmds=[path=gpu"), SectionQuadCensus.summary());
            SectionQuadCensus.noteSlab(14, 3, 12, Map.of(SectionQuadCensus.aggKey(1, 0, 0), 1), 1);
            assertTrue(SectionQuadCensus.summary().contains("cmds=[absent]"), SectionQuadCensus.summary());
        } finally {
            SectionQuadCensus.clearSection(14, 3, 12);
            SectionQuadCensus.resetWatchedForTest();
        }
    }

    @Test
    void atlasBindRecordRendersObservedPairAndWrites() {
        SectionQuadCensus.setWatchedForTest("14,3,12;13,2,13");
        try {
            assertTrue(SectionQuadCensus.summary().contains("atlasBind=[none]"),
                    SectionQuadCensus.summary());
            SectionQuadCensus.noteAtlasObserved(0xABCDL, 0x1234L);
            SectionQuadCensus.noteAtlasBind(0, 0xABCDL, 0x1234L, 4);
            SectionQuadCensus.noteAtlasBind(1, 0xABCDL, 0x99L, 4);
            String summary = SectionQuadCensus.summary();
            assertTrue(summary.contains("atlasBind=[observed view=abcd key=1234 writes=2"), summary);
            assertTrue(summary.contains("slot=0/view=abcd/key=1234/lod=4"), summary);
            assertTrue(summary.contains("slot=1/view=abcd/key=99/lod=4"), summary);

            SectionQuadCensus.clearAtlasBinds();
            assertTrue(SectionQuadCensus.summary().contains("atlasBind=[none]"),
                    SectionQuadCensus.summary());
        } finally {
            SectionQuadCensus.clearAtlasBinds();
            SectionQuadCensus.resetWatchedForTest();
        }
    }

    @Test
    void watchedSectionsDecodeBackToCoordinates() {
        SectionQuadCensus.setWatchedForTest("14,3,12;13,2,13");
        try {
            List<int[]> sections = SectionQuadCensus.watchedSections();
            assertEquals(2, sections.size());
            assertTrue(sections.stream().anyMatch(c -> c[0] == 14 && c[1] == 3 && c[2] == 12));
            assertTrue(sections.stream().anyMatch(c -> c[0] == 13 && c[1] == 2 && c[2] == 13));
        } finally {
            SectionQuadCensus.resetWatchedForTest();
        }
    }

    @Test
    void slabReadingIsReplacedNotAccumulated() {
        SectionQuadCensus.setWatchedForTest("14,3,12;13,2,13");
        try {
            SectionQuadCensus.noteSlab(13, 2, 13,
                    Map.of(SectionQuadCensus.aggKey(1, 0, 0), 5), 5);
            SectionQuadCensus.noteSlab(13, 2, 13,
                    Map.of(SectionQuadCensus.aggKey(2, 1, 1), 7), 7);
            String summary = SectionQuadCensus.summary();
            assertTrue(summary.contains("sectionCensus[13,2,13]=[slab=[quads=7 distinct=1"), summary);
            assertTrue(summary.contains("tex=2/cell=(1,1):7"), summary);
        } finally {
            SectionQuadCensus.clearSection(13, 2, 13);
            SectionQuadCensus.resetWatchedForTest();
        }
    }

    @Test
    void watchedStatesRoundTrip() {
        SectionQuadCensus.noteWatchedStates(new int[]{1234, 77});
        org.junit.jupiter.api.Assertions.assertArrayEquals(
                new int[]{1234, 77}, SectionQuadCensus.watchedStates());
        SectionQuadCensus.noteWatchedStates(new int[0]);
        assertEquals(0, SectionQuadCensus.watchedStates().length);
    }

    @Test
    void aggKeyPacksTextureAndCell() {
        long key = SectionQuadCensus.aggKey(56, 263, 771);
        assertEquals(56, (int) (key >> 32));
        assertEquals(263 | (771 << 16), (int) key);
    }

    @Test
    void shapeKeyPacksPositionFields() {
        long key = SectionQuadCensus.shapeKey(56, 2, true, 12, 16);
        assertEquals(56, (int) (key >>> 24));
        assertEquals(2, (int) ((key >>> 22) & 3));
        assertEquals(1, (int) ((key >>> 21) & 1));
        assertEquals(12, (int) ((key >>> 15) & 63));
        assertEquals(16, (int) ((key >>> 9) & 63) + 1);
    }

    @Test
    void slabShapeRendersAndClears() {
        SectionQuadCensus.setWatchedForTest("14,3,12;13,2,13");
        try {
            SectionQuadCensus.noteSlabShape(14, 3, 12, Map.of(
                    SectionQuadCensus.shapeKey(56, 1, false, 13, 1), 1,
                    SectionQuadCensus.shapeKey(56, 2, false, 12, 1), 2,
                    SectionQuadCensus.shapeKey(56, 0, true, 12, 16), 3));
            String summary = SectionQuadCensus.summary();
            // Ordered by count descending: the merged side face first.
            int first = summary.indexOf("tex=56/axis=0/neg=1/minY=12/extV=16:3");
            int second = summary.indexOf("tex=56/axis=2/neg=0/minY=12/extV=1:2");
            int third = summary.indexOf("tex=56/axis=1/neg=0/minY=13/extV=1:1");
            assertTrue(first >= 0 && second > first && third > second, summary);

            SectionQuadCensus.clearSection(14, 3, 12);
            assertTrue(SectionQuadCensus.summary().contains("shape=[absent]"),
                    SectionQuadCensus.summary());
        } finally {
            SectionQuadCensus.clearSection(14, 3, 12);
            SectionQuadCensus.resetWatchedForTest();
        }
    }
}
