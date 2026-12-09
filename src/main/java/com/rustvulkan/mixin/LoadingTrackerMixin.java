/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan.mixin;

import com.cleanroommc.client.sdl.Window;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Cleanroom mirrors loading progress on the Windows taskbar button, in 10,000
 * steps, with one update per step: {@code LoadingTracker} declares a 100 ms
 * debounce ({@code TASKBAR_UPDATE_DEBOUNCE_NANOS}) but never applies it. Each
 * update is two synchronous cross-process calls into Explorer
 * ({@code ITaskbarList3::SetProgressState} + {@code SetProgressValue} through
 * SDL), fired from the client thread in bursts of hundreds per second while
 * textures and models load: Explorer spends the load repainting the button and
 * the desktop stops answering clicks.
 *
 * <p>This applies the debounce Cleanroom meant to have: at most one determinate
 * update per 100 ms. State changes and the final 100 % always go through. A
 * Cleanroom bug, guarded here until it is fixed there; optional everywhere
 * ({@code require = 0}), so builds without the tracker are unaffected.
 */
@Mixin(targets = "com.cleanroommc.client.LoadingTracker", remap = false)
public abstract class LoadingTrackerMixin {
    @Unique
    private static long rvLastProgressNanos;
    @Unique
    private static int rvPassed;
    @Unique
    private static int rvDropped;

    @Inject(method = "setWindowProgress", at = @At("HEAD"), cancellable = true, require = 0, remap = false)
    private static void rvDebounceTaskbar(Window.Progress state, float value, CallbackInfo ci) {
        if (state != Window.Progress.NORMAL || value >= 1.0F) {
            if (value >= 1.0F && rvPassed + rvDropped > 0) {
                // Once per load: how much the debounce held back.
                System.err.println("[rustvulkan] taskbar progress updates: sent=" + rvPassed
                        + " debounced=" + rvDropped);
                rvPassed = 0;
                rvDropped = 0;
            }
            return;
        }
        long now = System.nanoTime();
        if (now - rvLastProgressNanos < 100_000_000L) {
            rvDropped++;
            ci.cancel();
        } else {
            rvLastProgressNanos = now;
            rvPassed++;
        }
    }
}
