package org.soutalab.celtium.vulkan;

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
 * absent. The watched sections used here are the defaults (14,3,12) and (13,2,13).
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
    void defaultWatchListCoversTheExhibitSections() {
        assertTrue(SectionQuadCensus.isWatched(14, 3, 12));
        assertTrue(SectionQuadCensus.isWatched(13, 2, 13));
        assertFalse(SectionQuadCensus.isWatched(0, 0, 0));
    }

    @Test
    void slabStampAndPathRenderAndClear() {
        try {
            Map<Long, Integer> aggregation = Map.of(
                    SectionQuadCensus.aggKey(56, 7, 3), 980,
                    SectionQuadCensus.aggKey(57, 0, 0), 12,
                    SectionQuadCensus.aggKey(56, 0, 0), 44);
            SectionQuadCensus.noteSlab(14, 3, 12, aggregation, 1036);
            SectionQuadCensus.noteBuildStamp(14, 3, 12, 2, 123456L);
            SectionQuadCensus.notePathCounts(14, 3, 12, Map.of(1234, new long[]{980, 0}));

            String summary = SectionQuadCensus.summary();
            assertTrue(summary.contains("sectionCensus[14,3,12]=[slab=[quads=1036 distinct=3"), summary);
            // Ordered by count descending: the (7,3) entry first, then (0,0)/tex56, then tex57.
            int first = summary.indexOf("tex=56/cell=(7,3):980");
            int second = summary.indexOf("tex=56/cell=(0,0):44");
            int third = summary.indexOf("tex=57/cell=(0,0):12");
            assertTrue(first >= 0 && second > first && third > second, summary);
            assertTrue(summary.contains("stamp=[gen=2 tick=123456]"), summary);
            assertTrue(summary.contains("path=[state=1234 axis=980 general=0]"), summary);
            // The neighbour section was never noted: its readings are absent, not stale.
            assertTrue(summary.contains("sectionCensus[13,2,13]=[slab=[absent] shape=[absent] stamp=[absent] path=[absent]]"),
                    summary);
        } finally {
            SectionQuadCensus.clearSection(14, 3, 12);
        }
        String cleared = SectionQuadCensus.summary();
        assertTrue(cleared.contains("sectionCensus[14,3,12]=[slab=[absent] shape=[absent] stamp=[absent] path=[absent]]"),
                cleared);
    }

    @Test
    void slabReadingIsReplacedNotAccumulated() {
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
        long key = SectionQuadCensus.aggKey(56, 7, 3);
        assertEquals(56, (int) (key >> 16));
        assertEquals(7 | (3 << 8), (int) (key & 0xFFFF));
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
        } finally {
            SectionQuadCensus.clearSection(14, 3, 12);
        }
        assertTrue(SectionQuadCensus.summary().contains("shape=[absent]"),
                SectionQuadCensus.summary());
    }
}
