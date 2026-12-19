package org.soutalab.facet.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.frame.MapAtlas;
import org.soutalab.facet.core.frame.MapAtlasWiring;

/**
 * Contract tests for the map atlas renderer wiring (issue #429,
 * q-facet-v040-1931): identity registration, tile copy into the atlas
 * buffer, the dirty upload plan, UV remap, and the vanilla fallback for
 * every seat that must not be aggregated.
 */
class MapAtlasWiringContractTest {

    private static int[] tile(int argb) {
        int[] pixels = new int[MapAtlas.TILE_PIXELS * MapAtlas.TILE_PIXELS];
        java.util.Arrays.fill(pixels, argb);
        return pixels;
    }

    @Test
    void registeredMapPixelsLandInItsSlotTile() {
        MapAtlasWiring wiring = new MapAtlasWiring(new MapAtlas(2));
        wiring.registerMapTexture(77, 5);
        int slot = wiring.onMapPixels(77, tile(0xFF112233), 128, 128);
        assertEquals(0, slot);
        int[] atlas = wiring.atlasPixels();
        int stride = wiring.atlas().atlasPixels();
        assertEquals(0xFF112233, atlas[0]);
        assertEquals(0xFF112233, atlas[127 * stride + 127]);
        // The neighbouring tile stays untouched.
        assertEquals(0, atlas[128]);
    }

    @Test
    void unregisteredAndNonTileAnnouncementsFallBack() {
        MapAtlasWiring wiring = new MapAtlasWiring(new MapAtlas(2));
        assertEquals(-1, wiring.onMapPixels(99, tile(1), 128, 128));
        wiring.registerMapTexture(77, 5);
        // The light map is 16x16: never a map tile, even if registered.
        assertEquals(-1, wiring.onMapPixels(77, new int[16 * 16], 16, 16));
        assertEquals(-1, wiring.atlas().slotOf(5));
        assertTrue(wiring.drainUploads().isEmpty());
    }

    @Test
    void fullAtlasFallsBackWithoutMovingLiveSlots() {
        MapAtlasWiring wiring = new MapAtlasWiring(new MapAtlas(1));
        wiring.registerMapTexture(1, 10);
        wiring.registerMapTexture(2, 11);
        assertEquals(0, wiring.onMapPixels(1, tile(7), 128, 128));
        assertEquals(-1, wiring.onMapPixels(2, tile(8), 128, 128));
        assertEquals(0, wiring.atlas().slotOf(10));
        assertEquals(-1, wiring.atlas().slotOf(11));
    }

    @Test
    void uploadPlanDrainsDirtyTilesOnceWithMonotonicVersions() {
        MapAtlasWiring wiring = new MapAtlasWiring(new MapAtlas(2));
        wiring.registerMapTexture(77, 5);
        wiring.onMapPixels(77, tile(1), 128, 128);
        List<MapAtlasWiring.Upload> first = wiring.drainUploads();
        assertEquals(1, first.size());
        assertEquals(0, first.get(0).slot());
        assertTrue(wiring.drainUploads().isEmpty());
        wiring.onMapPixels(77, tile(2), 128, 128);
        List<MapAtlasWiring.Upload> second = wiring.drainUploads();
        assertEquals(1, second.size());
        assertTrue(second.get(0).version() > first.get(0).version(),
                "re-upload must raise the slot version");
    }

    @Test
    void uvRemapLandsInsideTheSlotRectAndFallsBackToIdentity() {
        MapAtlasWiring wiring = new MapAtlasWiring(new MapAtlas(2));
        wiring.registerMapTexture(77, 5);
        // No slot yet: identity.
        float[] identity = wiring.remapUv(77, 0.25f, 0.75f);
        assertEquals(0.25f, identity[0]);
        assertEquals(0.75f, identity[1]);
        wiring.onMapPixels(77, tile(1), 128, 128);
        float[] rect = wiring.atlas().slotUv(0);
        float[] corner = wiring.remapUv(77, 0f, 0f);
        assertEquals(rect[0], corner[0]);
        assertEquals(rect[1], corner[1]);
        float[] far = wiring.remapUv(77, 1f, 1f);
        assertEquals(rect[2], far[0]);
        assertEquals(rect[3], far[1]);
        // Unknown texture: identity.
        float[] other = wiring.remapUv(1234, 0.5f, 0.5f);
        assertEquals(0.5f, other[0]);
    }

    @Test
    void remapUvIntoWritesTheSamePairIntoTheCallersArray() {
        MapAtlasWiring wiring = new MapAtlasWiring(new MapAtlas(2));
        wiring.registerMapTexture(77, 5);
        float[] out = new float[]{9f, 9f};
        // No slot yet: identity, written into the caller's array.
        assertSame(out, wiring.remapUvInto(77, 0.25f, 0.75f, out));
        assertEquals(0.25f, out[0]);
        assertEquals(0.75f, out[1]);
        wiring.onMapPixels(77, tile(1), 128, 128);
        // Slotted: agrees with the allocating form across the rect.
        for (float[] uv : new float[][]{{0f, 0f}, {1f, 1f}, {0.3f, 0.6f}}) {
            float[] expected = wiring.remapUv(77, uv[0], uv[1]);
            assertSame(out, wiring.remapUvInto(77, uv[0], uv[1], out));
            assertEquals(expected[0], out[0]);
            assertEquals(expected[1], out[1]);
        }
        // Unknown texture after a slotted call: identity overwrites both
        // slots, so no stale remapped values survive in the reused array.
        wiring.remapUvInto(1234, 0.5f, 0.125f, out);
        assertEquals(0.5f, out[0]);
        assertEquals(0.125f, out[1]);
    }

    @Test
    void slotUvIntoWritesTheSameRectIntoTheCallersArray() {
        MapAtlas atlas = new MapAtlas(2);
        int slot = atlas.acquire(5);
        float[] out = new float[4];
        assertSame(out, atlas.slotUvInto(slot, out));
        float[] expected = atlas.slotUv(slot);
        for (int i = 0; i < 4; i++) {
            assertEquals(expected[i], out[i]);
        }
    }

    @Test
    void reregistrationReleasesTheStaleSlot() {
        MapAtlasWiring wiring = new MapAtlasWiring(new MapAtlas(2));
        wiring.registerMapTexture(77, 5);
        wiring.onMapPixels(77, tile(1), 128, 128);
        // The same GL id now presents a different map: map 5 loses its slot.
        wiring.registerMapTexture(77, 6);
        assertEquals(-1, wiring.atlas().slotOf(5));
        assertEquals(6, wiring.mapOfTexture(77));
        wiring.unregisterMap(6);
        assertEquals(-1, wiring.mapOfTexture(77));
    }
}
