package org.soutalab.facet.core.frame;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Renderer wiring for the map atlas (issue #429 section 2, q-facet-v040-1505 /
 * q-facet-v040-1931): connects {@link MapAtlas} slot state to the two seats
 * that present maps.
 *
 * <p>Identity seat: vanilla {@code MapItemRenderer} registers every map's
 * {@code DynamicTexture} with the texture manager under the map's own name
 * ({@code map_<id>}); the forge hook on that registration records the
 * texture's GL id here. Pixel seat: every {@code DynamicTexture} update is
 * announced with its pixels (the same announcement the light map uses); when
 * the announced texture is a registered map texture of tile size, its pixels
 * are copied into the shared atlas pixel buffer at the map's slot and the
 * slot is marked dirty, so {@link #drainUploads()} hands the renderer exactly
 * the tiles that changed, at the version they changed.
 *
 * <p>Fallback is structural, never negotiated: an unregistered texture, a
 * non-tile-sized announcement, or a full atlas leaves every decision at the
 * vanilla per-map texture path. {@link #onMapPixels} returns -1, UV remaps
 * are the identity, and no live map's slot ever moves or is evicted.
 *
 * <p>Device-free: the atlas GPU texture and the draw-side bind/UV-remap
 * application live in the renderer seat that drains the upload plan.
 */
public final class MapAtlasWiring {

    /** One tile re-upload the renderer owes the atlas texture. */
    public record Upload(int slot, int pixelX, int pixelY, int version) {}

    private static final MapAtlasWiring SHARED = new MapAtlasWiring(MapAtlas.createDefault());

    /** The process-wide wiring instance the forge hooks and the renderer share. */
    public static MapAtlasWiring shared() {
        return SHARED;
    }

    private final MapAtlas atlas;
    private final Map<Integer, Integer> mapByTextureId = new HashMap<>();
    private final Map<Integer, Integer> textureByMap = new HashMap<>();
    private int[] atlasPixels;
    private MapAtlasUploadScheduler scheduler;
    private MapAtlasDrawConsumer drawConsumer;

    public MapAtlasWiring(MapAtlas atlas) {
        this.atlas = atlas;
    }

    /** The frame-scoped re-upload scheduler over this wiring. */
    public synchronized MapAtlasUploadScheduler scheduler() {
        if (scheduler == null) {
            scheduler = new MapAtlasUploadScheduler(this);
        }
        return scheduler;
    }

    /** The atlas slot owned by the map a texture presents, or -1 (vanilla path). */
    public synchronized int slotForTexture(int glTextureId) {
        int mapId = mapOfTexture(glTextureId);
        return mapId < 0 ? -1 : atlas.slotOf(mapId);
    }

    /** The draw-side consumer that tracks which plan tiles were executed. */
    public synchronized MapAtlasDrawConsumer drawConsumer() {
        if (drawConsumer == null) {
            drawConsumer = new MapAtlasDrawConsumer(atlas);
        }
        return drawConsumer;
    }

    public MapAtlas atlas() {
        return atlas;
    }

    /**
     * Records that {@code glTextureId} is the per-map texture of
     * {@code mapId}. Re-registering a texture id or a map id first releases
     * the stale association, so a deleted-and-recreated map texture never
     * leaves a slot owned by a map that no longer presents through it.
     */
    public synchronized void registerMapTexture(int glTextureId, int mapId) {
        Integer oldMap = mapByTextureId.get(glTextureId);
        if (oldMap != null && oldMap != mapId) {
            atlas.release(oldMap);
            textureByMap.remove(oldMap);
        }
        Integer oldTexture = textureByMap.get(mapId);
        if (oldTexture != null && oldTexture != glTextureId) {
            mapByTextureId.remove(oldTexture);
        }
        mapByTextureId.put(glTextureId, mapId);
        textureByMap.put(mapId, glTextureId);
    }

    /** Drops a map's registration and slot (its texture was deleted). */
    public synchronized void unregisterMap(int mapId) {
        Integer texture = textureByMap.remove(mapId);
        if (texture != null) {
            mapByTextureId.remove(texture);
        }
        atlas.release(mapId);
    }

    /** The map presented by a texture id, or -1 when it is not a map texture. */
    public synchronized int mapOfTexture(int glTextureId) {
        return mapByTextureId.getOrDefault(glTextureId, -1);
    }

    /**
     * Feeds one announced dynamic-texture upload. Returns the atlas slot the
     * pixels were copied into, or -1 when the caller keeps the vanilla
     * per-map path (unregistered texture, non-tile size, or full atlas).
     */
    public synchronized int onMapPixels(int glTextureId, int[] pixels, int width, int height) {
        if (pixels == null || width != MapAtlas.TILE_PIXELS || height != MapAtlas.TILE_PIXELS
                || pixels.length < width * height) {
            return -1;
        }
        int mapId = mapOfTexture(glTextureId);
        if (mapId < 0) {
            return -1;
        }
        boolean alreadyOwned = atlas.slotOf(mapId) >= 0;
        int slot = atlas.acquire(mapId);
        if (slot < 0) {
            return -1;
        }
        int[] target = atlasPixels();
        int originX = atlas.slotPixelX(slot);
        int originY = atlas.slotPixelY(slot);
        int stride = atlas.atlasPixels();
        for (int y = 0; y < MapAtlas.TILE_PIXELS; y++) {
            System.arraycopy(pixels, y * MapAtlas.TILE_PIXELS,
                    target, (originY + y) * stride + originX, MapAtlas.TILE_PIXELS);
        }
        // acquire() already raised the dirty flag (and version) on first
        // allocation; a re-upload of an owned slot must raise it again.
        if (alreadyOwned) {
            atlas.markDirty(mapId);
        }
        return slot;
    }

    /**
     * The pending tile uploads, oldest slot first, clearing each slot's
     * dirty flag as it is handed out. Empty when nothing changed.
     */
    public synchronized List<Upload> drainUploads() {
        List<Upload> uploads = new ArrayList<>();
        for (int slot = 0; slot < atlas.capacity(); slot++) {
            if (atlas.isDirty(slot)) {
                uploads.add(new Upload(slot, atlas.slotPixelX(slot), atlas.slotPixelY(slot),
                        atlas.version(slot)));
                atlas.clearDirty(slot);
            }
        }
        return uploads;
    }

    /**
     * Remaps a vanilla per-map UV (0..1 across the map's own texture) into
     * the atlas rect of the map the texture presents. Unregistered textures
     * and unslotted maps return the input unchanged: the vanilla path.
     */
    public synchronized float[] remapUv(int glTextureId, float u, float v) {
        return remapUvInto(glTextureId, u, v, new float[2]);
    }

    /** Rect scratch for {@link #remapUvInto}; only ever read inside the
     * synchronized call, never handed out, so reuse cannot alias retained
     * state. */
    private final float[] remapRectScratch = new float[4];

    /**
     * The {@link #remapUv} result written into a caller-owned {@code float[2]}
     * without allocating (#1822). The sole production caller (the map
     * renderer's UV redirect) reads both values synchronously into the vertex
     * builder inside its call and retains nothing, and neither lookup below
     * re-enters this seat, so a reused destination is safe. Both slots are
     * rewritten on every call. The allocating form above stays for callers
     * that retain the pair.
     */
    public synchronized float[] remapUvInto(int glTextureId, float u, float v, float[] out) {
        int mapId = mapOfTexture(glTextureId);
        int slot = mapId < 0 ? -1 : atlas.slotOf(mapId);
        if (slot < 0) {
            out[0] = u;
            out[1] = v;
            return out;
        }
        float[] rect = atlas.slotUvInto(slot, remapRectScratch);
        out[0] = rect[0] + u * (rect[2] - rect[0]);
        out[1] = rect[1] + v * (rect[3] - rect[1]);
        return out;
    }

    /** The shared atlas pixel buffer (atlasPixels x atlasPixels ARGB ints). */
    public synchronized int[] atlasPixels() {
        if (atlasPixels == null) {
            atlasPixels = new int[atlas.atlasPixels() * atlas.atlasPixels()];
        }
        return atlasPixels;
    }

    /** Resource reload: every registration and slot is dropped. */
    public synchronized void clear() {
        mapByTextureId.clear();
        textureByMap.clear();
        atlas.clear();
        atlasPixels = null;
        scheduler = null;
        drawConsumer = null;
    }
}
