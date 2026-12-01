package org.soutalab.facet.forge.mixin.features.options;

import net.minecraft.client.renderer.ItemRenderer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.soutalab.facet.forge.ui.ShaderPackAccess;

/**
 * The pack's {@code underwaterOverlay} directive at its vanilla seat:
 * {@code ItemRenderer.renderWaterOverlayTexture} draws the fullscreen water
 * texture while the player's eyes are underwater, from {@code renderOverlays}
 * (called by the entity renderer's frame update, outside the world pass - so
 * the overlay is never part of the Lane 2 capture and its gate lives here, not
 * in the pack windows). A pack that declares {@code underwaterOverlay=false}
 * (both yardstick packs do) renders its own underwater treatment in its
 * programs; the vanilla texture on top of it is the double overlay the
 * directive exists to prevent. No active pack, or a pack that keeps the
 * overlay, leaves the vanilla draw untouched.
 * <p>
 * {@code require = 0} and a swallowed failure, like every other directive
 * gate in this package: a build without the method must degrade to vanilla
 * behavior, never to a client that will not start.
 */
@Mixin(ItemRenderer.class)
public class MixinItemRendererUnderwaterOverlay {

    @Inject(method = {"renderWaterOverlayTexture", "func_78448_c"}, at = @At("HEAD"),
            cancellable = true, require = 0)
    private void facet$gateUnderwaterOverlay(float partialTicks, CallbackInfo info) {
        try {
            org.soutalab.facet.shader.shaderpack.PackDirectives directives =
                    ShaderPackAccess.activePackDirectives();
            if (directives != null && !directives.underwaterOverlay()) {
                info.cancel();
            }
        } catch (RuntimeException | LinkageError ignored) {
            // A directive gate must never break the frame the game is drawing.
        }
    }
}
