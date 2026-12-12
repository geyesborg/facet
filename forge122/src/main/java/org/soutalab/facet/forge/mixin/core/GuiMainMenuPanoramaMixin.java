package org.soutalab.facet.forge.mixin.core;

import net.minecraft.client.gui.GuiMainMenu;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Call site for the native panorama gate (#1609 step 2): evaluates
 * {@code PanoramaNativeWiring} at the head of the vanilla main menu's
 * {@code drawScreen}.
 *
 * <p>The inject never cancels and never alters the frame: on any decline or
 * skip — which, until a production Vulkan sink is bound, is every frame —
 * vanilla's draw proceeds and the capture path produces the menu exactly as
 * today. CustomMainMenu / FancyMenu / modpack menus are not the exact
 * {@code GuiMainMenu} class, so this mixin does not even apply to them; the
 * gate's identity check is a second, independent guard for the same contract.
 * {@code require = 0} keeps a mapping drift from breaking menu startup: the
 * wiring is an optimisation seat, never a load-bearing hook.
 */
@Mixin(GuiMainMenu.class)
public abstract class GuiMainMenuPanoramaMixin {

    @Inject(method = "func_73863_a", at = @At("HEAD"), require = 0)
    private void facet$panoramaNativeGate(int mouseX, int mouseY, float partialTicks,
                                          CallbackInfo info) {
        org.soutalab.facet.forge.nativecomp.PanoramaNativeWiring
                .onMainMenuDraw((net.minecraft.client.gui.GuiScreen) (Object) this);
    }
}
