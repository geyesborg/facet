/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan.mixin;

import com.rustvulkan.LoadingScreen;

import net.minecraftforge.fml.client.SplashProgress;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** The native loading screen replaces Forge's splash. Forge's own "disabled"
 * mode is the supported way to stand it down — no splash thread, shared GL
 * context, or {@code Display.sync} loop; {@code pause/resume/finish} no-op — so
 * only the {@code enabled} read is redirected (the user's config is not
 * rewritten). In that mode Forge's {@code confirm} would auto-accept, so the
 * prompt is shown and answered through the native screen instead. */
@Mixin(value = SplashProgress.class, remap = false)
public abstract class SplashProgressMixin {

    @Shadow(remap = false)
    private static boolean getBool(String name, boolean def) {
        throw new AssertionError();
    }

    @Redirect(method = "start", remap = false, at = @At(value = "INVOKE", ordinal = 0, remap = false,
            target = "Lnet/minecraftforge/fml/client/SplashProgress;getBool(Ljava/lang/String;Z)Z"))
    private static boolean rustvulkan$enabled(String name, boolean def) {
        return !LoadingScreen.ownsSplash() && getBool(name, def);
    }

    @Inject(method = "confirm", at = @At("HEAD"), cancellable = true, remap = false)
    private static void rustvulkan$confirm(String warning, String prompt, CallbackInfoReturnable<Boolean> cir) {
        if (LoadingScreen.ownsSplash()) {
            cir.setReturnValue(LoadingScreen.confirm(warning, prompt));
        }
    }

}
