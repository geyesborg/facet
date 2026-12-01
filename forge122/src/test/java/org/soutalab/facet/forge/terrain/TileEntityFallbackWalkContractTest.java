package org.soutalab.facet.forge.terrain;

import net.minecraft.tileentity.TileEntity;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.ConcurrentModificationException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The R-122 remainder: when the per-tick block-entity index does not describe the
 * loaded population, {@code FacetTerrainDriver.renderBlockEntities} falls back to a
 * full walk of the world's loaded tile entities. The walk calls arbitrary mod
 * renderers, which may load or unload tile entities while it runs - iterating the
 * live list directly throws ConcurrentModificationException in that case (the
 * single observed crash that opened the row). Bundle M moved the main path to
 * snapshot iteration; this contract pins the fallback to the same discipline:
 * the walk visits the population as of walk start, in list order, and a mutation
 * of the live list mid-walk neither throws nor changes the visited set.
 */
class TileEntityFallbackWalkContractTest {

    @Test
    void walkVisitsTheWalkStartPopulationWhileTheLiveListMutates() {
        List<TileEntity> live = population(4);
        List<TileEntity> walkStart = List.copyOf(live);
        TileEntity addedMidWalk = tileEntity();
        List<TileEntity> visited = new ArrayList<>();
        assertDoesNotThrow(() -> FacetTerrainDriver.walkLoadedTileEntities(live, te -> {
            visited.add(te);
            if (visited.size() == 2) {
                // A renderer that unloads one tile entity and loads another,
                // mid-walk: the mutation the live list must survive.
                live.remove(walkStart.get(2));
                live.add(addedMidWalk);
            }
        }));
        assertEquals(walkStart, visited,
                "the visited set is the walk-start population, in order - "
                        + "the removed entity still renders this frame, the added one waits for the next");
        assertEquals(List.of(walkStart.get(0), walkStart.get(1), walkStart.get(3), addedMidWalk),
                live, "the mutation really happened during the walk");
    }

    @Test
    void directLiveIterationThrowsUnderTheSameMutation() {
        // The pre-fix shape, pinned so the snapshot's survival above is the fix
        // and not luck: the same mutation pattern is fatal to a live walk.
        List<TileEntity> live = population(4);
        List<TileEntity> walkStart = List.copyOf(live);
        assertThrows(ConcurrentModificationException.class, () -> {
            for (TileEntity te : live) {
                if (te == walkStart.get(1)) {
                    live.remove(walkStart.get(2));
                }
            }
        });
    }

    @Test
    void walkWithoutMutationVisitsEveryElementInListOrder() {
        List<TileEntity> live = population(5);
        List<TileEntity> visited = new ArrayList<>();
        FacetTerrainDriver.walkLoadedTileEntities(live, visited::add);
        assertEquals(live, visited, "no mutation: the walk is exactly the live list, in order");
    }

    @Test
    void fallbackBranchRoutesThroughTheSnapshotWalk() throws Exception {
        String source = readMainSource(
                "org/soutalab/facet/forge/terrain/FacetTerrainDriver.java");
        assertEquals(1, countOccurrences(source,
                        "walkLoadedTileEntities(world.loadedTileEntityList"),
                "renderBlockEntities' fallback branch walks through the snapshot helper");
        assertEquals(0, countOccurrences(source,
                        "for (TileEntity te : world.loadedTileEntityList)"),
                "no direct live-list iteration remains in the driver");
    }

    private static List<TileEntity> population(int size) {
        List<TileEntity> list = new ArrayList<>();
        for (int i = 0; i < size; i++) {
            list.add(tileEntity());
        }
        return list;
    }

    private static TileEntity tileEntity() {
        return new TileEntity() {
        };
    }

    private static String readMainSource(String relative) throws Exception {
        Path moduleRelative = Path.of("src/main/java", relative);
        if (Files.exists(moduleRelative)) {
            return Files.readString(moduleRelative);
        }
        return Files.readString(Path.of("forge122/src/main/java", relative));
    }

    private static int countOccurrences(String text, String needle) {
        int count = 0;
        for (int at = text.indexOf(needle); at >= 0; at = text.indexOf(needle, at + 1)) {
            count++;
        }
        return count;
    }
}
