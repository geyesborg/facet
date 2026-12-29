package org.soutalab.facet.forge.mixin.features.textures;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.soutalab.facet.impl.extensions.SpriteExtension;
import org.soutalab.facet.impl.render.terrain.sprite.SpriteActivityWindow;

@Mixin(TextureAtlasSprite.class)
public abstract class TextureAtlasSpriteMixin implements SpriteExtension {
    /**
     * The activity deadline this sprite's last mark stamped (#3366 slice 1):
     * active while the animation pass counter has not passed it, instead of
     * a consume-once flag the first catch-up tick cleared.
     */
    @Unique
    private int facet$activityDeadline = SpriteActivityWindow.expiredDeadline();

    @Unique
    private int facet$animGeneration = 0;

    @Override
    public void celeritas$markActive() {
        this.facet$activityDeadline = SpriteActivityWindow.stamp();
    }

    @Override
    public boolean celeritas$shouldUpdate() {
        return SpriteActivityWindow.isActive(this.facet$activityDeadline);
    }

    @Override
    public int facet$animationGeneration() {
        return this.facet$animGeneration;
    }

    @Inject(method = { "func_94219_l", "updateAnimation" }, at = @At("RETURN"), require = 0)
    private void facet$advanceAnimationGeneration(CallbackInfo ci) {
        this.facet$animGeneration++;
    }

    @ModifyReturnValue(method = { "getMinU", "getInterpolatedU" }, at = @At("RETURN"))
    private float markActiveWhenGettingCoords(float original) {
        this.facet$activityDeadline = SpriteActivityWindow.stamp();
        return original;
    }
}
