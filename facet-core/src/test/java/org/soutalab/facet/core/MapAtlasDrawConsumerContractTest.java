package org.soutalab.facet.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.frame.MapAtlas;
import org.soutalab.facet.core.frame.MapAtlasDrawConsumer;
import org.soutalab.facet.core.frame.MapAtlasUploadScheduler;
import org.soutalab.facet.core.frame.MapAtlasWiring;

/**
 * Contract tests for the draw-side consumer of the map atlas upload plan
 * (issue #429, q-facet-v040-1945): a published plan is executed exactly
 * once per tile version, an unmarked tile stays due, and a re-dirtied tile
 * is due again at its newer version.
 */
class MapAtlasDrawConsumerContractTest {

    private static int[] tile(int argb) {
        int[] pixels = new int[MapAtlas.TILE_PIXELS * MapAtlas.TILE_PIXELS];
        java.util.Arrays.fill(pixels, argb);
        return pixels;
    }

    private static MapAtlasWiring wiringWithMap() {
        MapAtlasWiring wiring = new MapAtlasWiring(new MapAtlas(2));
        wiring.registerMapTexture(77, 5);
        wiring.onMapPixels(77, tile(1), 128, 128);
        return wiring;
    }

    @Test
    void aPlanIsDueOnceAndConsumedByMarking() {
        MapAtlasWiring wiring = wiringWithMap();
        List<MapAtlasUploadScheduler.TileUpload> plan = wiring.scheduler().onMapRender(1);
        MapAtlasDrawConsumer consumer = wiring.drawConsumer();

        List<MapAtlasUploadScheduler.TileUpload> due = consumer.uploadsDue(plan);
        assertEquals(1, due.size());
        // uploadsDue is a pure query: asking again before marking gives the same tile.
        assertEquals(due, consumer.uploadsDue(plan));

        consumer.markUploaded(due.get(0));
        assertTrue(consumer.uploadsDue(plan).isEmpty());
        assertEquals(plan.get(0).version(), consumer.uploadedVersion(plan.get(0).slot()));
    }

    @Test
    void aRedirtiedTileIsDueAgainAtItsNewerVersion() {
        MapAtlasWiring wiring = wiringWithMap();
        MapAtlasDrawConsumer consumer = wiring.drawConsumer();
        List<MapAtlasUploadScheduler.TileUpload> first = wiring.scheduler().onMapRender(1);
        consumer.markUploaded(first.get(0));

        wiring.onMapPixels(77, tile(2), 128, 128);
        List<MapAtlasUploadScheduler.TileUpload> second = wiring.scheduler().onMapRender(2);
        assertEquals(1, second.size());
        assertTrue(second.get(0).version() > first.get(0).version());
        assertEquals(second, consumer.uploadsDue(second));
    }

    @Test
    void clearMakesEveryTileDueAgain() {
        MapAtlasWiring wiring = wiringWithMap();
        MapAtlasDrawConsumer consumer = wiring.drawConsumer();
        List<MapAtlasUploadScheduler.TileUpload> plan = wiring.scheduler().onMapRender(1);
        consumer.markUploaded(plan.get(0));
        assertTrue(consumer.uploadsDue(plan).isEmpty());

        consumer.clear();
        assertEquals(plan, consumer.uploadsDue(plan));
        assertEquals(0, consumer.uploadedVersion(plan.get(0).slot()));
    }
}
