package org.soutalab.facet.core;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.HashMap;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.frame.MapAtlas;
import org.soutalab.facet.core.frame.MapAtlasWiring;

/**
 * Contract tests for the primitive registration tables in
 * {@link MapAtlasWiring} (#1822 seat 93): the texture-to-map answer, the
 * stale-association release on re-registration, and unregistration must
 * match the boxed maps they replaced for every {@code int} id - including
 * -1, which is also the absent answer - across growth, churn and clear.
 */
class MapAtlasWiringPrimitiveTablesContractTest {

    @Test
    void growthKeepsEveryRegistrationAnswerable() {
        MapAtlasWiring wiring = new MapAtlasWiring(new MapAtlas(2));
        // Far past the starting table size and several doublings, with ids
        // outside the Integer cache on both sides.
        for (int i = 0; i < 1000; i++) {
            wiring.registerMapTexture(10_000 + i, 20_000 + i);
        }
        for (int i = 0; i < 1000; i++) {
            assertEquals(20_000 + i, wiring.mapOfTexture(10_000 + i));
        }
        assertEquals(-1, wiring.mapOfTexture(9_999));
        assertEquals(-1, wiring.mapOfTexture(11_000));
        // Removing every other registration leaves the rest reachable:
        // backward-shift deletion must not strand probe-cluster neighbours.
        for (int i = 0; i < 1000; i += 2) {
            wiring.unregisterMap(20_000 + i);
        }
        for (int i = 0; i < 1000; i++) {
            assertEquals(i % 2 == 0 ? -1 : 20_000 + i,
                    wiring.mapOfTexture(10_000 + i), "texture " + (10_000 + i));
        }
    }

    @Test
    void extremeAndNegativeIdsKeepTheirMeaning() {
        MapAtlasWiring wiring = new MapAtlasWiring(new MapAtlas(2));
        int[] textures = {Integer.MIN_VALUE, -1000, -1, 0, 1, 127, 128, Integer.MAX_VALUE};
        int[] maps = {Integer.MAX_VALUE, 128, 127, 1, 0, -1, -1000, Integer.MIN_VALUE};
        for (int i = 0; i < textures.length; i++) {
            wiring.registerMapTexture(textures[i], maps[i]);
        }
        for (int i = 0; i < textures.length; i++) {
            assertEquals(maps[i], wiring.mapOfTexture(textures[i]),
                    "texture " + textures[i]);
        }
        // A registered map id of -1 reads back as -1, the absent answer, but
        // the registration itself is real: re-registering its texture to
        // another map drops the -1 association, so unregistering -1 after
        // that must not tear down the new registration.
        wiring.registerMapTexture(77, -1);
        assertEquals(-1, wiring.mapOfTexture(77));
        wiring.registerMapTexture(77, 5);
        wiring.unregisterMap(-1);
        assertEquals(5, wiring.mapOfTexture(77));
        // And unregistering the -1 map while it is registered does drop it.
        wiring.registerMapTexture(78, -1);
        wiring.unregisterMap(-1);
        wiring.registerMapTexture(78, 6);
        assertEquals(6, wiring.mapOfTexture(78));
    }

    @Test
    void reregistrationReleasesOnlyTheStaleSide() {
        MapAtlasWiring wiring = new MapAtlasWiring(new MapAtlas(2));
        wiring.registerMapTexture(1000, 2000);
        // Same texture, new map: the old map's inverse entry is gone, so
        // unregistering it cannot remove the live registration.
        wiring.registerMapTexture(1000, 2001);
        wiring.unregisterMap(2000);
        assertEquals(2001, wiring.mapOfTexture(1000));
        // Same map, new texture: the old texture no longer presents it.
        wiring.registerMapTexture(1001, 2001);
        assertEquals(-1, wiring.mapOfTexture(1000));
        assertEquals(2001, wiring.mapOfTexture(1001));
        // Identical re-registration is a no-op, not a release.
        wiring.registerMapTexture(1001, 2001);
        assertEquals(2001, wiring.mapOfTexture(1001));
        // Unregistering an unknown map changes nothing.
        wiring.unregisterMap(9999);
        assertEquals(2001, wiring.mapOfTexture(1001));
    }

    @Test
    void clearDropsEveryRegistrationAndTheTablesRefill() {
        MapAtlasWiring wiring = new MapAtlasWiring(new MapAtlas(2));
        for (int i = 0; i < 200; i++) {
            wiring.registerMapTexture(5000 + i, 6000 + i);
        }
        wiring.clear();
        for (int i = 0; i < 200; i++) {
            assertEquals(-1, wiring.mapOfTexture(5000 + i));
        }
        // Refill past the pre-clear size: no stale cell may resurface.
        for (int i = 0; i < 300; i++) {
            wiring.registerMapTexture(5000 + i, 7000 + i);
        }
        for (int i = 0; i < 300; i++) {
            assertEquals(7000 + i, wiring.mapOfTexture(5000 + i));
        }
    }

    @Test
    void churnMatchesTheBoxedMapModel() {
        MapAtlasWiring wiring = new MapAtlasWiring(new MapAtlas(2));
        Map<Integer, Integer> byTexture = new HashMap<>();
        Map<Integer, Integer> byMap = new HashMap<>();
        int[] pool = {-1, 0, 1, 42, 127, 128, 1000, 1001, 2000, -1000,
                Integer.MIN_VALUE, Integer.MAX_VALUE};
        Random random = new Random(0x1822_0093L);
        for (int step = 0; step < 4000; step++) {
            int texture = pool[random.nextInt(pool.length)];
            int map = pool[random.nextInt(pool.length)];
            if (random.nextInt(3) == 0) {
                wiring.unregisterMap(map);
                Integer oldTexture = byMap.remove(map);
                if (oldTexture != null) {
                    byTexture.remove(oldTexture);
                }
            } else {
                wiring.registerMapTexture(texture, map);
                Integer oldMap = byTexture.get(texture);
                if (oldMap != null && oldMap != map) {
                    byMap.remove(oldMap);
                }
                Integer oldTexture = byMap.get(map);
                if (oldTexture != null && oldTexture != texture) {
                    byTexture.remove(oldTexture);
                }
                byTexture.put(texture, map);
                byMap.put(map, texture);
            }
            for (int probe : pool) {
                assertEquals(byTexture.getOrDefault(probe, -1),
                        wiring.mapOfTexture(probe),
                        "step " + step + " texture " + probe);
            }
        }
    }
}
