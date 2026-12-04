package com.rustvulkan.mixin;

import com.rustvulkan.GuiQuadCapture;

import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraftforge.client.model.pipeline.LightUtil;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Forge's per-quad item write — the shared path for {@code RenderItem} and
 * mods' own item renderers — claims each quad for {@link GuiQuadCapture}; a
 * claimed quad skips the vertex write (it is drawn as a retained mesh). */
@Mixin(value = LightUtil.class, remap = false)
public abstract class LightUtilMixin {
    @Inject(method = "renderQuadColor", at = @At("HEAD"), cancellable = true)
    private static void rustvulkan$renderQuadColor(BufferBuilder buffer, BakedQuad quad, int color, CallbackInfo ci) {
        if (GuiQuadCapture.claim(buffer, quad, color)) {
            ci.cancel();
        }
    }
}
