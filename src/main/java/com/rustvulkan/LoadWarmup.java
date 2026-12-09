/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan;

import com.rustvulkan.javagpu.Warmup;

import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Loads, ahead of use, the classes earlier sessions only loaded when something
 * was first opened or seen (a screen, a renderer, the world-join path). The
 * class transformer chain makes a first load slow enough to feel as a late
 * click. Runs on the client thread in slices of a couple of milliseconds per
 * frame once the main menu is up, so nothing stalls; classes are loaded, not
 * initialised, so no mod code runs early.
 */
final class LoadWarmup {
    private static final long SLICE_NANOS = 2_000_000L;
    private static final Set<String> LAZY = ConcurrentHashMap.newKeySet();
    private static List<String> pending;
    private static int next;
    private static int loaded;
    private static long spentNanos;
    private static boolean armed;

    private LoadWarmup() {
    }

    /** Once per game frame, client thread. The first call is the first frame
     * after loading. */
    static void frame() {
        if (!armed) {
            armed = true;
            pending = Warmup.classes();
            // From here on every class load is a lazy one worth remembering.
            GlTransform.recordLoads(LAZY);
        }
        if (pending == null) {
            return;
        }
        long began = System.nanoTime();
        ClassLoader loader = LoadWarmup.class.getClassLoader();
        while (next < pending.size() && System.nanoTime() - began < SLICE_NANOS) {
            String name = pending.get(next++);
            try {
                Class.forName(name, false, loader);
                loaded++;
            } catch (Throwable gone) {
                // Removed with its mod, or not loadable on this side.
                Warmup.classGone(name);
            }
        }
        spentNanos += System.nanoTime() - began;
        if (next >= pending.size()) {
            if (!pending.isEmpty()) {
                System.err.println("[rustvulkan] warm-up: " + loaded + " of " + pending.size()
                        + " classes preloaded in " + spentNanos / 1_000_000 + " ms");
            }
            pending = null;
        }
    }

    /** A few times a minute: move what was loaded lazily into the saved list. */
    static void save() {
        if (!LAZY.isEmpty()) {
            for (String name : LAZY) {
                Warmup.classLoaded(name);
            }
            LAZY.clear();
        }
        Warmup.saveIfDirty();
    }
}
