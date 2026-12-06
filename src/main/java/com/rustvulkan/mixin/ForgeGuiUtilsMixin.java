package com.rustvulkan.mixin;

import com.rustvulkan.GuiCapture;

import net.minecraft.client.renderer.GlStateManager;
import net.minecraftforge.fml.client.config.GuiUtils;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Forge's {@code GuiUtils.drawGradientRect} — the background of every
 * {@code drawHoveringText} tooltip, vanilla's and every mod's — takes the same
 * semantic gradient-rect record as {@code Gui.drawGradientRect}. The GL state
 * the vanilla body leaves behind is reapplied after the cancel. */
@Mixin(value = GuiUtils.class, remap = false)
public abstract class ForgeGuiUtilsMixin {
    @Inject(method = "drawGradientRect", at = @At("HEAD"), cancellable = true)
    private static void rustvulkan$drawGradientRect(int zLevel, int left, int top, int right, int bottom,
            int startColor, int endColor, CallbackInfo ci) {
        com.rustvulkan.JavaGui.gradient(left, top, right, bottom, startColor, endColor);
        if (GuiCapture.rect(GuiCapture.RECT_GRADIENT, left, top, right, bottom, zLevel,
                0.0F, 0.0F, 0.0F, 0.0F, startColor, endColor)) {
            ci.cancel();
            GlStateManager.tryBlendFuncSeparate(GlStateManager.SourceFactor.SRC_ALPHA,
                    GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA, GlStateManager.SourceFactor.ONE,
                    GlStateManager.DestFactor.ZERO);
            GlStateManager.shadeModel(7424);
            GlStateManager.disableBlend();
            GlStateManager.enableAlpha();
            GlStateManager.enableTexture2D();
        }
    }
}
