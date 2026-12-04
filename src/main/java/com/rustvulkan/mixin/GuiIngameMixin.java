/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan.mixin;

import net.minecraft.client.gui.GuiIngame;

import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(GuiIngame.class)
public abstract class GuiIngameMixin {

    private long rvVignetteAt = -1L;

    // Vanilla eases prevVignetteBrightness 1% toward the eye-brightness target
    // once per render frame — a ~1.7 s response designed around 60 fps. At our
    // frame rate it converges in under a frame, so every light-level wobble at
    // the eye becomes an instant full-screen edge-darkening pulse. Recovers the
    // target from vanilla's one-step result and applies the same approach at
    // 60 wall-clock steps/s (a hitch still can't bank unbounded catch-up).
    @Redirect(method = "renderVignette", at = @At(value = "FIELD",
            target = "Lnet/minecraft/client/gui/GuiIngame;prevVignetteBrightness:F",
            opcode = Opcodes.PUTFIELD))
    private void rustvulkan$retimeVignette(GuiIngame self, float vanillaNext) {
        float prev = self.prevVignetteBrightness;
        float target = prev + (vanillaNext - prev) / 0.01f;
        long now = System.nanoTime();
        double steps = rvVignetteAt < 0 ? 0.0
                : Math.min((now - rvVignetteAt) * 1e-9 * 60.0, 60.0);
        self.prevVignetteBrightness = prev + (target - prev) * (float) (1.0 - Math.pow(0.99, steps));
        rvVignetteAt = now;
    }
}
