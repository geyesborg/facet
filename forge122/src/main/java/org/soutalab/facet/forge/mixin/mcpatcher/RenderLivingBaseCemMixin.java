package org.soutalab.facet.forge.mixin.mcpatcher;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.model.ModelBase;
import net.minecraft.client.renderer.entity.RenderLivingBase;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import org.soutalab.facet.forge.mcpatcher.CemRenderRuntime;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * CEM render replacement seat (issue #429 §7 / D1 follow-up, SHADOW-Q0020 item A, seat design
 * option 1): wraps the {@code ModelBase.render} invocation inside
 * {@code RenderLivingBase.renderModel} so a loaded CEM program can drive the vanilla model's
 * part transforms for this frame before the original render runs. Entities whose kind has no
 * adapter or no loaded program pass through untouched (the wrap is a no-op then).
 */
@Mixin(RenderLivingBase.class)
public abstract class RenderLivingBaseCemMixin {

    @WrapOperation(
            method = "renderModel(Lnet/minecraft/entity/EntityLivingBase;FFFFFF)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/model/ModelBase;render(Lnet/minecraft/entity/Entity;FFFFFF)V"),
            require = 1)
    private void facet$cemRender(ModelBase model, Entity entity, float limbSwing,
            float limbSwingAmount, float ageInTicks, float netHeadYaw, float headPitch,
            float scaleFactor, Operation<Void> original) {
        if (entity instanceof EntityLivingBase living) {
            CemRenderRuntime.apply(model, living, limbSwing, limbSwingAmount, ageInTicks,
                    netHeadYaw, headPitch, scaleFactor);
        }
        original.call(model, entity, limbSwing, limbSwingAmount, ageInTicks, netHeadYaw,
                headPitch, scaleFactor);
    }
}
