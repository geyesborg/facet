package org.soutalab.facet.forge;

import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.TextureUtil;
import org.soutalab.facet.core.frame.MapAtlas;
import org.soutalab.facet.core.frame.MapAtlasDrawConsumer;
import org.soutalab.facet.core.frame.MapAtlasUploadScheduler;
import org.soutalab.facet.core.frame.MapAtlasWiring;

import java.util.List;

/**
 * Draw-side seat of the map atlas (issue #429 section 2, q-facet-v040-1945):
 * the GL half that consumes the plan {@link MapAtlasUploadScheduler}
 * publishes.
 *
 * <p>The seat owns one atlas-sized {@link DynamicTexture}. Executing a plan
 * means, for every tile the wiring's {@link MapAtlasDrawConsumer} still
 * reports due, binding the atlas texture and issuing one sub-image upload
 * of the tile's pixels at its slot origin — the same
 * {@code TextureUtil.uploadTextureMipmap} path vanilla sprite animation
 * uses, so the renderer's texture hooks see the upload exactly like an
 * animated sprite frame. A tile is marked uploaded only after its upload
 * call returned, so a failure leaves it due for the next plan instead of
 * silently dropping the update.
 *
 * <p>Fallback is structural: when no plan is due the seat does nothing, and
 * {@link #atlasTextureId()} returns -1 until the atlas texture exists, so
 * the caller keeps the vanilla per-map bind.
 */
public final class MapAtlasDrawSeat {

    private static DynamicTexture atlasTexture;
    private static int atlasEdge = -1;

    private MapAtlasDrawSeat() {
    }

    /**
     * The GL texture id of the shared atlas texture, creating it at the
     * wiring's atlas size on first use, or -1 when creation failed.
     */
    public static synchronized int atlasTextureId() {
        int edge = MapAtlasWiring.shared().atlas().atlasPixels();
        if (atlasTexture != null && atlasEdge != edge) {
            atlasTexture.deleteGlTexture();
            atlasTexture = null;
        }
        if (atlasTexture == null) {
            try {
                atlasTexture = new DynamicTexture(edge, edge);
                atlasEdge = edge;
            } catch (Throwable failed) {
                return -1;
            }
        }
        return atlasTexture.getGlTextureId();
    }

    /**
     * Executes the scheduler's current plan: uploads every due tile into
     * the atlas texture. Called once per map draw; the consumer makes
     * repeat calls within a frame upload nothing twice.
     */
    public static synchronized void executeCurrentPlan() {
        MapAtlasWiring wiring = MapAtlasWiring.shared();
        List<MapAtlasUploadScheduler.TileUpload> plan = wiring.scheduler().currentPlan();
        if (plan.isEmpty()) {
            return;
        }
        MapAtlasDrawConsumer consumer = wiring.drawConsumer();
        List<MapAtlasUploadScheduler.TileUpload> due = consumer.uploadsDue(plan);
        if (due.isEmpty()) {
            return;
        }
        int textureId = atlasTextureId();
        if (textureId < 0) {
            return;
        }
        GlStateManager.bindTexture(textureId);
        for (MapAtlasUploadScheduler.TileUpload upload : due) {
            TextureUtil.uploadTextureMipmap(new int[][]{upload.pixels()},
                    MapAtlas.TILE_PIXELS, MapAtlas.TILE_PIXELS,
                    upload.pixelX(), upload.pixelY(), false, false);
            consumer.markUploaded(upload);
        }
    }

    /** Drops the atlas texture (all loaded maps cleared): the next draw recreates it. */
    public static synchronized void reset() {
        DynamicTexture stale = atlasTexture;
        // Drop the references before the GL delete so a failed delete cannot
        // leave a half-dead texture cached for the next draw to reuse.
        atlasTexture = null;
        atlasEdge = -1;
        if (stale != null) {
            stale.deleteGlTexture();
        }
    }

    /**
     * World unload (#6655): drops every map registration, slot, queued
     * upload, scheduler/draw-consumer state and the shared atlas texture.
     * Called from {@code MapItemRenderer.clearLoadedMaps} at RETURN, after
     * that method has deleted every loaded map's dynamic texture through
     * {@code TextureManager.deleteTexture} (whose hook drops each map's
     * identity and slot); the next map draw re-registers fresh textures and
     * recreates the atlas from empty tiles. Resource reload does not call
     * this: {@code TextureManager.onResourceManagerReload} only invokes
     * {@code DynamicTexture.loadTexture}, which is empty, so live map
     * textures and their atlas slots stay valid across a reload.
     * Synchronized on the seat so no map draw can observe the reset
     * half-applied.
     */
    public static synchronized void resetAll() {
        MapAtlasWiring.shared().clear();
        reset();
    }
}
