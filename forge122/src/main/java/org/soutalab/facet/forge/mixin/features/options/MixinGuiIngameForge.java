package org.soutalab.facet.forge.mixin.features.options;

import net.minecraftforge.client.GuiIngameForge;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.soutalab.facet.FacetMod;
import org.soutalab.facet.forge.ui.ShaderPackAccess;

@Mixin(GuiIngameForge.class)
public class MixinGuiIngameForge {
    /**
     * The vignette gate: Facet's own video option, and - while a pack is
     * active - the pack's {@code vignette} directive on top of it. The
     * directive's retained value is the pack's word: a pack that declares
     * {@code vignette=false} (both yardstick packs do) draws its own vignette
     * in its final pass, and the vanilla overlay on top of it is the double
     * vignette the directive exists to prevent. No active pack leaves the
     * option alone in charge, exactly as before the directive was wired.
     */
    @Redirect(method = {"renderGameOverlay", "func_175180_a"}, at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Minecraft;func_71375_t()Z"))
    private boolean celeritas$redirectVignette() {
        if (!FacetMod.options().quality.enableVignette) {
            return false;
        }
        org.soutalab.facet.shader.shaderpack.PackDirectives directives =
                ShaderPackAccess.activePackDirectives();
        return directives == null || directives.vignette();
    }
}
