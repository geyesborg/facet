package org.soutalab.facet.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.frame.MapAtlas;

/** Contract tests for the map atlas aggregation seat (issue #429, q-facet-v040-1505). */
class MapAtlasContractTest {

    @Test
    void acquireHandsOutLowestSlotsAndIsStablePerMap() {
        MapAtlas atlas = new MapAtlas(2);
        assertEquals(0, atlas.acquire(10));
        assertEquals(1, atlas.acquire(11));
        assertEquals(0, atlas.acquire(10));
        assertEquals(2, atlas.liveCount());
        assertEquals(0, atlas.slotOf(10));
        assertEquals(-1, atlas.slotOf(99));
    }

    @Test
    void fullAtlasRefusesWithoutEvictingLiveMaps() {
        MapAtlas atlas = new MapAtlas(2);
        for (int id = 0; id < 4; id++) {
            assertEquals(id, atlas.acquire(id));
        }
        assertEquals(-1, atlas.acquire(4));
        assertEquals(0, atlas.slotOf(0));
        assertEquals(3, atlas.slotOf(3));
    }

    @Test
    void releasedSlotIsTheNextReused() {
        MapAtlas atlas = new MapAtlas(2);
        atlas.acquire(10);
        atlas.acquire(11);
        atlas.acquire(12);
        atlas.release(11);
        assertEquals(-1, atlas.slotOf(11));
        assertEquals(1, atlas.acquire(13));
    }

    @Test
    void slotGeometryAndUvStayInsideTheTile() {
        MapAtlas atlas = new MapAtlas(16);
        int slot = atlas.acquire(7);
        assertEquals(0, atlas.slotPixelX(slot));
        assertEquals(0, atlas.slotPixelY(slot));
        int secondRow = atlas.acquire(8);
        // Fill the rest of the first row: slots 2..15 go to maps 100..113, slot 16 wraps.
        for (int id = 100; id < 114; id++) {
            atlas.acquire(id);
        }
        int wrapped = atlas.acquire(200);
        assertEquals(16, wrapped);
        assertEquals(0, atlas.slotPixelX(wrapped));
        assertEquals(MapAtlas.TILE_PIXELS, atlas.slotPixelY(wrapped));
        float[] uv = atlas.slotUv(secondRow);
        assertTrue(uv[0] > 0.0f && uv[2] < 1.0f && uv[0] < uv[2]);
        assertTrue(uv[1] >= 0.0f && uv[1] < uv[3] && uv[3] <= 1.0f);
        assertEquals(2048, atlas.atlasPixels());
    }

    @Test
    void dirtyAndVersionTrackUploads() {
        MapAtlas atlas = new MapAtlas(2);
        int slot = atlas.acquire(5);
        assertTrue(atlas.isDirty(slot));
        int v0 = atlas.version(slot);
        atlas.clearDirty(slot);
        assertFalse(atlas.isDirty(slot));
        atlas.markDirty(5);
        assertTrue(atlas.isDirty(slot));
        assertEquals(v0 + 1, atlas.version(slot));
        atlas.markDirty(12345);
        assertEquals(v0 + 1, atlas.version(slot));
    }

    @Test
    void clearFreesEverySlot() {
        MapAtlas atlas = new MapAtlas(2);
        atlas.acquire(1);
        atlas.acquire(2);
        atlas.clear();
        assertEquals(0, atlas.liveCount());
        assertEquals(0, atlas.acquire(3));
    }
}
