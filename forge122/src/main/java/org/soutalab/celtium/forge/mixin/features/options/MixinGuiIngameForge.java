package org.soutalab.celtium.forge.mixin.features.options;

import net.minecraftforge.client.GuiIngameForge;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.taumc.celeritas.CeleritasVintage;

@Mixin(GuiIngameForge.class)
public class MixinGuiIngameForge {
    @Redirect(method = {"renderGameOverlay", "func_175180_a"}, at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Minecraft;func_71375_t()Z"))
    private boolean celeritas$redirectVignette() {
        return CeleritasVintage.options().quality.enableVignette;
    }
}