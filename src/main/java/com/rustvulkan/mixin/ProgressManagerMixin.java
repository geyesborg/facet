/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan.mixin;

import com.rustvulkan.LoadingScreen;

import net.minecraftforge.fml.common.ProgressManager;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Pushes Forge's progress bars to the native loading screen as they change,
 * instead of it polling them. Hooks the methods directly: Cleanroom's single
 * {@code ProgressManager.setListener} slot belongs to its taskbar progress. */
@Mixin(value = ProgressManager.class, remap = false)
public abstract class ProgressManagerMixin {

    // Vanilla Forge builds the bar in the 3-arg overload; Cleanroom delegates
    // from it to a 4-arg one. Both are hooked; the mirror dedupes by identity.
    @Inject(method = "push(Ljava/lang/String;IZ)Lnet/minecraftforge/fml/common/ProgressManager$ProgressBar;",
            at = @At("RETURN"), remap = false)
    private static void rustvulkan$push(String title, int steps, boolean timeEachStep,
            CallbackInfoReturnable<ProgressManager.ProgressBar> cir) {
        LoadingScreen.barPush(cir.getReturnValue());
    }

    @Inject(method = "push(Ljava/lang/String;IZLjava/lang/Object;)Lnet/minecraftforge/fml/common/ProgressManager$ProgressBar;",
            at = @At("RETURN"), remap = false, require = 0)
    private static void rustvulkan$pushTagged(String title, int steps, boolean timeEachStep, Object phaseTag,
            CallbackInfoReturnable<ProgressManager.ProgressBar> cir) {
        LoadingScreen.barPush(cir.getReturnValue());
    }

    @Inject(method = "pop", at = @At("RETURN"), remap = false)
    private static void rustvulkan$pop(ProgressManager.ProgressBar bar, CallbackInfo ci) {
        LoadingScreen.barPop(bar);
    }

}
