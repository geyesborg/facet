package org.soutalab.facet.forge.mixin.core;

import net.minecraft.client.renderer.GlStateManager;
import org.soutalab.facet.forge.VanillaStateRecord;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.nio.FloatBuffer;

/**
 * Vanilla fog setters terminate at the native owner; direct mod GL uses the compatibility adapter.
 * <p>
 * Final-form Step 2 routes the values at the single {@code RenderStateTable} as well, under the same two
 * probes as {@code GlStateManagerMixin}: in parity mode the table write follows the owner's; in single-table
 * mode the values land only in the table. The R-105 feed census is not fog state - it counts that this
 * injection fired - so the {@code noteFeed*} calls run in every mode.
 */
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
        if (org.soutalab.facet.vulkan.lane2.RenderStateTable.SINGLE_TABLE) {
            table().setFogEnabled(true);
        } else {
            state.enabled(true);
                    }
        // The vanilla body is cancelled in every mode, so its field write is too: record
        // outside the branch, like every other fog setter below.
        VanillaStateRecord.fog(true);
        info.cancel();
    }

    @Inject(method = "func_179106_n", at = @At("HEAD"), cancellable = true, require = 1)
    private static void facetFog$disableFog(CallbackInfo info) {
        org.soutalab.facet.vulkan.ImmediateFogState state = state();
        state.noteFeedDisable();
        if (org.soutalab.facet.vulkan.lane2.RenderStateTable.SINGLE_TABLE) {
            table().setFogEnabled(false);
        } else {
            state.enabled(false);
                    }
        // The vanilla body is cancelled in every mode, so its field write is too: record
        // outside the branch, like every other fog setter below.
        VanillaStateRecord.fog(false);
        info.cancel();
    }

    @Inject(method = "func_179093_d", at = @At("HEAD"), cancellable = true, require = 1)
    private static void facetFog$setFogMode(int glMode, CallbackInfo info) {
        parameter(0x0B65, glMode);
        VanillaStateRecord.fogMode(glMode);
        info.cancel();
    }

    @Inject(method = "func_179095_a", at = @At("HEAD"), cancellable = true, require = 1)
    private static void facetFog$setFogDensity(float density, CallbackInfo info) {
        parameter(0x0B62, density);
        VanillaStateRecord.fogDensity(density);
        info.cancel();
    }

    @Inject(method = "func_179102_b", at = @At("HEAD"), cancellable = true, require = 1)
    private static void facetFog$setFogStart(float start, CallbackInfo info) {
        parameter(0x0B63, start);
        VanillaStateRecord.fogStart(start);
        info.cancel();
    }

    @Inject(method = "func_179153_c", at = @At("HEAD"), cancellable = true, require = 1)
    private static void facetFog$setFogEnd(float end, CallbackInfo info) {
        parameter(0x0B64, end);
        VanillaStateRecord.fogEnd(end);
        info.cancel();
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
            float r = params.get(position);
            float g = params.get(position + 1);
            float b = params.get(position + 2);
            float a = params.get(position + 3);
            if (org.soutalab.facet.vulkan.lane2.RenderStateTable.SINGLE_TABLE) {
                table().setFogColor(r, g, b, a);
            } else {
                state().color(r, g, b, a);
                            }
        } else parameter(pname, params.get(position));
        info.cancel();
    }

    @Inject(method = "func_187412_c", at = @At("HEAD"), cancellable = true, require = 1)
    private static void facetFog$glFogi(int pname, int param, CallbackInfo info) {
        parameter(pname, param);
        info.cancel();
    }

    /** One fog parameter by pname, routed by the Step 2 mode in force (see the class doc). */
    private static void parameter(int pname, float value) {
        if (org.soutalab.facet.vulkan.lane2.RenderStateTable.SINGLE_TABLE) {
            table().setFogParameter(pname, value);
            return;
        }
        state().parameter(pname, value);
            }

    private static org.soutalab.facet.vulkan.ImmediateFogState state() {
        return org.soutalab.facet.vulkan.ImmediateFogState.current();
    }

    private static org.soutalab.facet.vulkan.lane2.RenderStateTable table() {
        return org.soutalab.facet.vulkan.lane2.RenderStateTable.current();
    }
}
