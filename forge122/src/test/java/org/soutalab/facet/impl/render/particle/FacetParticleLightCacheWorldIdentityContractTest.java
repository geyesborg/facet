package org.soutalab.facet.impl.render.particle;

import net.minecraft.client.multiplayer.WorldClient;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.TestInstances;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Contract for the particle light cache's world/dimension scoping: entries belong to the
 * world identity and dimension that stored them, so particles queried on a world or dimension
 * switch before {@link FacetParticleLightCache#advanceTick()} never read the previous world's
 * light. The tests drive the same production overloads the particle render path uses.
 */
class FacetParticleLightCacheWorldIdentityContractTest {

    @Test
    void worldSwitchBeforeTickBoundaryDoesNotServeOldLight() throws Exception {
        FacetParticleLightCache cache = new FacetParticleLightCache(64);
        WorldClient oldWorld = TestInstances.allocate(WorldClient.class);
        WorldClient newWorld = TestInstances.allocate(WorldClient.class);

        cache.store(oldWorld, 10, 64, -4, 0x00F000A0);
        assertEquals(0x00F000A0, cache.lookup(oldWorld, 10, 64, -4));

        assertEquals(FacetParticleLightCache.MISS, cache.lookup(newWorld, 10, 64, -4),
                "a same-coordinate particle in the new world must miss before the tick boundary");
        cache.store(newWorld, 10, 64, -4, 0x00A000F0);
        assertEquals(0x00A000F0, cache.lookup(newWorld, 10, 64, -4),
                "the new world's own value is served after its store");
        assertEquals(FacetParticleLightCache.MISS, cache.lookup(oldWorld, 10, 64, -4),
                "switching back must miss too, never hit the other world's value");
    }

    @Test
    void sameWorldOtherDimensionDoesNotServeOldLight() {
        FacetParticleLightCache cache = new FacetParticleLightCache(64);
        Object world = new Object();

        cache.storeForWorld(world, 0, 2, 70, 3, 0x00F00000);
        assertEquals(0x00F00000, cache.lookupForWorld(world, 0, 2, 70, 3));

        assertEquals(FacetParticleLightCache.MISS, cache.lookupForWorld(world, 1, 2, 70, 3),
                "the same block coordinates in another dimension must not reuse overworld light");
        cache.storeForWorld(world, 1, 2, 70, 3, 0x00A00000);
        assertEquals(0x00A00000, cache.lookupForWorld(world, 1, 2, 70, 3));
        assertEquals(FacetParticleLightCache.MISS, cache.lookupForWorld(world, 0, 2, 70, 3),
                "the old dimension's value must not come back after the new dimension stored");
    }

    @Test
    void worldSwitchFreesCapacityForTheNewWorldWithoutWaitingForClear() throws Exception {
        FacetParticleLightCache cache = new FacetParticleLightCache(1);
        WorldClient oldWorld = TestInstances.allocate(WorldClient.class);
        WorldClient newWorld = TestInstances.allocate(WorldClient.class);

        cache.store(oldWorld, 1, 64, 1, 11);
        cache.store(newWorld, 1, 64, 1, 22);

        assertEquals(22, cache.lookup(newWorld, 1, 64, 1),
                "the retired world's entry must not consume the new world's capacity");
        assertEquals(1, cache.size());
        assertEquals(0, cache.capped(), "the new world's first store is not a capped store");
    }

    @Test
    void clearDropsEntriesAndReleasesWorldBindings() throws Exception {
        FacetParticleLightCache cache = new FacetParticleLightCache(64);
        WorldClient world = TestInstances.allocate(WorldClient.class);

        cache.store(world, 1, 2, 3, 7);
        assertEquals(7, cache.lookup(world, 1, 2, 3));
        cache.clear();

        assertEquals(0, cache.size());
        assertEquals(FacetParticleLightCache.MISS, cache.lookup(world, 1, 2, 3),
                "clear is the world-boundary unload path: no entries survive");
    }
}
