package com.rustvulkan.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.minecraft.client.renderer.texture.TextureUtil;

/**
 * Every mipmapped upload (atlas stitching and animation frames) passes vanilla's
 * own per-sprite mip levels through {@code uploadTextureMipmap}. The GL-less stub
 * keeps only level 0, so the Java renderer records levels 1+ here and uses them
 * instead of regenerating the chain from the composed atlas.
 */
@Mixin(TextureUtil.class)
public abstract class TextureUtilMixin {

    @Inject(method = "uploadTextureMipmap", at = @At("HEAD"))
    private static void rustvulkan$recordMipLevels(int[][] levels, int width, int height, int x, int y,
            boolean blur, boolean clamp, CallbackInfo ci) {
        if (levels == null || levels.length < 2) {
            return;
        }
        int texture = com.rustvulkan.gl.GlState.boundTexture(com.rustvulkan.gl.GlState.activeUnit());
        for (int level = 1; level < levels.length; level++) {
            com.rustvulkan.javagpu.JavaTextures.mipLevel(texture, level, levels[level],
                    width >> level, height >> level, x >> level, y >> level);
        }
        // Animation frames: forward the sprite rectangle into the captured
        // wgpu texture directly (every level, base included). A no-op until
        // the texture's first capture, which reads the final pixels anyway.
        for (int level = 0; level < levels.length; level++) {
            com.rustvulkan.javagpu.JavaTextures.writeRegion(texture, level, levels[level],
                    width >> level, height >> level, x >> level, y >> level);
        }
        com.rustvulkan.javagpu.JavaTextures.mipUpload(true);
    }

    @Inject(method = "uploadTextureMipmap", at = @At("RETURN"))
    private static void rustvulkan(int[][] levels, int width, int height, int x, int y,
            boolean blur, boolean clamp, CallbackInfo ci) {
        com.rustvulkan.javagpu.JavaTextures.mipUpload(false);
    }
}
