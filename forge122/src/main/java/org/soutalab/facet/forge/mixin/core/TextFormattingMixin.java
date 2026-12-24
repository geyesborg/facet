package org.soutalab.facet.forge.mixin.core;

import net.minecraft.util.text.TextFormatting;
import org.soutalab.facet.forge.text.FormattingCodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Returns a text without formatting codes as it is, instead of running the stripping regex over it.
 * <p>
 * {@code RenderLivingBase.applyRotations} strips every living entity's name every frame to look for the two names
 * that turn a mob upside down. With 168 plain mobs in view the regex matchers were about 9% of the render thread's
 * allocation. {@code Matcher.replaceAll} already hands back the same string when nothing matches, so callers see no
 * difference.
 */
@Mixin(TextFormatting.class)
public class TextFormattingMixin {
    @Inject(method = "func_110646_a", at = @At("HEAD"), cancellable = true, require = 0)
    private static void facet$skipStripWithoutCodes(String text, CallbackInfoReturnable<String> cir) {
        if (FormattingCodes.hasNone(text)) {
            cir.setReturnValue(text);
        }
    }
}
