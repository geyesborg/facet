package org.soutalab.celtium.forge.mixin.features.options;

import net.minecraftforge.client.GuiIngameForge;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.soutalab.celtium.FacetMod;

@Mixin(GuiIngameForge.class)
public class MixinGuiIngameForge {
    @Redirect(method = {"renderGameOverlay", "func_175180_a"}, at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Minecraft;func_71375_t()Z"))
    private boolean celeritas$redirectVignette() {
        return FacetMod.options().quality.enableVignette;
    }
}