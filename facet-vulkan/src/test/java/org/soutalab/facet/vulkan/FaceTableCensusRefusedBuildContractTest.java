package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract: a refused {@code noteBuild} moves no census state. The watched
 * list is copied before any field is assigned, so a null list or a null
 * element refuses with the previous build's reading still whole - the
 * summary must never pair a new generation/atlas/sprite count with the
 * previous build's watched, missing-sprite, and cell-(0,0) rows.
 */
class FaceTableCensusRefusedBuildContractTest {

    private static FaceTableCensus.WatchedFace face() {
        int[] textures = {10, 11, 12, 13, 14, 15};
        int[] cells = new int[6];
        return new FaceTableCensus.WatchedFace("minecraft:concrete:0", 42, textures, cells);
    }

    private static void noteGoodBuild(FaceTableCensus.WatchedFace face) {
        FaceTableCensus.noteBuild(7101, 1024, 512, 33,
                List.of(face),
                "minecraft:missingno", 7, 0,
                "minecraft:blocks/stone", 8, 2);
    }

    @Test
    void nullWatchedListRefusesAndLeavesPreviousReadingWhole() {
        FaceTableCensus.WatchedFace face = face();
        noteGoodBuild(face);
        String before = FaceTableCensus.summary();

        assertThrows(NullPointerException.class, () -> FaceTableCensus.noteBuild(
                7102, 2048, 2048, 99, null,
                "mod:other-missing", 1, 0, "mod:other-cell00", 2, 5));

        assertEquals(7101, FaceTableCensus.generation());
        assertEquals(before, FaceTableCensus.summary());
        assertEquals(1, FaceTableCensus.watched().size());
        assertSame(face, FaceTableCensus.watched().get(0));
    }

    @Test
    void nullWatchedElementRefusesAndLeavesPreviousReadingWhole() {
        FaceTableCensus.WatchedFace face = face();
        noteGoodBuild(face);
        String before = FaceTableCensus.summary();

        assertThrows(NullPointerException.class, () -> FaceTableCensus.noteBuild(
                7103, 2048, 2048, 99, Arrays.asList(face(), null),
                "mod:other-missing", 1, 0, "mod:other-cell00", 2, 5));

        assertEquals(7101, FaceTableCensus.generation());
        assertEquals(before, FaceTableCensus.summary());
        assertEquals(1, FaceTableCensus.watched().size());
        assertSame(face, FaceTableCensus.watched().get(0));
    }

    @Test
    void validBuildAfterRefusalStillReplacesWholesale() {
        noteGoodBuild(face());
        assertThrows(NullPointerException.class, () -> FaceTableCensus.noteBuild(
                7104, 2048, 2048, 99, null, null, -1, 0, null, -1, 0));

        FaceTableCensus.noteBuild(7105, 256, 256, 4,
                List.of(new FaceTableCensus.WatchedFace("mod:gone:0", -1, null, null)),
                null, -1, 0, null, -1, 0);

        assertEquals(7105, FaceTableCensus.generation());
        String summary = FaceTableCensus.summary();
        assertTrue(summary.contains("gen=7105 atlas=256x256 sprites=4"), summary);
        assertTrue(summary.contains("mod:gone:0 unresolved"), summary);
    }
}
