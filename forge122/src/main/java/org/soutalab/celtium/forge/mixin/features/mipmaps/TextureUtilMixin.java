package org.soutalab.celtium.forge.mixin.features.mipmaps;

import net.minecraft.client.renderer.texture.TextureUtil;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;

import static org.soutalab.celtium.forge.util.MipmapHelper.weightedAverageColor;

// Priority far below the default 1000, as in every mixin class that carries an
// @Overwrite: a foreign body-anchor injection into an overwritten method only
// prepares when the injector's priority is strictly greater than the priority
// the overwrite merged with (Mixin's merged-priority gate), so overwriting
// mixins sit low and default-priority mods keep their injection points. The
// shape is pinned by OverwritePriorityContractTest; the reasoning is in
// COMPAT-FP2-MIXIN-DESIGN-2026-11-30.
@Mixin(value = TextureUtil.class, priority = 100)
public class TextureUtilMixin {
    /**
     * @author coderbot
     * @reason replace the vanilla blending function with our improved function
     */
    @Overwrite
    private static int blendColors(int one, int two, int three, int four, boolean checkAlpha) {
        // First blend horizontally, then blend vertically.
        //
        // This works well for the case where our change is the most impactful (grass side overlays)
        return weightedAverageColor(weightedAverageColor(one, two), weightedAverageColor(three, four));
    }
}
