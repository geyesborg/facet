package org.soutalab.facet.forge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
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
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * World-unload and deletion lifecycle of the map atlas (issue #6655):
 * {@code MapItemRenderer.clearLoadedMaps} (called from
 * {@code EntityRenderer.resetData} on world unload) deletes every loaded
 * map's dynamic texture through {@code TextureManager.deleteTexture}, so the
 * per-texture delete hook drops each map's identity and slot and the clear
 * RETURN hook drops the wiring's buffer/scheduler/draw-consumer and the seat's
 * GL atlas texture. A resource reload does not delete map textures
 * ({@code TextureManager.onResourceManagerReload} only calls the empty
 * {@code DynamicTexture.loadTexture}), so no reset may hang off
 * {@code Minecraft.refreshResources}.
 *
 * <p>STRUCTURAL PIN (explicit, per AGENTS.md): the lifecycle hooks run
 * inside live game methods and need a real {@code TextureManager}/{@code
 * MapItemRenderer}, so their wiring shape is pinned from source and their
 * handler descriptors from the compiled classes below. The seat facade itself
 * is executed device-free (no atlas texture exists in these tests, so
 * {@link MapAtlasDrawSeat#reset()} performs no GL call).
 */
class MapAtlasReloadResetContractTest {

    private static final int TILE = MapAtlas.TILE_PIXELS * MapAtlas.TILE_PIXELS;

    @AfterEach
    void clearSharedWiring() {
        MapAtlasDrawSeat.resetAll();
    }

    private static int[] tile(int argb) {
        int[] pixels = new int[TILE];
        java.util.Arrays.fill(pixels, argb);
        return pixels;
    }

    @Test
    void worldUnloadResetDropsRegistrationsSlotsUploadsSchedulerAndBuffer() {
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

        MapAtlasDrawSeat.resetAll();

        assertEquals(-1, wiring.mapOfTexture(41));
        assertEquals(-1, wiring.mapOfTexture(42));
        assertEquals(-1, wiring.slotForTexture(41));
        assertEquals(-1, wiring.slotForTexture(42));
        assertEquals(-1, wiring.atlas().slotOf(7));
        assertEquals(-1, wiring.atlas().slotOf(8));
        assertEquals(0, wiring.atlas().liveCount());
        assertTrue(wiring.drainUploads().isEmpty(), "no stale tile may stay dirty after a world unload");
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
    void reRegistersFreshMapTexturesAfterWorldUnloadWithoutStaleIdentity() {
        MapAtlasWiring wiring = MapAtlasWiring.shared();
        wiring.clear();
        wiring.registerMapTexture(41, 7);
        assertEquals(0, wiring.onMapPixels(41, tile(0xFF112233), 128, 128));
        List<MapAtlasUploadScheduler.TileUpload> before = wiring.scheduler().onMapRender(1L);
        assertEquals(1, before.size());
        int versionBefore = before.get(0).version();

        MapAtlasDrawSeat.resetAll();

        // World unload deleted texture 41; the next map draw registers a fresh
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
                "post-unload acquisition must raise the slot version past the pre-unload one");
        assertEquals(0xFF778899, after.get(0).pixels()[0]);
        assertEquals(0xFF778899, after.get(0).pixels()[TILE - 1]);
        assertEquals(-1, wiring.mapOfTexture(41));
        assertEquals(-1, wiring.slotForTexture(41));
    }

    /**
     * STRUCTURAL PIN (explicit, per AGENTS.md): the world-unload clearance
     * runs inside MapItemRenderer.clearLoadedMaps, and the seat facade lives
     * in MapAtlasDrawSeat, so both source shapes and the handler descriptor
     * are the contract.
     */
    @Test
    void worldUnloadClearHookResetsTheMapAtlas() throws Exception {
        String mixin = readSource(
                "org/soutalab/facet/forge/mixin/core/MapItemRendererMapAtlasMixin.java");
        int hookAt = mixin.indexOf(
                "private void facet$resetMapAtlasOnClear(CallbackInfo info)");
        assertTrue(hookAt >= 0,
                "MapItemRendererMapAtlasMixin must carry the clearLoadedMaps reset hook");
        int injectAt = mixin.lastIndexOf("@Inject", hookAt);
        assertTrue(injectAt >= 0 && mixin.substring(injectAt, hookAt)
                        .contains("method = {\"clearLoadedMaps\", \"func_148249_a\"}"),
                "the reset hook must target MapItemRenderer.clearLoadedMaps / func_148249_a");
        assertTrue(mixin.substring(injectAt, hookAt).contains("at = @At(\"RETURN\")"),
                "the reset hook must run at RETURN, after every loaded map's texture was deleted");
        int hookEnd = mixin.indexOf("\n    }", hookAt);
        assertTrue(hookEnd > hookAt);
        assertTrue(mixin.substring(hookAt, hookEnd)
                        .contains("MapAtlasDrawSeat.resetAll()"),
                "the clearLoadedMaps RETURN hook must reset the map atlas");

        Method handler = Class.forName(
                        "org.soutalab.facet.forge.mixin.core.MapItemRendererMapAtlasMixin",
                        false, MapAtlasReloadResetContractTest.class.getClassLoader())
                .getDeclaredMethod("facet$resetMapAtlasOnClear", CallbackInfo.class);
        assertTrue(Modifier.isPrivate(handler.getModifiers()),
                "the clearLoadedMaps reset handler is introduced by the mixin and must be private");
        assertEquals(void.class, handler.getReturnType());

        String seat = readSource("org/soutalab/facet/forge/MapAtlasDrawSeat.java");
        int resetAt = seat.indexOf("void resetAll()");
        assertTrue(resetAt >= 0, "MapAtlasDrawSeat must expose the resetAll facade");
        int resetEnd = seat.indexOf("\n    }", resetAt);
        assertTrue(resetEnd > resetAt);
        String body = seat.substring(resetAt, resetEnd);
        assertTrue(body.contains("MapAtlasWiring.shared().clear()"),
                "the world-unload facade must drop every wiring registration and slot");
        assertTrue(body.contains("reset()"),
                "the world-unload facade must drop the shared atlas texture");
    }

    /**
     * STRUCTURAL PIN (explicit, per AGENTS.md): individual map-texture
     * deletion is hooked in TextureManager.deleteTexture, while
     * Minecraft.refreshResources must not reset live maps because the texture
     * manager's reload listener performs no deletion.
     */
    @Test
    void deletionHookDropsDeletedMapAndResourceReloadNeverClears() throws Exception {
        String textureMixin = readSource(
                "org/soutalab/facet/forge/mixin/core/TextureManagerMapAtlasMixin.java");
        int hookAt = textureMixin.indexOf(
                "private void facet$unregisterDeletedMapTexture(ResourceLocation location,");
        assertTrue(hookAt >= 0,
                "TextureManagerMapAtlasMixin must carry the deleteTexture hook");
        int injectAt = textureMixin.lastIndexOf("@Inject", hookAt);
        assertTrue(injectAt >= 0 && textureMixin.substring(injectAt, hookAt)
                        .contains("method = {\"deleteTexture\", \"func_147645_c\"}"),
                "the delete hook must target TextureManager.deleteTexture / func_147645_c");
        assertTrue(textureMixin.substring(injectAt, hookAt).contains("at = @At(\"HEAD\")"),
                "the delete hook must read the texture before deleteTexture removes it");
        int hookEnd = textureMixin.indexOf("\n    }", hookAt);
        assertTrue(hookEnd > hookAt);
        assertTrue(textureMixin.substring(hookAt, hookEnd)
                        .contains("facet$unregisterDeletedTextureId(texture.getGlTextureId())"),
                "the deleteTexture hook must drop the deleted texture's map identity and slot");
        assertFalse(textureMixin.contains("method = {\"onResourceManagerReload\""),
                "resource reload does not delete map textures and must not clear live atlas mappings");

        String mcMixin = readSource("org/soutalab/facet/forge/mixin/core/MinecraftMixin.java");
        assertFalse(mcMixin.contains("MapAtlasDrawSeat"),
                "refreshResources does not delete map textures: no map atlas reset may hang off it");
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
