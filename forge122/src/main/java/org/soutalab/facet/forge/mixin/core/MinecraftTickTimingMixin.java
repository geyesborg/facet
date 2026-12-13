package org.soutalab.facet.forge.mixin.core;

import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.soutalab.facet.impl.profile.GameLoopTiming;

/**
 * Times the client tick, head to return, for the (g) comparison's unattributed per-frame time.
 * <p>
 * The renderer's own instruments bracket rendering, not the client loop: the comparison leg left ~17.4 ms of a
 * 38.7 ms interval outside every bracket, and this scene runs 1.11 world ticks per frame, so the tick is the first
 * candidate and had no instrument at all. See {@link GameLoopTiming} for what it measures and what it does not.
 * <p>
 * {@code require = 0} on purpose: a configuration where this method has a different shape must not fail to start the
 * game over a diagnostic - the counter simply stays at zero, which the report says.
 */
@Mixin(Minecraft.class)
public abstract class MinecraftTickTimingMixin {

    @Inject(method = {"runTick", "func_71407_l"}, at = @At("HEAD"), require = 0)
    private void facet$tickStarted(CallbackInfo ci) {
        // The tail correlation instrument (FrameTailTimings) snapshots the tick's wall / CPU /
        // GC state at this same head hook, so a tail frame's row can carry the preceding
        // tick's own parts; it gates itself on its own arming and counts only world ticks,
        // like the tick split below.
        org.soutalab.facet.vulkan.FrameTailTimings.tickStarted(
                net.minecraft.client.Minecraft.getMinecraft().world != null);
        GameLoopTiming.tickStarted();
        // The tick split (TickTimings): the tick runs between frames, so the frame brackets cannot see it, and the
        // paired KPI's largest Facet-specific difference is inside this span. A tick without a world (the title
        // screen) is not counted, so the window's tick numbers mean what the fixture's worldTicks mean.
        org.soutalab.facet.vulkan.TickTimings.beginTick(
                net.minecraft.client.Minecraft.getMinecraft().world != null);
    }

    @Inject(method = {"runTick", "func_71407_l"}, at = @At("RETURN"), require = 0)
    private void facet$tickEnded(CallbackInfo ci) {
        org.soutalab.facet.vulkan.TickTimings.endTick();
        org.soutalab.facet.vulkan.FrameTailTimings.tickEnded();
        GameLoopTiming.tickEnded();
    }
}
