package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract of the R-125 face-table census (instrument 1): a noted build renders exactly
 * the readings the discrimination procedure compares - generation, atlas size, the
 * watched states' per-direction (texture, cell), the missing sprite's cell and the
 * sprite at cell (0, 0) - and a later build replaces the reading wholesale.
 */
class FaceTableCensusTest {

    private static FaceTableCensus.WatchedFace face(String label, int stateId, int texture, int cell) {
        int[] textures = new int[6];
        int[] cells = new int[6];
        java.util.Arrays.fill(textures, texture);
        java.util.Arrays.fill(cells, cell);
        return new FaceTableCensus.WatchedFace(label, stateId, textures, cells);
    }

    @Test
    void notedBuildRendersGenerationAtlasWatchedMissingAndCell00() {
        // Cell (7,3) packed = 7 | 3<<8; the missing sprite at cell (0,0).
        FaceTableCensus.noteBuild(3, 1024, 1024, 512,
                List.of(face("minecraft:concrete:0", 1234, 56, org.soutalab.facet.core.geometry.PackedAxisQuad.packCell(7, 3))),
                "minecraft:missingno", 437, 0,
                "minecraft:blocks/stone", 12, 1);
        String summary = FaceTableCensus.summary();
        assertTrue(summary.startsWith("faceTable=[gen=3 atlas=1024x1024 sprites=512"), summary);
        assertTrue(summary.contains("minecraft:concrete:0 state=1234"), summary);
        assertTrue(summary.contains("south:tex=56/cell=(7,3)"), summary);
        assertTrue(summary.contains("missing=[name=minecraft:missingno index=437 cell=(0,0)]"), summary);
        assertTrue(summary.contains("cell00=[name=minecraft:blocks/stone index=12 sharers=1]"), summary);
        assertEquals(3, FaceTableCensus.generation());
    }

    @Test
    void unresolvedWatchSpecIsReportedNotDropped() {
        FaceTableCensus.noteBuild(4, 512, 512, 10,
                List.of(new FaceTableCensus.WatchedFace("mod:gone:0", -1, null, null)),
                null, -1, 0, null, -1, 0);
        String summary = FaceTableCensus.summary();
        assertTrue(summary.contains("mod:gone:0 unresolved"), summary);
        assertTrue(summary.contains("missing=[name=none index=-1"), summary);
        assertTrue(summary.contains("cell00=[name=none index=-1 sharers=0]"), summary);
    }

    @Test
    void laterBuildReplacesTheReadingWholesale() {
        FaceTableCensus.noteBuild(5, 1024, 1024, 1,
                List.of(face("minecraft:concrete:0", 1, 1, 0)), "m", 1, 0, "s", 2, 1);
        FaceTableCensus.noteBuild(6, 2048, 2048, 2,
                List.of(face("minecraft:concrete:0", 2, 2, 1)), "m", 1, 0, "s", 2, 1);
        String summary = FaceTableCensus.summary();
        assertTrue(summary.contains("gen=6 atlas=2048x2048"), summary);
        assertTrue(!summary.contains("gen=5"), summary);
    }

    @Test
    void watchSpecsParseThePropertyAndDefaultToConcrete() {
        String before = System.getProperty("facet.debug.faceTableWatch");
        try {
            System.setProperty("facet.debug.faceTableWatch", "a:b:1; c:d:2 ;");
            org.junit.jupiter.api.Assertions.assertArrayEquals(
                    new String[]{"a:b:1", "c:d:2"}, FaceTableCensus.watchSpecs());
            System.clearProperty("facet.debug.faceTableWatch");
            org.junit.jupiter.api.Assertions.assertArrayEquals(
                    new String[]{"minecraft:concrete:0"}, FaceTableCensus.watchSpecs());
        } finally {
            if (before == null) {
                System.clearProperty("facet.debug.faceTableWatch");
            } else {
                System.setProperty("facet.debug.faceTableWatch", before);
            }
        }
    }
}
