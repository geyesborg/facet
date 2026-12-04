package com.rustvulkan.mixin;

import com.rustvulkan.CameraCapture;
import com.rustvulkan.GuiCapture;

import net.minecraft.client.renderer.EntityRenderer;
import net.minecraft.client.renderer.texture.DynamicTexture;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = EntityRenderer.class, priority = 100)
public abstract class EntityRendererMixin {
    @Inject(method = "setupCameraTransform", at = @At("HEAD"))
    private void rustvulkan$beginCamera(float partialTicks, int pass, CallbackInfo ci) {
        CameraCapture.begin();
    }

    // Vanilla post-effect shaders: nausea, spectator mob vision, outline passes.
    // The active shaders/post/*.json name maps to a native effect in Rust.
    @Inject(method = "loadShader", at = @At("HEAD"))
    private void rustvulkan$loadShader(net.minecraft.util.ResourceLocation location, CallbackInfo ci) {
        com.rustvulkan.EntityCapture.postEffect(location);
    }

    @Inject(method = "stopUseShader", at = @At("HEAD"))
    private void rustvulkan$stopUseShader(CallbackInfo ci) {
        com.rustvulkan.EntityCapture.postEffect(null);
    }

    @Inject(method = "getFOVModifier", at = @At("RETURN"))
    private void rustvulkan$cameraFov(float partialTicks, boolean useSetting, CallbackInfoReturnable<Float> cir) {
        if (useSetting) {
            CameraCapture.fov(cir.getReturnValue());
        } else {
            com.rustvulkan.FirstPersonCapture.fov(cir.getReturnValue());
        }
    }

    @Inject(method = "setupCameraTransform", at = @At("RETURN"))
    private void rustvulkan$finishCamera(float partialTicks, int pass, CallbackInfo ci) {
        CameraCapture.finish(partialTicks);
    }

