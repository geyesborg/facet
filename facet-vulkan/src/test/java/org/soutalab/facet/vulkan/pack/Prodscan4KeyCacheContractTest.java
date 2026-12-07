package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.frame.CameraPose;
import org.soutalab.facet.core.frame.FrustumPlanes;
import org.soutalab.facet.core.shader.TerrainPassKind;
import org.soutalab.facet.vulkan.terrain.lane1.TerrainWorld;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * prodscan4: the baked terrain-key tables must return exactly the strings
 * the old per-call concatenation built, as identity-stable instances, and
 * the callback form of the block-entity gather must visit exactly the
 * entries the list form returns.
 */
class Prodscan4KeyCacheContractTest {

    @Test
    void terrainKeysMatchConcatenatedFormAndAreStable() {
        for (TerrainPassKind kind : TerrainPassKind.values()) {
            assertEquals("terrain:" + kind.name(), PackFrameExecutor.terrainKey(kind));
            assertEquals("terrain:" + kind.name() + ":general",
                    PackFrameExecutor.terrainGeneralKey(kind));
            assertSame(PackFrameExecutor.terrainKey(kind), PackFrameExecutor.terrainKey(kind));
            assertSame(PackFrameExecutor.terrainGeneralKey(kind),
                    PackFrameExecutor.terrainGeneralKey(kind));
        }
    }

    @Test
    void blockEntityCallbackVisitsSameEntriesAsListForm() {
        TerrainWorld world = new TerrainWorld(null);
        world.putBlockEntity(1, 64, 1, 7);
        world.putBlockEntity(2, 64, 2, 8);
        world.putBlockEntity(3, 65, 3, 9);
        CameraPose origin = new CameraPose(0.0, 64.0, 0.0, 0.0f, 0.0f);
        List<TerrainWorld.BlockEntityEntry> listed =
                world.blockEntitiesIn(FrustumPlanes.permissive(), origin);
        List<TerrainWorld.BlockEntityEntry> visited = new ArrayList<>();
        world.forEachBlockEntityIn(FrustumPlanes.permissive(), origin, visited::add);
        assertEquals(3, listed.size());
        assertEquals(listed, visited);
    }
}
