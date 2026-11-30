package org.soutalab.facet.forge.mixin.features.render.tileentity;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.renderer.tileentity.TileEntityRendererDispatcher;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityPiston;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * The dispatcher's {@code World#getCombinedLight} call in {@code render} is deliberately not
 * wrapped here (item 378, addon connection surface ledger II-4): the per-tick light cache answers
 * inside {@code getCombinedLight} itself (the funnel), so wrapping the call site only made this an
 * instruction point addons could no longer reliably inject on.
 */
@Mixin(TileEntityRendererDispatcher.class)
public class TileEntityRenderDispatcherMixin {
    /**
     * The {@code blockEntities} world section (diagnosis T1-1 (1e)): every batch a
     * special renderer submits is a block entity draw, whether the renderer draws
     * immediately inside {@code render} or buffers into the batch {@code drawBatch}
     * flushes - so both seats carry the bracket, and the Lane 2 capture seat can
     * classify the draw as a TESR instead of an entity. The bracket is a depth
     * counter beside the timed passes, answerable with the timings off, on the
     * same rule as the other world sections. {@code render}'s SRG name is
     * resolved from the SRG table (func_180546_a); {@code drawBatch} is a Forge
     * method and keeps its name in both environments.
     */
    @Inject(method = {"render(Lnet/minecraft/tileentity/TileEntity;FI)V",
            "func_180546_a(Lnet/minecraft/tileentity/TileEntity;FI)V"}, at = @At("HEAD"), require = 0)
    private void facet$blockEntitiesBegin(TileEntity tileEntity, float partialTicks,
            int destroyStage, CallbackInfo info) {
        org.soutalab.facet.vulkan.FramePassTimings.begin("blockEntities");
    }

    @Inject(method = {"render(Lnet/minecraft/tileentity/TileEntity;FI)V",
            "func_180546_a(Lnet/minecraft/tileentity/TileEntity;FI)V"}, at = @At("RETURN"), require = 0)
    private void facet$blockEntitiesEnd(TileEntity tileEntity, float partialTicks,
            int destroyStage, CallbackInfo info) {
        org.soutalab.facet.vulkan.FramePassTimings.end("blockEntities");
    }

    @Inject(method = "drawBatch(I)V", at = @At("HEAD"), require = 0)
    private void facet$blockEntitiesBatchBegin(int pass, CallbackInfo info) {
        org.soutalab.facet.vulkan.FramePassTimings.begin("blockEntities");
    }

    @Inject(method = "drawBatch(I)V", at = @At("RETURN"), require = 0)
    private void facet$blockEntitiesBatchEnd(int pass, CallbackInfo info) {
        org.soutalab.facet.vulkan.FramePassTimings.end("blockEntities");
    }

    /**
     * @author embeddedt
     * @reason Allow some invalid TEs to still be rendered. Modern vanilla
     * versions do this for all TEs, but we cannot do that here as mods may rely on their TESR not being invoked
     * when the TE is invalid.
     */
    @WrapOperation(method = "getRenderer(Lnet/minecraft/tileentity/TileEntity;)Lnet/minecraft/client/renderer/tileentity/TileEntitySpecialRenderer;", at = @At(value = "INVOKE", target = "Lnet/minecraft/tileentity/TileEntity;isInvalid()Z"))
    private boolean allowSomeInvalidTESRs(TileEntity te, Operation<Boolean> original) {
        if (te instanceof TileEntityPiston) {
            // Pistons invalidate their TE before the chunk renderer has finished the chunk update
            return false;
        }
        return original.call(te);
    }
}
