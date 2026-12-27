package org.soutalab.facet.forge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.frame.MapAtlas;
import org.soutalab.facet.core.frame.MapAtlasDrawConsumer;
import org.soutalab.facet.core.frame.MapAtlasUploadScheduler;
import org.soutalab.facet.core.frame.MapAtlasWiring;

/**
 * Resource reload resets for the map atlas (issue #6655): a reload deletes
 * and re-creates every map's dynamic texture, so the wiring's identity tables,
 * slots, scheduler, draw consumer, atlas pixel buffer and the seat's GL atlas
 * texture must all be dropped at the end of the reload.
 *
 * <p>STRUCTURAL PIN (explicit, per AGENTS.md): the reload hook itself runs
 * inside {@code Minecraft.refreshResources} and needs a live game, so the
 * wiring shape is pinned from source below: the RETURN handler must call the
 * seat facade, and the facade must clear the wiring and reset the atlas
 * texture. The facade itself is executed device-free (no atlas texture exists
 * in these tests, so {@link MapAtlasDrawSeat#reset()} performs no GL call).
 */
class MapAtlasReloadResetContractTest {

    private static final int TILE = MapAtlas.TILE_PIXELS * MapAtlas.TILE_PIXELS;

    @AfterEach
    void clearSharedWiring() {
        MapAtlasDrawSeat.resetForResourceReload();
    }

    private static int[] tile(int argb) {
        int[] pixels = new int[TILE];
        java.util.Arrays.fill(pixels, argb);
        return pixels;
    }

    @Test
    void reloadResetDropsRegistrationsSlotsUploadsSchedulerAndBuffer() {
        MapAtlasWiring wiring = MapAtlasWiring.shared();
        wiring.clear();
        wiring.registerMapTexture(41, 7);
        wiring.registerMapTexture(42, 8);
        assertEquals(0, wiring.onMapPixels(41, tile(0xFF112233), 128, 128));
        assertEquals(1, wiring.onMapPixels(42, tile(0xFF445566), 128, 128));
        MapAtlasUploadScheduler oldScheduler = wiring.scheduler();
        MapAtlasDrawConsumer oldConsumer = wiring.drawConsumer();
        assertFalse(oldScheduler.onMapRender(1L).isEmpty());
        // Re-dirty slot 0 so the upload is still pending in the wiring.
        assertEquals(0, wiring.onMapPixels(41, tile(0xFF000001), 128, 128));

        MapAtlasDrawSeat.resetForResourceReload();

        assertEquals(-1, wiring.mapOfTexture(41));
        assertEquals(-1, wiring.mapOfTexture(42));
        assertEquals(-1, wiring.slotForTexture(41));
        assertEquals(-1, wiring.slotForTexture(42));
        assertEquals(-1, wiring.atlas().slotOf(7));
        assertEquals(-1, wiring.atlas().slotOf(8));
        assertEquals(0, wiring.atlas().liveCount());
        assertTrue(wiring.drainUploads().isEmpty(), "no stale tile may stay dirty after a reload");
        int atlasEdge = wiring.atlas().atlasPixels();
        assertEquals(atlasEdge * atlasEdge, wiring.atlasPixels().length);
        int[] freshBuffer = wiring.atlasPixels();
        for (int i = 0; i < freshBuffer.length; i++) {
            if (freshBuffer[i] != 0) {
                fail("the atlas pixel buffer must restart empty, but index " + i
                        + " holds " + Integer.toHexString(freshBuffer[i]));
            }
        }
        assertNotSame(oldScheduler, wiring.scheduler());
        assertNotSame(oldConsumer, wiring.drawConsumer());
        assertTrue(wiring.scheduler().currentPlan().isEmpty());
    }

