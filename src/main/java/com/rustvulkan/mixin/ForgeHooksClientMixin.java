package com.rustvulkan.mixin;

import com.rustvulkan.GuiCapture;

import net.minecraft.client.gui.GuiScreen;
import net.minecraftforge.client.ForgeHooksClient;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Retained screen: Forge's {@code drawScreen} (the draw events plus the
 * screen's own code) runs at the display's refresh rate; the frames between
 * replay the GUI commands Rust kept from the last run. */
@Mixin(value = ForgeHooksClient.class, remap = false)
public abstract class ForgeHooksClientMixin {
    @Inject(method = "drawScreen", at = @At("HEAD"), cancellable = true)
    private static void rustvulkan$screenBegin(GuiScreen screen, int mouseX, int mouseY, float partialTicks,
            CallbackInfo ci) {
        if (GuiCapture.screenBegin(screen, mouseX, mouseY)) {
            ci.cancel();
        }
    }

    @Inject(method = "drawScreen", at = @At("RETURN"))
    private static void rustvulkan$screenEnd(GuiScreen screen, int mouseX, int mouseY, float partialTicks,
            CallbackInfo ci) {
        GuiCapture.screenEnd();
    }
}
