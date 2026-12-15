package org.soutalab.facet.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.frame.MapAtlas;
import org.soutalab.facet.core.frame.MapAtlasUploadScheduler;
import org.soutalab.facet.core.frame.MapAtlasWiring;

/**
 * Contract tests for the map atlas re-upload scheduler (issue #429,
 * q-facet-v040-1505): one coalesced plan per frame, pixel payloads copied
 * out of the atlas buffer, and no dropped or duplicated tile updates.
 */
class MapAtlasUploadSchedulerContractTest {

    private static int[] tile(int argb) {
        int[] pixels = new int[MapAtlas.TILE_PIXELS * MapAtlas.TILE_PIXELS];
        java.util.Arrays.fill(pixels, argb);
        return pixels;
    }

    private static MapAtlasWiring wiringWithMap() {
        MapAtlasWiring wiring = new MapAtlasWiring(new MapAtlas(2));
        wiring.registerMapTexture(77, 5);
        return wiring;
    }

    @Test
    void repeatedAnnouncementsCoalesceIntoOneUploadAtTheNewestVersion() {
        MapAtlasWiring wiring = wiringWithMap();
        wiring.onMapPixels(77, tile(1), 128, 128);
        wiring.onMapPixels(77, tile(2), 128, 128);
        MapAtlasUploadScheduler scheduler = new MapAtlasUploadScheduler(wiring);
        List<MapAtlasUploadScheduler.TileUpload> plan = scheduler.onMapRender(1);
        assertEquals(1, plan.size());
        assertEquals(0, plan.get(0).slot());
        // The payload is the newest tile, copied out of the atlas buffer.
        assertEquals(2, plan.get(0).pixels()[0]);
        assertEquals(2, plan.get(0).pixels()[plan.get(0).pixels().length - 1]);
    }

    @Test
    void sameFrameCallsReturnTheSamePlanWithoutRedraining() {
        MapAtlasWiring wiring = wiringWithMap();
        wiring.onMapPixels(77, tile(1), 128, 128);
        MapAtlasUploadScheduler scheduler = new MapAtlasUploadScheduler(wiring);
        List<MapAtlasUploadScheduler.TileUpload> first = scheduler.onMapRender(7);
        assertEquals(1, first.size());
        // A second map draw in the same frame sees the same plan, not an
        // empty re-drain and not a duplicate upload.
        assertEquals(first, scheduler.onMapRender(7));
        // Nothing new arrived: the next frame has no work.
        assertTrue(scheduler.onMapRender(8).isEmpty());
    }

    @Test
    void tileDirtiedAfterTheDrainIsScheduledForTheNextFrame() {
        MapAtlasWiring wiring = wiringWithMap();
        wiring.onMapPixels(77, tile(1), 128, 128);
        MapAtlasUploadScheduler scheduler = new MapAtlasUploadScheduler(wiring);
        int firstVersion = scheduler.onMapRender(1).get(0).version();
        wiring.onMapPixels(77, tile(3), 128, 128);
        List<MapAtlasUploadScheduler.TileUpload> next = scheduler.onMapRender(2);
        assertEquals(1, next.size());
        assertTrue(next.get(0).version() > firstVersion);
        assertEquals(3, next.get(0).pixels()[0]);
    }

    @Test
    void payloadIsACopyNotAViewOfTheAtlasBuffer() {
        MapAtlasWiring wiring = wiringWithMap();
        wiring.onMapPixels(77, tile(9), 128, 128);
        MapAtlasUploadScheduler scheduler = new MapAtlasUploadScheduler(wiring);
        List<MapAtlasUploadScheduler.TileUpload> plan = scheduler.onMapRender(1);
        wiring.onMapPixels(77, tile(4), 128, 128);
        // Rewriting the atlas buffer must not mutate an already-issued plan.
        assertEquals(9, plan.get(0).pixels()[0]);
    }

    @Test
    void wiringExposesItsSchedulerAndSlotLookup() {
        MapAtlasWiring wiring = wiringWithMap();
        assertEquals(-1, wiring.slotForTexture(77));
        wiring.onMapPixels(77, tile(1), 128, 128);
        assertEquals(0, wiring.slotForTexture(77));
        assertEquals(-1, wiring.slotForTexture(1234));
        assertEquals(wiring.scheduler(), wiring.scheduler());
    }
}