    @Test
    void reRegistersFreshMapTexturesAfterReloadWithoutStaleIdentity() {
        MapAtlasWiring wiring = MapAtlasWiring.shared();
        wiring.clear();
        wiring.registerMapTexture(41, 7);
        assertEquals(0, wiring.onMapPixels(41, tile(0xFF112233), 128, 128));
        List<MapAtlasUploadScheduler.TileUpload> before = wiring.scheduler().onMapRender(1L);
        assertEquals(1, before.size());
        int versionBefore = before.get(0).version();

        MapAtlasDrawSeat.resetForResourceReload();

        // The reload deleted texture 41; the next map draw registers a fresh
        // GL texture for the same map id and uploads its first pixels.
        assertEquals(-1, wiring.slotForTexture(41));
        wiring.registerMapTexture(90, 7);
        // Registration alone never allocates a slot; the first tile does.
        assertEquals(-1, wiring.slotForTexture(90));
        assertEquals(0, wiring.onMapPixels(90, tile(0xFF778899), 128, 128));
        assertEquals(0, wiring.slotForTexture(90));
        assertEquals(7, wiring.mapOfTexture(90));
        List<MapAtlasUploadScheduler.TileUpload> after = wiring.scheduler().onMapRender(1L);
        assertEquals(1, after.size());
        assertEquals(0, after.get(0).slot());
        assertTrue(after.get(0).version() > versionBefore,
                "post-reload acquisition must raise the slot version past the pre-reload one");
        assertEquals(0xFF778899, after.get(0).pixels()[0]);
        assertEquals(0xFF778899, after.get(0).pixels()[TILE - 1]);
        assertEquals(-1, wiring.mapOfTexture(41));
        assertEquals(-1, wiring.slotForTexture(41));
    }

    /**
     * STRUCTURAL PIN (explicit, per AGENTS.md): the reload seat runs inside
     * {@code Minecraft.refreshResources}, so its source shape is the contract.
     */
    @Test
    void refreshResourcesReturnHookResetsTheMapAtlas() throws Exception {
        String mixin = readSource("org/soutalab/facet/forge/mixin/core/MinecraftMixin.java");
        int hookAt = mixin.indexOf("private void facet$mapAtlasReloadReset(CallbackInfo ci)");
        assertTrue(hookAt >= 0, "MinecraftMixin must carry the map atlas reload hook");
        int injectAt = mixin.lastIndexOf("@Inject", hookAt);
        assertTrue(injectAt >= 0 && mixin.substring(injectAt, hookAt)
                        .contains("method = {\"refreshResources\", \"func_110436_a\"}"),
                "the reload hook must target Minecraft.refreshResources / func_110436_a");
        assertTrue(mixin.substring(injectAt, hookAt).contains("at = @At(\"RETURN\")"),
                "the reload hook must run at RETURN, after every reload listener finished");
        int hookEnd = mixin.indexOf("\n    }", hookAt);
        assertTrue(hookEnd > hookAt);
        assertTrue(mixin.substring(hookAt, hookEnd)
                        .contains("MapAtlasDrawSeat.resetForResourceReload()"),
                "the refreshResources RETURN hook must reset the map atlas");

        String seat = readSource("org/soutalab/facet/forge/MapAtlasDrawSeat.java");
        int resetAt = seat.indexOf("void resetForResourceReload()");
        assertTrue(resetAt >= 0, "MapAtlasDrawSeat must expose the reload reset facade");
        int resetEnd = seat.indexOf("\n    }", resetAt);
        assertTrue(resetEnd > resetAt);
        String body = seat.substring(resetAt, resetEnd);
        assertTrue(body.contains("MapAtlasWiring.shared().clear()"),
                "the reload facade must drop every wiring registration and slot");
        assertTrue(body.contains("reset()"),
                "the reload facade must drop the shared atlas texture");
    }

    private static String readSource(String relPath) throws Exception {
        Path[] candidates = {
                Paths.get("forge122/src/main/java").resolve(relPath),
                Paths.get("src/main/java").resolve(relPath),
                Paths.get("../forge122/src/main/java").resolve(relPath),
        };
        for (Path path : candidates) {
            if (Files.isRegularFile(path)) {
                return Files.readString(path).replace("\r\n", "\n");
            }
        }
        throw new IllegalStateException("source not found: " + relPath);
    }
}
