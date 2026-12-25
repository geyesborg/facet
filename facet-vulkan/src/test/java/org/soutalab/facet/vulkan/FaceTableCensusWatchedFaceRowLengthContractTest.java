package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract: a watched face's per-direction rows hold exactly the six
 * TerrainDirs directions {@code summary()} labels. A short row must refuse
 * at construction instead of crashing the summary, a long row must refuse
 * instead of silently dropping directions, and null/null stays the
 * unresolved shape.
 */
class FaceTableCensusWatchedFaceRowLengthContractTest {

    @Test
    void shortTexturesRowRefusesAtConstruction() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> new FaceTableCensus.WatchedFace("minecraft:stone:0", 7, new int[5], new int[6]));
        assertTrue(e.getMessage().contains("textures"), e.getMessage());
        assertTrue(e.getMessage().contains("5"), e.getMessage());
    }

    @Test
    void longCellsRowRefusesAtConstruction() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> new FaceTableCensus.WatchedFace("minecraft:stone:0", 7, new int[6], new int[7]));
        assertTrue(e.getMessage().contains("cells"), e.getMessage());
        assertTrue(e.getMessage().contains("7"), e.getMessage());
    }

    @Test
    void sixEntryRowsRenderEveryDirection() {
        int[] textures = {10, 11, 12, 13, 14, 15};
        int[] cells = new int[6];
        FaceTableCensus.noteBuild(9, 1024, 1024, 3,
                List.of(new FaceTableCensus.WatchedFace("minecraft:stone:0", 7, textures, cells)),
                null, -1, 0, null, -1, 0);
        String summary = FaceTableCensus.summary();
        assertTrue(summary.contains("down:tex=10"), summary);
        assertTrue(summary.contains("east:tex=15"), summary);
    }

    @Test
    void nullRowsStayTheUnresolvedShape() {
        FaceTableCensus.noteBuild(10, 512, 512, 1,
                List.of(new FaceTableCensus.WatchedFace("mod:gone:0", -1, null, null)),
                null, -1, 0, null, -1, 0);
        assertTrue(FaceTableCensus.summary().contains("mod:gone:0 unresolved"),
                FaceTableCensus.summary());
    }
}
