package org.soutalab.facet.forge.mixin.core.model;

import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.block.model.ModelBakery;
import net.minecraft.client.renderer.block.model.ModelBlock;
import net.minecraft.client.renderer.block.model.ModelRotation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.soutalab.facet.impl.model.ModelPhaseTrace;

/**
 * Item 338a instrument: the itemVariants bracket (parent of the nested itemModels phase in
 * {@link ModelLoaderPhaseMixin}) and {@code bakeModel} calls on the vanilla ModelBlock path,
 * which feed the same bake accumulation as the Forge {@code IModel.bake} loop.
 *
 * <p>The {@code bakeModel} hooks name both mapping forms: it is a vanilla method and the production jar
 * carries only {@code func_177578_a}, so the MCP name reaches it only through the environment remapping.
 * They originally carried {@code remap = false}, which disabled that remapping and left them silently
 * unbound in production - the phase lines never appeared there (BUG-HUNT-15, BH15-2). The pair is pinned
 * by {@code DualFormHookNamesTest}.
 */
@Mixin(ModelBakery.class)
public class ModelBakeryPhaseMixin {
    @Inject(method = "func_177577_b", at = @At("HEAD"), require = 0)
    private void facet$itemVariantsBegin(CallbackInfo ci) {
        ModelPhaseTrace.itemVariantsBegin();
    }

    @Inject(method = "func_177577_b", at = @At("RETURN"), require = 0)
    private void facet$itemVariantsEnd(CallbackInfo ci) {
        ModelPhaseTrace.itemVariantsEnd();
    }

    @Inject(method = {"bakeModel", "func_177578_a"}, at = @At("HEAD"), require = 0)
    private void facet$bakeModelBegin(ModelBlock model, ModelRotation transform, boolean uvLock,
            CallbackInfoReturnable<IBakedModel> cir) {
        ModelPhaseTrace.bakeCallBegin();
    }

    @Inject(method = {"bakeModel", "func_177578_a"}, at = @At("RETURN"), require = 0)
    private void facet$bakeModelEnd(ModelBlock model, ModelRotation transform, boolean uvLock,
            CallbackInfoReturnable<IBakedModel> cir) {
        ModelPhaseTrace.bakeCallEnd();
    }
}
