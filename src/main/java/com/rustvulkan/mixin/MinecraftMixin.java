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
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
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
        // With the Java renderer the same holds for any open screen, in a
        // world too (inventory, pause, chat): a screen is redrawn once per
        // refresh at most, so looping faster behind it shows nothing new.
        // Only free play with no screen keeps Max Framerate with VSync off.
        boolean menu = mc.currentScreen != null
                && (mc.world == null || com.rustvulkan.JavaGpuProbe.active());
        if (settings.enableVsync || menu) {
            // The Rust window's monitor: the GL display mode is the hidden window's,
            // which doesn't reflect the monitor actually presenting. With the
            // Java renderer the Rust window is never shown and reports nothing:
            // menus were then capped at the 60 fps fallback on any monitor.
            int refresh = com.rustvulkan.JavaGpuProbe.active() ? com.rustvulkan.GuiCapture.displayRefresh()
                    : RustWindowBridge.monitorRefresh();
            limit = Math.min(limit, refresh > 0 ? refresh : 60);
        }
        cir.setReturnValue(limit);
    }

    private static final boolean FRAME_INPUT =
            !"false".equalsIgnoreCase(System.getProperty("rustvulkan.frameInput"));

    /** Screen input every frame instead of every tick. Vanilla only reads the
     * mouse and keyboard queues for an open screen inside {@code runTick}, 20
     * times a second: a click waits up to 50 ms before the screen even sees
     * it, on top of the frame that then shows the result. The same call, on
     * the same thread, with the same events in the same order, runs here
     * before each frame is drawn; the tick's own call then finds the queues
     * already empty. Ticking ({@code updateScreen}) is untouched.
     * {@code -Drustvulkan.frameInput=false} restores vanilla's timing. */
    @Inject(method = "runGameLoop", require = 0, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/EntityRenderer;updateCameraAndRender(FJ)V"))
    private void rvFrameInput(CallbackInfo ci) {
        Minecraft mc = (Minecraft) (Object) this;
        net.minecraft.client.gui.GuiScreen screen = mc.currentScreen;
        if (!FRAME_INPUT || screen == null || !com.rustvulkan.JavaGpuProbe.active()) {
            return;
        }
        try {
            screen.handleInput();
        } catch (Throwable t) {
            // Same report vanilla's tick-time call produces.
            net.minecraft.crash.CrashReport report = net.minecraft.crash.CrashReport.makeCrashReport(t,
                    "Updating screen events");
            report.makeCategory("Affected screen").addCrashSection("Screen name", screen.getClass().getName());
            throw new net.minecraft.util.ReportedException(report);
        }
    }

    /** Vanilla copies its main framebuffer to the window at the end of every
     * loop pass. With the Java renderer there is no such framebuffer to copy
     * (the frame is presented from the renderer's own target), and the call
     * was a few dozen stubbed GL calls plus a Tessellator draw, tens of
     * thousands of times a second between frames. */
    @Redirect(method = "runGameLoop", require = 0, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/shader/Framebuffer;framebufferRender(II)V"))
    private void rvMainBlit(net.minecraft.client.shader.Framebuffer framebuffer, int width, int height) {
        if (!com.rustvulkan.JavaGpuProbe.active()) {
            framebuffer.framebufferRender(width, height);
        }
    }

    private static final boolean PACE = !"false".equalsIgnoreCase(System.getProperty("rustvulkan.pace"));
    @org.spongepowered.asm.mixin.Unique
    private boolean rvSkippedRender;
    @org.spongepowered.asm.mixin.Unique
    private long rvLastRenderNanos;

    /** Frame pacing for the Java renderer. A frame is presented at most once
     * per display refresh; the game loop runs much faster than that, and every
     * loop iteration in between used to render the whole world and HUD and
     * then throw the result away. Now the world is only rendered in the
     * iteration whose frame will be presented: it starts as late as possible
     * with the newest input and goes straight to the screen (lower latency,
     * even present intervals), and the iterations in between only tick, pump
     * input and poll. Vanilla's own switch for "no world render this
     * iteration" ({@code skipRenderWorld}, used during loading) is what turns
     * the render off, so Forge's render-tick events fire for rendered frames
     * only. {@code -Drustvulkan.pace=false} restores a render every iteration. */
    @Inject(method = "runGameLoop", require = 0, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/GlStateManager;enableTexture2D()V"))
    private void rvPaceFrame(CallbackInfo ci) {
        Minecraft mc = (Minecraft) (Object) this;
        rvSkippedRender = false;
        if (!PACE || mc.skipRenderWorld || !com.rustvulkan.JavaGpuProbe.active()) {
            com.rustvulkan.GuiCapture.frameDue(false);
            return;
        }
        long interval = com.rustvulkan.GuiCapture.redrawIntervalNanos();
        long now = System.nanoTime();
        // When vanilla itself limits the loop to the refresh rate or below
        // (VSync on, any open screen, a Max Framerate setting), every pass is
        // a frame: gating those against a second clock at the same rate
        // dropped a few frames a second, each one a doubled interval.
        int limit = mc.getLimitFramerate();
        if (interval > 0 && limit < net.minecraft.client.settings.GameSettings.Options.FRAMERATE_LIMIT.getValueMax()
                && (long) limit * interval <= 1_050_000_000L) {
            rvLastRenderNanos = now;
            com.rustvulkan.GuiCapture.frameDue(true);
            com.rustvulkan.JavaPerf.frameStarted(now);
            return;
        }
        // A pass that arrives a little early still renders (the cadence below
        // keeps the average exact), so a loop limited to just above the
        // refresh rate does not skip on timer jitter.
        long gate = interval - interval / 16;
        if (interval > 0 && now - rvLastRenderNanos < gate) {
            mc.skipRenderWorld = true;
            rvSkippedRender = true;
            com.rustvulkan.GuiCapture.frameDue(false);
            rvIdle(gate - (now - rvLastRenderNanos), now);
            return;
        }
        // Keep the cadence exact (no drift against the display) unless the
        // loop fell behind by more than a frame.
        rvLastRenderNanos = interval > 0 && now - rvLastRenderNanos < 2 * interval
                ? rvLastRenderNanos + interval : now;
        com.rustvulkan.GuiCapture.frameDue(true);
        com.rustvulkan.JavaPerf.frameStarted(now);
    }

    private static final boolean PACE_SLEEP =
            !"false".equalsIgnoreCase(System.getProperty("rustvulkan.pace.sleep"));
    /** How early to wake before the next frame is due: follows the oversleep
     * the OS timer actually shows, so the frame still starts on time. */
    @org.spongepowered.asm.mixin.Unique
    private long rvSleepMargin = 500_000L;
    @org.spongepowered.asm.mixin.Unique
    private boolean rvTasksPending;
    @org.spongepowered.asm.mixin.Unique
    private boolean rvSleepWarm;

    /** Between two frames the loop has nothing to do but wait. Spinning held a
     * whole core at 100 % (over a hundred thousand empty passes a second);
     * instead the thread sleeps until shortly before the next frame is due and
     * only spins the last stretch. Input is pumped after the sleep, at the end
     * of this pass, so the frame still samples fresh input. No sleep while
     * scheduled tasks are waiting (a join's chunk flood) or the terrain
     * backlog is deep: then the passes in between are doing real work.
     * {@code -Drustvulkan.pace.sleep=false} keeps spinning. */
    @org.spongepowered.asm.mixin.Unique
    private void rvIdle(long remaining, long now) {
        if (!PACE_SLEEP || rvTasksPending || RustVulkanMod.deepBacklog()) {
            return;
        }
        if (!rvSleepWarm) {
            // The first call sets the timer up (library lookup, handles): not
            // a measurement of how late the timer wakes.
            rvSleepWarm = true;
            com.rustvulkan.JavaPerf.idle(1);
            return;
        }
        long want = remaining - rvSleepMargin;
        if (want < 200_000L) {
            // Too close to the frame to sleep. A margin widened by one late
            // wake-up relaxes again here, or it would never sleep again.
            rvSleepMargin -= (rvSleepMargin - 200_000L) / 4096;
            return;
        }
        if (!com.rustvulkan.JavaPerf.idle(want)) {
            return;
        }
        long over = System.nanoTime() - now - want;
        com.rustvulkan.JavaPerf.overslept(over);
        // Wake margin: twice the oversleep just seen, decaying slowly towards
        // the floor, so one late wake-up widens it at once.
        long target = Math.max(200_000L, Math.min(3_000_000L, over * 2 + 100_000L));
        rvSleepMargin = target > rvSleepMargin ? target : rvSleepMargin - (rvSleepMargin - target) / 64;
    }

    @Inject(method = "runGameLoop", require = 0, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/shader/Framebuffer;unbindFramebuffer()V"))
    private void rvPaceFrameEnd(CallbackInfo ci) {
        if (rvSkippedRender) {
            rvSkippedRender = false;
            ((Minecraft) (Object) this).skipRenderWorld = false;
            // Vanilla counts every loop pass as a frame. A pass that rendered
            // nothing is not one: F3 and Minecraft.getDebugFPS() report the
            // frames actually rendered.
            MinecraftAccessor counter = (MinecraftAccessor) this;
            counter.rvFpsCounter(counter.rvFpsCounter() - 1);
        }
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
            rvTasksPending = false;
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
            rvTasksPending = true;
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
