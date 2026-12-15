package org.soutalab.facet.forge.mixin.core;

import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.util.ResourceLocation;
import org.soutalab.facet.core.frame.MapAtlasWiring;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Identity half of the map atlas wiring (issue #429, q-facet-v040-1931).
 *
 * <p>Vanilla {@code MapItemRenderer} registers every live map's
 * {@code DynamicTexture} with the texture manager through
 * {@code getDynamicTextureLocation(mapData.mapName, texture)}, and the map
 * name is {@code map_<id>} by construction. That call is the one seat where
 * a GL texture id and a map id meet, so the wiring's identity table is fed
 * here and nowhere else: no caller-stack guess, no upload-shape inference.
 * Names that do not parse as {@code map_<non-negative int>} are ignored, so
 * every other dynamic texture (light map included) keeps the vanilla path.
 *
 * <p>The pixel half rides the existing {@code DynamicTextureMixin}
 * announcement into {@link MapAtlasWiring#onMapPixels}.
 */
@Mixin(TextureManager.class)
public class TextureManagerMapAtlasMixin {

    @Inject(method = {"getDynamicTextureLocation", "func_110578_a"}, at = @At("RETURN"), require = 0)
    private void facet$registerMapTexture(String name, DynamicTexture texture,
                                          CallbackInfoReturnable<ResourceLocation> info) {
        try {
            int mapId = parseMapId(name);
            if (mapId >= 0 && texture != null) {
                MapAtlasWiring.shared().registerMapTexture(texture.getGlTextureId(), mapId);
            }
        } catch (Throwable ignored) {
            // Same rule as the other texture hooks: a bookkeeping hint must
            // never break registration. Without it the map keeps vanilla.
        }
    }

    /** The numeric id of a {@code map_<id>} dynamic texture name, or -1. */
    private static int parseMapId(String name) {
        if (name == null || !name.startsWith("map_")) {
            return -1;
        }
        try {
            int id = Integer.parseInt(name.substring(4));
            return id >= 0 ? id : -1;
        } catch (NumberFormatException notAMap) {
            return -1;
        }
    }
}
