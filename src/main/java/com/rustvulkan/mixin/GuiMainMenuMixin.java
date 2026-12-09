/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan.mixin;

import com.rustvulkan.GuiCapture;

import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.gui.GuiScreen;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The vanilla main-menu skybox is drawn natively: Rust renders the cube and
 * blur passes, so the eight GL passes, the texture copy and the readback are
 * skipped. {@link GuiCapture#panorama} decides; anything it declines (mod
 * subclasses, swapped faces, no live feed) runs vanilla through generic capture. */
@Mixin(GuiMainMenu.class)
public abstract class GuiMainMenuMixin {

    @Inject(method = "renderSkybox", at = @At("HEAD"), cancellable = true)
    private void rustvulkan$skybox(int mouseX, int mouseY, float partialTicks, CallbackInfo ci) {
        GuiScreen screen = (GuiScreen) (Object) this;
        float timer = ((GuiMainMenuAccessor) (Object) this).rvPanoramaTimer();
        // Both renderers are asked: each records its own panorama for this frame.
        boolean rust = GuiCapture.panorama(screen, timer, screen.width, screen.height,
                GuiMainMenuAccessor.rvPanoramaPaths());
        boolean java = com.rustvulkan.JavaPanorama.replace(timer, screen.width, screen.height,
                GuiMainMenuAccessor.rvPanoramaPaths());
        if (rust || java) {
            ci.cancel();
        }
    }

}
