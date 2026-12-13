package org.soutalab.facet.forge.mixin.core;

import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.util.ResourceLocation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Registration half of the class-identity texture instrument (#1608,
 * q-facet-v040-1664; see {@code TextureIdentityLog} for the design).
 * <p>
 * At the return of {@code TextureManager.bindTexture} the manager's own map holds
 * the object this location resolves to, so the record - location, the object's
 * concrete class, its identity and (read after the body already resolved it) its
 * GL id - is the generation path itself, not a caller-stack guess and not an
 * upload-shape inference. Textures that never pass through the manager (a
 * {@code RegionTexture} binds itself) are covered by the creation hook instead;
 * between the two, no texture's identity depends on it ever uploading.
 * <p>
 * The map is found reflectively by type, the same contract {@code DynamicTextureMixin}
 * keeps for its pixel field: if no map field matches, the hook does nothing.
 */
@Mixin(TextureManager.class)
public class TextureManagerIdentityMixin {

    private static java.lang.reflect.Field facet$textureMap;

    @Inject(method = {"bindTexture", "func_110577_a"}, at = @At("RETURN"), require = 0)
    private void facet$noteManagerBind(ResourceLocation location, CallbackInfo info) {
        try {
            if (!org.soutalab.facet.glcompat.backend.TextureIdentityLog.enabled() || location == null) {
                return;
            }
            if (facet$textureMap == null) {
                for (java.lang.reflect.Field field : TextureManager.class.getDeclaredFields()) {
                    if (java.util.Map.class.isAssignableFrom(field.getType())) {
                        field.setAccessible(true);
                        facet$textureMap = field;
                        break;
                    }
                }
            }
            if (facet$textureMap == null) {
                return;
            }
            Object value = ((java.util.Map<?, ?>) facet$textureMap.get(this)).get(location);
            if (value instanceof AbstractTexture texture) {
                org.soutalab.facet.glcompat.backend.TextureIdentityLog.noteManagerBind(
                        location.toString(), texture.getClass().getName(),
                        System.identityHashCode(texture), texture.getGlTextureId());
            }
        } catch (Throwable ignored) {
            // House rule for texture hooks: a bookkeeping hint must never break a bind.
        }
    }
}
