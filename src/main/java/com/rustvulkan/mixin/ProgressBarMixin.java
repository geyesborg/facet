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

/** A bar step (both {@code step} overloads end in {@code step(String)}): see {@link ProgressManagerMixin}. */
@Mixin(value = ProgressManager.ProgressBar.class, remap = false)
public abstract class ProgressBarMixin {

    @Inject(method = "step(Ljava/lang/String;)V", at = @At("RETURN"), remap = false)
    private void rustvulkan$step(String message, CallbackInfo ci) {
        LoadingScreen.barStep((ProgressManager.ProgressBar) (Object) this);
    }

}
