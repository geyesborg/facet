package org.soutalab.facet.forge.mixin.core;

import net.minecraftforge.client.GuiIngameForge;
import net.minecraftforge.client.event.RenderGameOverlayEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;

/**
 * Times the in-game HUD overlay for the frame's pass split (plan §0.227).
 * <p>
 * The target is <b>Forge's</b> {@code GuiIngameForge}, not vanilla's {@code GuiIngame}: measured, the HUD class in a
 * Cleanroom client is the Forge one, and its {@code func_175180_a} overrides vanilla's without calling {@code super},
 * so a hook on the base class never fires and the pass reads 0.0 ms while the HUD is plainly in the frame. That is
 * exactly the kind of silent zero the pass split exists to make visible.
 * <p>
 * The user's capture puts {@code gui} at a constant ~13.7 ms per frame - about half the median frame - and it does not
 * grow in the spike frames, which makes it a constant tax rather than a spike source. Bracketing it here is what lets
 * our own legs say whether that holds for the build we are measuring.
 */
@Mixin(GuiIngameForge.class)
public abstract class GuiIngameMixin {

    private long facet$guiHeadNanos;

    @Inject(method = "func_175180_a", at = @At("HEAD"), require = 0)
    private void facet$guiTimedBegin(float partialTicks,
            org.spongepowered.asm.mixin.injection.callback.CallbackInfo info) {
        org.soutalab.facet.vulkan.FramePassTimings.begin("gui");
        org.soutalab.facet.vulkan.FrameBudgetTimings.renderStageBracketBegin(
                org.soutalab.facet.vulkan.FrameBudgetTimings.RENDER_BRACKET_GUI);
        this.facet$guiHeadNanos = System.nanoTime();
        org.soutalab.facet.forge.hud.HudCacheController.INSTANCE.frameHead();
        if (org.soutalab.facet.vulkan.GuiTexTrace.ENABLED) {
            // The GUI texture trace's window: the overlay call itself is the boundary the
            // trace records inside, so the HUD's bind sequence is captured whole.
            org.soutalab.facet.vulkan.GuiTexTrace.windowBegin();
        }
    }

    /**
     * HUD cache Post(ALL) seat (ruling 2026-12-07, plan B-revised): {@code GuiIngameForge.post}
     * is the single private funnel that posts every {@code RenderGameOverlayEvent} to the bus.
     * On a HIT frame the {@code ALL} post is cancelled here, before the bus runs, so Post(ALL)
     * listeners (Xaero et al.) are truly skipped - no Java CPU, no self-FBO switching, no GPU
     * draw. On any other frame {@code beforePostAll()} fixes the back-face redirect direction
     * immediately before the listeners run. {@code RenderGameOverlayEvent.Post} is not
     * {@code @Cancelable}, so this mixin seat is the only place the skip is possible.
     */
    @Inject(method = "post", at = @At("HEAD"), cancellable = true, remap = false, require = 0)
    private void facet$hudCachePostAll(RenderGameOverlayEvent.ElementType type,
            org.spongepowered.asm.mixin.injection.callback.CallbackInfo info) {
        if (type != RenderGameOverlayEvent.ElementType.ALL) {
            return;
        }
        if (org.soutalab.facet.forge.hud.HudCacheController.INSTANCE.shouldSkipPostAll()) {
            info.cancel();
        } else {
            org.soutalab.facet.forge.hud.HudCacheController.INSTANCE.beforePostAll();
        }
    }

    @Inject(method = "func_175180_a", at = @At("RETURN"), require = 0)
    private void facet$guiTimedEnd(float partialTicks,
            org.spongepowered.asm.mixin.injection.callback.CallbackInfo info) {
        org.soutalab.facet.vulkan.FrameBudgetTimings.renderStageBracketEnd(
                org.soutalab.facet.vulkan.FrameBudgetTimings.RENDER_BRACKET_GUI);
        // The post-world rest glue's HUD-tail bracket (q-facet-v040-1770, issue
        // #1654): everything this hook runs after the GUI bracket closes - the
        // pass-timing close, the HUD cache's frame end and the texture trace's
        // window close - sits inside the tail instrument's post-world span with
        // no bracket of its own, so its CPU filed as unnamed glue.
        org.soutalab.facet.vulkan.FrameBudgetTimings.glueBracketBegin(
                org.soutalab.facet.vulkan.FrameBudgetTimings.GLUE_BRACKET_HUD_TAIL);
        try {
            org.soutalab.facet.vulkan.FramePassTimings.end("gui");
            org.soutalab.facet.forge.hud.HudCacheController.INSTANCE.frameEnd(
                    System.nanoTime() - this.facet$guiHeadNanos);
            if (org.soutalab.facet.vulkan.GuiTexTrace.ENABLED) {
                org.soutalab.facet.vulkan.GuiTexTrace.windowEnd();
            }
        } finally {
            org.soutalab.facet.vulkan.FrameBudgetTimings.glueBracketEnd(
                    org.soutalab.facet.vulkan.FrameBudgetTimings.GLUE_BRACKET_HUD_TAIL);
        }
    }
}