    // The two setupOverlayRendering call sites inside updateCameraAndRender (world
    // present / absent). Only one runs per frame; both open the GUI capture scope,
    // which EntityCapture.endFrame closes at render-tick END.
    @Inject(method = "updateCameraAndRender", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/EntityRenderer;setupOverlayRendering()V", ordinal = 0))
    private void rustvulkan$guiBegin0(float partialTicks, long nanoTime, CallbackInfo ci) {
        GuiCapture.begin();
        com.rustvulkan.JavaText.begin();
    }

    @Inject(method = "updateCameraAndRender", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/EntityRenderer;setupOverlayRendering()V", ordinal = 1))
    private void rustvulkan$guiBegin1(float partialTicks, long nanoTime, CallbackInfo ci) {
        GuiCapture.begin();
        com.rustvulkan.JavaText.begin();
    }

    // The in-game overlay redraws at the retained-screen cap; between redraws Rust
    // replays the kept HUD segment and the overlay (vanilla + mod events) is skipped.
    @Redirect(method = "updateCameraAndRender", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/GuiIngame;renderGameOverlay(F)V"))
    private void rustvulkan$retainedHud(net.minecraft.client.gui.GuiIngame hud, float partialTicks) {
        if (GuiCapture.hudBegin()) {
            return;
        }
        try {
            hud.renderGameOverlay(partialTicks);
        } finally {
            GuiCapture.hudEnd();
        }
    }

    // First-person hand: world-pass draws with their own perspective projection.
    // Routed through the GUI draw path, which carries per-draw projection.
    @Inject(method = "renderHand", at = @At("HEAD"))
    private void rustvulkan$handBegin(float partialTicks, int pass, CallbackInfo ci) {
        GuiCapture.open(GuiCapture.Scope.HAND);
    }

    @Inject(method = "renderHand", at = @At("RETURN"))
    private void rustvulkan$handEnd(float partialTicks, int pass, CallbackInfo ci) {
        GuiCapture.close();
    }

    // Particles: renderLitParticles/renderParticles run after the entity pass
    // ends and before the translucent layer. One scope spans both calls (the
    // enableLightmap/setupFog state between them is part of their state).
    @Inject(method = "renderWorldPass", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/particle/ParticleManager;renderLitParticles(Lnet/minecraft/entity/Entity;F)V"))
    private void rustvulkan$particlesBegin(int pass, float partialTicks, long finishTimeNano, CallbackInfo ci) {
        GuiCapture.open(GuiCapture.Scope.PARTICLES);
    }

    @Inject(method = "renderWorldPass", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/particle/ParticleManager;renderParticles(Lnet/minecraft/entity/Entity;F)V",
            shift = At.Shift.AFTER))
    private void rustvulkan$particlesEnd(int pass, float partialTicks, long finishTimeNano, CallbackInfo ci) {
        GuiCapture.close();
    }

    // Rain/snow: vanilla precipitation goes out as a semantic tag-44 feed;
    // the generic immediate scope remains the fallback for Forge
    // IRenderHandler weather renderers.
    // When Rust draws the vanilla precipitation itself, the vanilla pass would only
    // build rain quads into the Tessellator to be masked: skip it.
    @Redirect(method = "renderWorldPass", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/EntityRenderer;renderRainSnow(F)V"))
    private void rustvulkan$weather(EntityRenderer self, float partialTicks) {
        boolean nativeWeather = com.rustvulkan.EntityCapture.weather(partialTicks);
        if (nativeWeather && com.rustvulkan.EntityCapture.vanillaWeatherRedundant()) {
            return;
        }
        GuiCapture.open(nativeWeather ? GuiCapture.Scope.WEATHER : GuiCapture.Scope.WEATHER_FALLBACK);
        try {
            ((EntityRendererAccessor) self).rvRenderRainSnow(partialTicks);
        } finally {
            GuiCapture.close();
        }
    }

    // Block selection outline + translucent highlight.
    @Inject(method = "renderWorldPass", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/RenderGlobal;drawSelectionBox(Lnet/minecraft/entity/player/EntityPlayer;Lnet/minecraft/util/math/RayTraceResult;IF)V"))
    private void rustvulkan$selectionBegin(int pass, float partialTicks, long finishTimeNano, CallbackInfo ci) {
        GuiCapture.open(GuiCapture.Scope.SELECTION);
    }

    @Inject(method = "renderWorldPass", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/RenderGlobal;drawSelectionBox(Lnet/minecraft/entity/player/EntityPlayer;Lnet/minecraft/util/math/RayTraceResult;IF)V",
            shift = At.Shift.AFTER))
    private void rustvulkan$selectionEnd(int pass, float partialTicks, long finishTimeNano, CallbackInfo ci) {
        GuiCapture.close();
    }

    // Lightmap: the camera block ships the scalar inputs and Rust rebuilds the
    // 16x16 texture itself — the GL upload's texels are never read again. The
    // scalar fields (torch flicker, boss fade) still compute inside updateLightmap.
    @Redirect(method = "updateLightmap", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/texture/DynamicTexture;updateDynamicTexture()V"))
    private void rustvulkan$skipLightmapUpload(DynamicTexture texture) {
        if (!com.rustvulkan.EntityCapture.vanillaOff("lightmap")) {
            texture.updateDynamicTexture();
        }
    }

    // Forge RenderWorldLastEvent dispatch: mods draw world-space overlays here
    // (BuildCraft laser/landmark boxes, marker visuals). Same world-immediate
    // scope as the selection box — tessellator draws take the GUI path, VBOs
    // and display lists emit entity call records.
    @Inject(method = "renderWorldPass", at = @At(value = "INVOKE",
            target = "Lnet/minecraftforge/client/ForgeHooksClient;dispatchRenderLast(Lnet/minecraft/client/renderer/RenderGlobal;F)V"))
    private void rustvulkan$worldLastBegin(int pass, float partialTicks, long finishTimeNano, CallbackInfo ci) {
        GuiCapture.open(GuiCapture.Scope.WORLD_LAST);
    }

    @Inject(method = "renderWorldPass", at = @At(value = "INVOKE",
            target = "Lnet/minecraftforge/client/ForgeHooksClient;dispatchRenderLast(Lnet/minecraft/client/renderer/RenderGlobal;F)V",
            shift = At.Shift.AFTER))
    private void rustvulkan$worldLastEnd(int pass, float partialTicks, long finishTimeNano, CallbackInfo ci) {
        GuiCapture.close();
    }

    // World border.
    @Inject(method = "renderWorldPass", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/RenderGlobal;renderWorldBorder(Lnet/minecraft/entity/Entity;F)V"))
    private void rustvulkan$borderBegin(int pass, float partialTicks, long finishTimeNano, CallbackInfo ci) {
        GuiCapture.open(GuiCapture.Scope.BORDER);
    }

    @Inject(method = "renderWorldPass", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/RenderGlobal;renderWorldBorder(Lnet/minecraft/entity/Entity;F)V",
            shift = At.Shift.AFTER))
    private void rustvulkan$borderEnd(int pass, float partialTicks, long finishTimeNano, CallbackInfo ci) {
        GuiCapture.close();
    }
}
