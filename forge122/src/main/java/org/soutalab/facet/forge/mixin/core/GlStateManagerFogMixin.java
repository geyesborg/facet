package org.soutalab.facet.forge.mixin.core;

import net.minecraft.client.renderer.GlStateManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.nio.FloatBuffer;

/** Vanilla fog setters terminate at the native owner; direct mod GL uses the compatibility adapter. */
@Mixin(GlStateManager.class)
public abstract class GlStateManagerFogMixin {

    /** {@code GL_FOG_COLOR}: the pname {@code setupFogColor} passes to {@code glFog}. */
    private static final int GL_FOG_COLOR = 2918;

    @Inject(method = "func_179127_m", at = @At("HEAD"), cancellable = true, require = 1)
    private static void facetFog$enableFog(CallbackInfo info) {
        // The R-105 census notes the feed here, at the mixin, so the count means "this injection fired";
        // the adapter path into the same owner is not a feed and is not counted.
        org.soutalab.facet.vulkan.ImmediateFogState state = state();
        state.noteFeedEnable();
        state.enabled(true); info.cancel();
    }

    @Inject(method = "func_179106_n", at = @At("HEAD"), cancellable = true, require = 1)
    private static void facetFog$disableFog(CallbackInfo info) {
        org.soutalab.facet.vulkan.ImmediateFogState state = state();
        state.noteFeedDisable();
        state.enabled(false); info.cancel();
    }

    @Inject(method = "func_179093_d", at = @At("HEAD"), cancellable = true, require = 1)
    private static void facetFog$setFogMode(int glMode, CallbackInfo info) {
        state().parameter(0x0B65, glMode); info.cancel();
    }

    @Inject(method = "func_179095_a", at = @At("HEAD"), cancellable = true, require = 1)
    private static void facetFog$setFogDensity(float density, CallbackInfo info) {
        state().parameter(0x0B62, density); info.cancel();
    }

    @Inject(method = "func_179102_b", at = @At("HEAD"), cancellable = true, require = 1)
    private static void facetFog$setFogStart(float start, CallbackInfo info) {
        state().parameter(0x0B63, start); info.cancel();
    }

    @Inject(method = "func_179153_c", at = @At("HEAD"), cancellable = true, require = 1)
    private static void facetFog$setFogEnd(float end, CallbackInfo info) {
        state().parameter(0x0B64, end); info.cancel();
    }

    /**
     * {@code glFog(GL_FOG_COLOR, buffer)}: the colour is read out of the caller's buffer at its current position,
     * because that is exactly what the GL call would have read. Scalar fog parameters use the first value.
     */
    @Inject(method = "func_187402_b", at = @At("HEAD"), cancellable = true, require = 1)
    private static void facetFog$glFog(int pname, FloatBuffer params, CallbackInfo info) {
        if (params == null || !params.hasRemaining()) return;
        int position = params.position();
        if (pname == GL_FOG_COLOR) {
            if (params.remaining() < 4) return;
            state().color(params.get(position), params.get(position + 1), params.get(position + 2), params.get(position + 3));
        } else state().parameter(pname, params.get(position));
        info.cancel();
    }

    @Inject(method = "func_187412_c", at = @At("HEAD"), cancellable = true, require = 1)
    private static void facetFog$glFogi(int pname, int param, CallbackInfo info) {
        state().parameter(pname, param);
        info.cancel();
    }

    private static org.soutalab.facet.vulkan.ImmediateFogState state() {
        return org.soutalab.facet.vulkan.ImmediateFogState.current();
    }
}
