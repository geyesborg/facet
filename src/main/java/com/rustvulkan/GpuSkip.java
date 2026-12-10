/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan;

import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/**
 * Measurement aid, off unless {@code -Drustvulkan.gpu.timeSubmit=true}: parts
 * of the frame named in {@code rustvulkan-gpu-skip.txt} (comma separated, read
 * once a second) are not drawn, so the GPU time of each part can be found by
 * leaving it out while the game runs. Names: world, sky, clouds, entities,
 * terrain, particles, weather, wmesh, hand, gui.
 */
final class GpuSkip {
    private static volatile Set<String> names = Collections.emptySet();
    private static long nextRead;
    static boolean enabled;

    private GpuSkip() {
    }

    static boolean is(String name) {
        return enabled && names.contains(name);
    }

    static void poll() {
        if (!enabled) {
            return;
        }
        long now = System.nanoTime();
        if (now < nextRead) {
            return;
        }
        nextRead = now + 1_000_000_000L;
        Set<String> read = new HashSet<>();
        try {
            for (String part : new String(Files.readAllBytes(Paths.get("rustvulkan-gpu-skip.txt"))).split("[,\s]+")) {
                if (!part.isEmpty()) {
                    read.add(part);
                }
            }
        } catch (java.io.IOException | RuntimeException absent) {
            // nothing skipped
        }
        if (!read.equals(names)) {
            names = read;
            System.err.println("[rustvulkan] gpu skip: " + read);
        }
    }
}
