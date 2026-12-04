/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan.mixin;

import com.cleanroommc.client.sdl.Window;
import com.rustvulkan.GlStub;
import com.rustvulkan.NativeRender;
import com.rustvulkan.RustVulkanMod;
import com.rustvulkan.RustWindowBridge;

import net.minecraft.client.Minecraft;
import net.minecraft.client.settings.GameSettings;

import java.util.Queue;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Frame limit while Rust renders. Vanilla caps menus at a fixed 30 fps (a power
 * saving for GL-drawn menus); here menus run at the monitor's refresh rate (or
 * Max Framerate, if lower). VSync caps in-game at the refresh rate too: vanilla
 * gets that from its blocking buffer swap, but the hidden GL window never swaps,
 * so without the cap Java would render thousands of frames nobody presents.
 */
@Mixin(Minecraft.class)
public abstract class MinecraftMixin {

    /** GL-less: Cleanroom's SDL window is built hidden and without an OpenGL context;
     * LWJGL binds the native software GL instead ({@link GlStub}). */
    @Redirect(method = "init", require = 0, at = @At(value = "INVOKE", remap = false,
            target = "Lcom/cleanroommc/client/sdl/Window$Builder;openGL()Lcom/cleanroommc/client/sdl/Window$Builder;"))
    private Window.Builder rustvulkan$noGlContext(Window.Builder builder) {
        if (GlStub.REQUESTED && NativeRender.ready()) {
            GlStub.install();
            return builder.hidden();
        }
        return builder.openGL();
    }

    @Inject(method = "getLimitFramerate", at = @At("HEAD"), cancellable = true)
    private void rustvulkan$framerate(CallbackInfoReturnable<Integer> cir) {
        if (!NativeRender.ready()) {
            return;
        }
        Minecraft mc = (Minecraft) (Object) this;
        GameSettings settings = mc.gameSettings;
        int limit = settings.limitFramerate;
        // Menus (no world, a screen open) never draw faster than the monitor shows,
        // VSync or not: there, frames above the refresh rate are pure waste. In-game
        // they still lower input latency, so VSync off keeps Max Framerate there.
        boolean menu = mc.world == null && mc.currentScreen != null;
        if (settings.enableVsync || menu) {
            // The Rust window's monitor: the GL display mode is the hidden window's,
            // which doesn't reflect the monitor actually presenting.
            int refresh = RustWindowBridge.monitorRefresh();
            limit = Math.min(limit, refresh > 0 ? refresh : 60);
        }
        cir.setReturnValue(limit);
    }

    /** Cap on {@code runGameLoop}'s scheduled-task drain per frame: vanilla polls
     * until the queue is empty, so a join's chunk-data flood reads hundreds of
     * chunks in one frame and starves ticks, input and rendering for seconds —
     * that's the "can't move" window. Report the queue as spent once the budget
     * is gone; leftovers keep their FIFO slots and resume next frame, so packet
     * order is untouched and the loop keeps ticking while the world streams. */
    private static final long SCHEDULED_DRAIN_NANOS = 6_000_000L;
    private long scheduledDrainDeadline = -1L;

    @Redirect(method = "runGameLoop", require = 0, at = @At(value = "INVOKE",
            target = "Ljava/util/Queue;isEmpty()Z"))
    private boolean rustvulkan$boundedScheduledDrain(Queue<?> queue) {
        if (queue.isEmpty()) {
            scheduledDrainDeadline = -1L;
            return true;
        }
        long now = System.nanoTime();
        if (scheduledDrainDeadline < 0L) {
            // First poll of a new drain pass: always run at least one task.
            scheduledDrainDeadline = now + SCHEDULED_DRAIN_NANOS;
            return false;
        }
        if (now > scheduledDrainDeadline) {
            // Budget spent — report empty for this frame and re-arm next pass.
            scheduledDrainDeadline = -1L;
            return true;
        }
        return false;
    }

    /** Catchup ticks during the join flood: each tick can burn the 25 ms load
     * budget on the section drain, so vanilla's ten-per-frame compounds into
     * ~250 ms frames. While the backlog is deep, run two — the sim falls behind
     * wall-clock for a few seconds instead of the renderer starving. */
    @Redirect(method = "runGameLoop", require = 0, at = @At(value = "INVOKE",
            target = "Ljava/lang/Math;min(II)I"))
    private int rustvulkan$boundedCatchup(int a, int b) {
        return Math.min(RustVulkanMod.deepBacklog() ? 2 : a, b);
    }

    /** Vanilla's explicit full GC at the end of every {@code loadWorld}: a
     * 56-120 ms stop-the-world pause on joins and dimension changes, landing
     * right before the new world's first frame. Keep it only on world exit
     * ({@code world == null}), where it reclaims the old world behind the menu. */
    @Redirect(method = "loadWorld(Lnet/minecraft/client/multiplayer/WorldClient;Ljava/lang/String;)V",
            at = @At(value = "INVOKE", target = "Ljava/lang/System;gc()V"))
    private void rustvulkan$loadWorldGc() {
        if (((Minecraft) (Object) this).world == null) {
            System.gc();
        }
    }

}
