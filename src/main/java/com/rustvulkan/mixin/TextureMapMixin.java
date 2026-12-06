package com.rustvulkan.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.rustvulkan.EntityTextures;

import net.minecraft.client.renderer.texture.TextureMap;

/**
 * Once the blocks atlas ships its sprite layout, Rust animates the composed
 * texture from the strips itself — Java's per-tick `updateAnimation` uploads
 * (and the interpolated-frame blending it does first) are dead work here.
 * Before the layout lands — and for atlases that could only go out as a pixel
 * readback — the vanilla tick still runs so the region-capture path sees
 * current pixels.
 */
@Mixin(TextureMap.class)
public abstract class TextureMapMixin {

    @Inject(method = "updateAnimations", at = @At("HEAD"), cancellable = true)
    private void rustvulkan$skipComposedAtlasAnimations(CallbackInfo ci) {
        // The Java renderer keeps vanilla authoritative: the tick must run so
        // animation frames flow through TextureUtilMixin into the wgpu copy.
        if (!com.rustvulkan.JavaGpuProbe.active()
                && EntityTextures.layoutAtlas(((TextureMap) (Object) this).getGlTextureId())) {
            ci.cancel();
        }
    }

    @Inject(method = "loadTextureAtlas", at = @At("RETURN"))
    private void rustvulkan$stashAtlasPixels(net.minecraft.client.resources.IResourceManager manager,
            CallbackInfo ci) {
        EntityTextures.atlasStitched((TextureMap) (Object) this);
    }
}
