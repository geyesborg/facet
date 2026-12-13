package org.soutalab.facet.forge.mixin.core;

import net.minecraft.client.renderer.texture.AbstractTexture;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Creation half of the class-identity texture instrument (#1608, q-facet-v040-1664;
 * see {@code TextureIdentityLog} for the design).
 * <p>
 * The hook is the {@code AbstractTexture} constructor itself, so it fires for every
 * subclass instance - including {@code journeymap.client.texture.RegionTexture},
 * whose {@code getGlTextureId} override means a hook on that method would never see
 * it, and whose upload may never fire at all. Identity here is the concrete class
 * of {@code this} plus its identity hash: recorded at the moment the object exists,
 * with no inference from any upload shape.
 */
@Mixin(AbstractTexture.class)
public class AbstractTextureIdentityMixin {

    @Inject(method = "<init>", at = @At("TAIL"), require = 0)
    private void facet$noteTextureIdentity(CallbackInfo info) {
        try {
            if (org.soutalab.facet.glcompat.backend.TextureIdentityLog.enabled()) {
                org.soutalab.facet.glcompat.backend.TextureIdentityLog.noteCreated(
                        this.getClass().getName(), System.identityHashCode(this));
            }
        } catch (Throwable ignored) {
            // House rule for texture hooks: a bookkeeping hint must never break a texture.
        }
    }
}
