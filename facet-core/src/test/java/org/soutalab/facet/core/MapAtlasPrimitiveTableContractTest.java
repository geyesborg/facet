package org.soutalab.facet.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.frame.MapAtlas;

/**
 * Contract tests for the primitive map-id table behind {@link MapAtlas} (#1822
 * seat 92): {@code slotOf} answers per map quad on the draw path, so the table
 * must not box the map id, and its backward-shift deletion must keep every
 * surviving entry reachable under churn.
 */
class MapAtlasPrimitiveTableContractTest {

    @Test
    void slotTableIsPrimitiveNotBoxed() {
        for (Field field : MapAtlas.class.getDeclaredFields()) {
            if (Map.class.isAssignableFrom(field.getType())) {
                fail("MapAtlas still holds a boxed map field: " + field.getName());
            }
        }
    }

    @Test
    void extremeAndNegativeMapIdsOwnSlotsLikeAnyOther() {
        MapAtlas atlas = new MapAtlas(2);
        int[] ids = {Integer.MIN_VALUE, -1, 0, Integer.MAX_VALUE};
        for (int i = 0; i < ids.length; i++) {
            assertEquals(i, atlas.acquire(ids[i]));
        }
        assertEquals(4, atlas.liveCount());
        for (int i = 0; i < ids.length; i++) {
            assertEquals(i, atlas.slotOf(ids[i]));
            assertEquals(i, atlas.acquire(ids[i]));
        }
        atlas.release(-1);
        assertEquals(-1, atlas.slotOf(-1));
        assertEquals(3, atlas.liveCount());
        assertEquals(1, atlas.acquire(123456));
        assertEquals(0, atlas.slotOf(Integer.MIN_VALUE));
        assertEquals(3, atlas.slotOf(Integer.MAX_VALUE));
    }

    @Test
    void churnMatchesABoxedMirrorExactly() {
        // Deterministic churn against a HashMap mirror: acquire/release/slotOf
        // must agree on every step, including full-atlas refusals, releases of
        // maps that own nothing, and slot reuse after cluster deletions.
        MapAtlas atlas = new MapAtlas(4);
        Map<Integer, Integer> mirror = new HashMap<>();
        int[] pool = new int[64];
        for (int i = 0; i < pool.length; i++) {
            pool[i] = i * 37 - 1000;
        }
        pool[0] = Integer.MIN_VALUE;
        pool[1] = Integer.MAX_VALUE;
        pool[2] = -1;
        Random random = new Random(0x1822L);
        for (int step = 0; step < 20000; step++) {
            int mapId = pool[random.nextInt(pool.length)];
            switch (random.nextInt(3)) {
                case 0 -> {
                    int slot = atlas.acquire(mapId);
                    Integer owned = mirror.get(mapId);
                    if (owned != null) {
                        assertEquals(owned.intValue(), slot, "step " + step);
                    } else if (mirror.size() == atlas.capacity()) {
                        assertEquals(-1, slot, "step " + step);
                    } else {
                        assertTrue(slot >= 0 && slot < atlas.capacity(), "step " + step);
                        assertTrue(!mirror.containsValue(slot), "slot reused live at step " + step);
                        mirror.put(mapId, slot);
                    }
                }
                case 1 -> {
                    atlas.release(mapId);
                    mirror.remove(mapId);
                }
                default -> assertEquals(mirror.getOrDefault(mapId, -1).intValue(),
                        atlas.slotOf(mapId), "step " + step);
            }
            assertEquals(mirror.size(), atlas.liveCount(), "step " + step);
        }
        for (Map.Entry<Integer, Integer> entry : mirror.entrySet()) {
            assertEquals(entry.getValue().intValue(), atlas.slotOf(entry.getKey()));
        }
        atlas.clear();
        assertEquals(0, atlas.liveCount());
        for (int mapId : pool) {
            assertEquals(-1, atlas.slotOf(mapId));
        }
        assertEquals(0, atlas.acquire(pool[3]));
    }

    @Test
    void releasingAClusterHeadKeepsTheRestReachable() {
        // Fill a small atlas so probe clusters form, then release in acquire
        // order: every survivor must still answer its own slot.
        MapAtlas atlas = new MapAtlas(4);
        int[] ids = new int[atlas.capacity()];
        for (int i = 0; i < ids.length; i++) {
            ids[i] = 5000 + i * 131;
            assertEquals(i, atlas.acquire(ids[i]));
        }
        for (int i = 0; i < ids.length; i++) {
            atlas.release(ids[i]);
            assertEquals(-1, atlas.slotOf(ids[i]));
            for (int j = i + 1; j < ids.length; j++) {
                assertEquals(j, atlas.slotOf(ids[j]));
            }
        }
        assertEquals(0, atlas.liveCount());
    }
}
