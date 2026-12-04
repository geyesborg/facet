package com.rustvulkan.mixin;

import com.rustvulkan.NativeRender;

import net.minecraft.client.renderer.OpenGlHelper;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** While the native renderer owns the visible window the GL context only
 * feeds capture. VBO support is reported per scope: inside captured
 * world-space windows (entity pass, Forge world-immediate events) mods get the
 * fast retained-mesh path — uploads land once and replays are call records.
 * Outside those scopes (terrain, sky) VBOs stay off so vanilla keeps display
 * lists and chunk worker-thread uploads never churn the retained tables. */
@Mixin(OpenGlHelper.class)
public abstract class OpenGlHelperMixin {

    /** Set once the native renderer has run this session. Chunks built while
     * capture was active have no per-layer VBOs, so a later {@link
     * NativeRender#ready()} drop must not restore the game's real setting —
     * the vanilla upload path would then dereference the null slots. */
    private static boolean captureLatched;

    @Inject(method = "useVbo", at = @At("HEAD"), cancellable = true)
    private static void rv$vboOnlyInCaptureScope(CallbackInfoReturnable<Boolean> cir) {
        if (NativeRender.ready()) {
            captureLatched = true;
        }
        if (captureLatched) {
            // Native dead or dying: outside capture scopes this answers false, so
            // chunk construction and upload consistently take display lists.
            cir.setReturnValue(com.rustvulkan.EntityCapture.vboScope() || com.rustvulkan.JavaTerrain.enabled());
        }
    }
}
