/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan;

import net.minecraft.client.Minecraft;

/**
 * Dev-only accounting of client-thread time spent inside the capture hooks, so the
 * renderer's cost to the game's frame rate is measured rather than guessed. Enabled by
 * {@code logFps=true} in {@code rustvulkan-dev.properties}; every hook is a single
 * boolean test otherwise. Client thread only.
 */
final class CaptureTimer {

    static boolean enabled;

    private static final long WINDOW_NANOS = 10_000_000_000L;
    private static long guiNanos, guiCalls, entityNanos, entityCalls, partNanos, partCalls, endNanos, endCalls, frames, nextLog;

    private CaptureTimer() {
    }

    static long start() {
        return enabled ? System.nanoTime() : 0L;
    }

    static void gui(long start) {
        if (start != 0L) {
            guiNanos += System.nanoTime() - start;
            guiCalls++;
        }
    }

    static void entity(long start) {
        if (start != 0L) {
            entityNanos += System.nanoTime() - start;
            entityCalls++;
        }
    }

    static void modelPart(long start) {
        if (start != 0L) {
            partNanos += System.nanoTime() - start;
            partCalls++;
        }
    }

    static void modelEnd(long start) {
        if (start != 0L) {
            endNanos += System.nanoTime() - start;
            endCalls++;
        }
    }

    /** Render-tick END: logs one line per window, then resets. */
    static void frame() {
        if (!enabled) {
            return;
        }
        frames++;
        long now = System.nanoTime();
        if (nextLog == 0L) {
            nextLog = now + WINDOW_NANOS;
            return;
        }
        if (now < nextLog) {
            return;
        }
        double perFrame = 1.0e-6 / frames;
        RustVulkanMod.LOGGER.info("capture cost: fps {}, gui {} calls/frame {} ms/frame, entity {} calls/frame {} ms/frame,"
                + " model parts {} calls/frame {} ms/frame, ends {} calls/frame {} ms/frame,"
                + " screen {} redraws of {} frames ({})",
                Minecraft.getDebugFPS(),
                String.format(java.util.Locale.ROOT, "%.0f", (double) guiCalls / frames),
                String.format(java.util.Locale.ROOT, "%.2f", guiNanos * perFrame),
                String.format(java.util.Locale.ROOT, "%.0f", (double) entityCalls / frames),
                String.format(java.util.Locale.ROOT, "%.2f", entityNanos * perFrame),
                String.format(java.util.Locale.ROOT, "%.0f", (double) partCalls / frames),
                String.format(java.util.Locale.ROOT, "%.2f", partNanos * perFrame),
                String.format(java.util.Locale.ROOT, "%.0f", (double) endCalls / frames),
                String.format(java.util.Locale.ROOT, "%.2f", endNanos * perFrame),
                GuiCapture.takeScreenRedraws(), frames, GuiCapture.screenState());
        guiNanos = guiCalls = entityNanos = entityCalls = partNanos = partCalls = endNanos = endCalls = frames = 0;
        nextLog = now + WINDOW_NANOS;
    }
}
