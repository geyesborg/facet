/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.geyesborg.rustvulkan.mixin;

import com.cleanroommc.client.sdl.Window;
import com.geyesborg.rustvulkan.NativeRender;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Redirects presentation: when the native renderer is live, Vulkan presents instead of the GL swap. */
@Mixin(Window.class)
public abstract class WindowMixin {

    @Inject(method = "swapBuffers", at = @At("HEAD"), cancellable = true)
    private void rustvulkan$presentWithVulkan(CallbackInfoReturnable<Window> cir) {
        Window self = (Window) (Object) this;
        if (NativeRender.frame(self.pixelWidth(), self.pixelHeight())) {
            cir.setReturnValue(self);
        }
    }

}
