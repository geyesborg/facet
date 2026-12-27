package org.soutalab.facet.forge.mixin.core;

import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.ITextureObject;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.util.ResourceLocation;
import org.soutalab.facet.core.frame.MapAtlasWiring;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Identity half of the map atlas wiring (issue #429, q-facet-v040-1931).
 *
 * <p>Vanilla {@code MapItemRenderer} registers every live map's
 * {@code DynamicTexture} with the texture manager through
 * {@code getDynamicTextureLocation("map/" + mapData.mapName, texture)}, and
 * {@code mapData.mapName} is {@code map_<id>} by construction, so the
 * production name is {@code map/map_<id>}. That call is the one seat where a
 * GL texture id and a map id meet, so the wiring's identity table is fed
 * here and nowhere else: no caller-stack guess, no upload-shape inference.
 * Canonical {@code map_<non-negative int>} names (the historical form kept
 * for callers that use it) are accepted too; names that do not parse as one
 * of those canonical forms are ignored, so every other dynamic texture
 * (light map and logo included) keeps the vanilla path.
 *
 * <p>The same identity is dropped when the texture is actually deleted:
 * {@code MapItemRenderer.clearLoadedMaps} (world unload) deletes every
 * loaded map's texture through {@code TextureManager.deleteTexture}, and a
 * direct {@code deleteTexture} of a map texture does the same. A resource
 * reload is not a deletion - {@code onResourceManagerReload} only calls
 * {@code DynamicTexture.loadTexture}, which is empty - so live map
 * registrations and atlas slots survive it.
 *
 * <p>The pixel half rides the existing {@code DynamicTextureMixin}
 * announcement into {@link MapAtlasWiring#onMapPixels}.
 */
@Mixin(TextureManager.class)
public abstract class TextureManagerMapAtlasMixin {

    @Shadow
    public abstract ITextureObject getTexture(ResourceLocation textureLocation);

    @Inject(method = {"getDynamicTextureLocation", "func_110578_a"}, at = @At("RETURN"), require = 0)
    private void facet$registerMapTexture(String name, DynamicTexture texture,
                                          CallbackInfoReturnable<ResourceLocation> info) {
        try {
            if (texture != null) {
                facet$registerNamedMapTexture(name, texture.getGlTextureId());
            }
        } catch (Throwable ignored) {
            // Same rule as the other texture hooks: a bookkeeping hint must
            // never break registration. Without it the map keeps vanilla.
        }
    }

    /**
     * Drops the atlas identity and slot of a map texture that
     * {@code TextureManager.deleteTexture} is actually deleting. At HEAD the
     * manager still resolves the location to the texture whose GL id the map
     * wiring keyed on; vanilla removes the entry and deletes the GL texture
     * afterwards. Other textures (light map, logo, resources) are not
     * registered map textures and leave the wiring untouched.
     */
    @Inject(method = {"deleteTexture", "func_147645_c"}, at = @At("HEAD"), require = 0)
    private void facet$unregisterDeletedMapTexture(ResourceLocation location, CallbackInfo info) {
        try {
            if (location == null) {
                return;
            }
            ITextureObject texture = this.getTexture(location);
            if (texture != null) {
                facet$unregisterDeletedTextureId(texture.getGlTextureId());
            }
        } catch (Throwable ignored) {
            // Same rule as the other texture hooks: a bookkeeping hint must
            // never break a deletion.
        }
    }

    /**
     * Registers a map texture announced by its dynamic-texture name when the
     * name is canonical; ignores other dynamic textures. Private per Mixin's
     * introduced-member rule and device-free so the contract test drives the
     * production naming path directly.
     */
    private static void facet$registerNamedMapTexture(String name, int glTextureId) {
        int mapId = parseMapId(name);
        if (mapId >= 0) {
            MapAtlasWiring.shared().registerMapTexture(glTextureId, mapId);
        }
    }

    /**
     * Releases the registration and atlas slot of a deleted map texture id,
     * or does nothing when the id is not a registered map texture.
     */
    private static void facet$unregisterDeletedTextureId(int glTextureId) {
        MapAtlasWiring wiring = MapAtlasWiring.shared();
        int mapId = wiring.mapOfTexture(glTextureId);
        if (mapId >= 0) {
            wiring.unregisterMap(mapId);
        }
    }

    /**
     * The numeric id of a canonical map dynamic-texture name, or -1.
     * Production {@code MapItemRenderer} names are {@code map/map_<id>};
     * {@code map_<id>} is accepted for callers that use the bare form.
     */
    private static int parseMapId(String name) {
        if (name == null) {
            return -1;
        }
        String suffix;
        if (name.startsWith("map/map_")) {
            suffix = name.substring(8);
        } else if (name.startsWith("map_")) {
            suffix = name.substring(4);
        } else {
            return -1;
        }
        // Vanilla builds the name as "map_" + id, plain ASCII digits only.
        // Integer.parseInt alone also accepts a leading '+' ("map_+42"),
        // signed zero ("map_-0") and non-ASCII digits (Arabic-Indic,
        // fullwidth), which would feed a name vanilla never builds into
        // the identity table as a real map id. Those names are some other
        // dynamic texture and keep the vanilla path, like "map_x".
        if (suffix.isEmpty()) {
            return -1;
        }
        for (int i = 0; i < suffix.length(); i++) {
            char c = suffix.charAt(i);
            if (c < '0' || c > '9') {
                return -1;
            }
        }
        try {
            return Integer.parseInt(suffix);
        } catch (NumberFormatException overflow) {
            return -1;
        }
    }
}
