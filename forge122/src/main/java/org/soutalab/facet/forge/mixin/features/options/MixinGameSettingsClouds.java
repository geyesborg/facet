package org.soutalab.facet.forge.mixin.features.options;

import net.minecraft.client.settings.GameSettings;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.soutalab.facet.forge.ui.ShaderPackAccess;

/**
 * The pack's {@code clouds} directive at its vanilla seat: the grammar's
 * meaning is the video-settings clouds option itself, overridden by the pack
 * while the pack is active ("Sets the clouds option ... this setting
 * overrides the user controlled setting if set" - the shaders.properties
 * reference). {@code GameSettings.shouldRenderClouds} is the single read
 * every cloud decision flows through - the entity renderer calls it to
 * decide whether clouds render at all, and {@code RenderGlobal.renderClouds}
 * calls it again to pick the fast (flat) or fancy (3D) form - so substituting
 * the pack's value here makes the game render the clouds the pack declared
 * into the world pass, where the Lane 2 capture takes them like any other
 * cloud draw. A pack that leaves {@code clouds} undeclared (the DEFAULT
 * setting) does not override the user's option at all.
 * <p>
 * The window side carries the other half of {@code clouds=off}: a cloud draw
 * that still reaches the capture (a mod's own cloud rendering, which does not
 * read this setting) is consumed as skipped there, so off means no vanilla
 * clouds in the pack frame either way.
 * <p>
 * {@code require = 0} and a swallowed failure, like every other directive
 * gate in this package: a build without the method must degrade to vanilla
 * behavior, never to a client that will not start.
 */
@Mixin(GameSettings.class)
public class MixinGameSettingsClouds {

    @Inject(method = {"shouldRenderClouds", "func_181147_e"}, at = @At("HEAD"),
            cancellable = true, require = 0)
    private void facet$packCloudOverride(CallbackInfoReturnable<Integer> info) {
        try {
            org.soutalab.facet.shader.shaderpack.PackDirectives directives =
                    ShaderPackAccess.activePackDirectives();
            if (directives == null) {
                return;
            }
            // The vanilla option's own values: 0 off, 1 fast, 2 fancy.
            switch (directives.getCloudSetting()) {
                case OFF -> info.setReturnValue(0);
                case FAST -> info.setReturnValue(1);
                case FANCY -> info.setReturnValue(2);
                case DEFAULT -> {
                    // Undeclared: the user's own setting stands.
                }
            }
        } catch (RuntimeException | LinkageError ignored) {
            // A directive gate must never break the frame the game is drawing.
        }
    }
}
