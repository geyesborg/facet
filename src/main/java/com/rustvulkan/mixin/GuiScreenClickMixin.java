/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan.mixin;

import com.rustvulkan.JavaPerf;

import net.minecraft.client.gui.GuiScreen;

import org.lwjgl.input.Mouse;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Click latency measurement: marks the moment a screen handles a mouse press,
 * so {@link JavaPerf} can report how long the next presented frame took. */
@Mixin(GuiScreen.class)
public abstract class GuiScreenClickMixin {
    @Inject(method = "handleMouseInput", at = @At("HEAD"))
    private void rvClickSeen(CallbackInfo ci) {
        if (Mouse.getEventButton() >= 0 && Mouse.getEventButtonState()) {
            JavaPerf.click(Mouse.getEventNanoseconds());
        }
    }
}
