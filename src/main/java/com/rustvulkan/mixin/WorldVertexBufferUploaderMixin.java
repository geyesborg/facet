package com.rustvulkan.mixin;

import com.rustvulkan.EntityCapture;
import com.rustvulkan.GuiCapture;
import com.rustvulkan.ShadowCapture;

import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.WorldVertexBufferUploader;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(WorldVertexBufferUploader.class)
public abstract class WorldVertexBufferUploaderMixin {
    /** Every BufferBuilder draw converges here: Tessellator.draw() delegates to it,
     * and Forge's TileEntityRendererDispatcher.drawBatch (the FastTESR batch) plus
     * direct uploader users call it straight. Capturing here sees the finished —
     * possibly ForgeHooksClient-swapped/re-sorted — buffer and covers draws the
     * Tessellator hook could not. GUI capture stays at Tessellator.draw HEAD —
     * GuiQuadCapture write-backs must precede finishDrawing; this hook sees them
     * appended. */
    @Inject(method = "draw", at = @At("HEAD"))
    private void rv$onDraw(net.minecraft.client.renderer.BufferBuilder buffer, CallbackInfo ci) {
        if (!EntityCapture.inTessDraw() && Boolean.getBoolean("rustvulkan.batchcapture")) {
            EntityCapture.onDraw(buffer);
        } else if (!EntityCapture.inTessDraw()) {
            EntityCapture.onUploaderDraw(buffer);
        }
    }

    /** Any pending shadow suppression is bounded to the draw that captured it. */
    @Inject(method = "draw", at = @At("RETURN"))
    private void rv$afterDraw(net.minecraft.client.renderer.BufferBuilder buffer, CallbackInfo ci) {
        ShadowCapture.afterDraw();
    }

    /** Redirect only the actual glDrawArrays inside draw(): preDraw/postDraw hooks,
     * buffer.reset and the Tessellator itself are untouched. The redirect returns
     * control to vanilla immediately when a successfully captured replaced-body
     * shadow asked to skip this one call, or when a vanilla-off scope already
     * masks the framebuffer — a skipped draw is invisible either way, but the
     * skipped submission is the win. */
    @Redirect(method = "draw", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/GlStateManager;glDrawArrays(III)V"))
    private void rv$draw(int mode, int first, int count) {
        if (!ShadowCapture.consumeSuppression() && !GuiCapture.dropping()) {
            GlStateManager.glDrawArrays(mode, first, count);
        }
    }
}
