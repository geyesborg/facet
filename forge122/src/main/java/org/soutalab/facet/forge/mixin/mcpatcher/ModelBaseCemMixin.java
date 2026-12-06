package org.soutalab.facet.forge.mixin.mcpatcher;

import net.minecraft.client.model.ModelBase;
import org.soutalab.facet.forge.mcpatcher.CemRenderRuntime;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * CEM layer propagation seat (SHADOW-Q0036 contract rows 5/6, q-facet-shadow-0037
 * residual): {@link ModelBase#setModelAttributes(ModelBase)} is the vanilla contract
 * point where a layer model receives the main model's three attributes
 * (swingProgress / isRiding / isChild) before the layer renders. When the main model was
 * driven by a CEM program, the driven per-part pose is propagated to the layer model at
 * the same point (see {@link CemRenderRuntime#propagateToLayer}); when it was not, this
 * injection is a no-op and the vanilla copy stands alone.
 */
@Mixin(ModelBase.class)
public abstract class ModelBaseCemMixin {

    @Inject(method = "setModelAttributes(Lnet/minecraft/client/model/ModelBase;)V",
            at = @At("TAIL"), require = 1)
    private void facet$cemPropagateToLayer(ModelBase mainModel, CallbackInfo ci) {
        CemRenderRuntime.propagateToLayer(mainModel, (ModelBase) (Object) this);
    }
}
