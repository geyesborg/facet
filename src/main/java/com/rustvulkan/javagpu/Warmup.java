/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan.javagpu;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * What the last sessions needed on first use, so this one can prepare it while
 * the game loads instead of in the middle of a click:
 * <ul>
 * <li>GPU pipeline variants, by family and state key. A variant is compiled
 * the first time a draw needs that blend/depth state; the keys seen before are
 * compiled at start-up.</li>
 * <li>Classes the game loaded lazily after start-up (a screen's class the
 * first time it is opened, a renderer the first time it is seen). They are
 * loaded, not initialised, in small slices once the main menu is up.</li>
 * </ul>
 * Nothing here is specific to vanilla: the lists are whatever this
 * installation, with its mods, actually used. Stored in
 * {@code config/rustvulkan-warmup.txt}; deleting the file only costs the
 * warm-up. Client thread, except {@link #cold} counters which are plain
 * statistics.
 */
public final class Warmup {
    /** Bump when a pipeline family's key encoding changes: old keys are dropped. */
    private static final String HEADER = "rustvulkan-warmup 1";
    private static final int MAX_CLASSES = 6000;
    private static final Path FILE = Paths.get("config", "rustvulkan-warmup.txt");

    private static final Set<String> PIPELINES = new LinkedHashSet<>();
    private static final Set<String> CLASSES = new LinkedHashSet<>();
    private static boolean loaded;
    private static boolean dirty;

    /** First-use work since start-up: counts and client-thread nanoseconds. */
    public static int coldPipelines;
    public static long coldPipelineNanos;
    public static int coldTextures;
    public static long coldTextureNanos;

    private Warmup() {
    }

    private static void load() {
        if (loaded) {
            return;
        }
        loaded = true;
        try {
            List<String> lines = Files.readAllLines(FILE, StandardCharsets.UTF_8);
            if (lines.isEmpty() || !lines.get(0).equals(HEADER)) {
                return;
            }
            for (String line : lines) {
                if (line.startsWith("pipeline ")) {
                    PIPELINES.add(line.substring(9));
                } else if (line.startsWith("class ") && CLASSES.size() < MAX_CLASSES) {
                    CLASSES.add(line.substring(6));
                }
            }
        } catch (IOException | RuntimeException absent) {
            // First run, or an unreadable file: nothing to warm.
        }
    }

    /** The state keys {@code family} compiled in earlier sessions. */
    public static long[] pipelineKeys(String family) {
        load();
        String prefix = family + " ";
        List<Long> keys = new ArrayList<>();
        for (String entry : PIPELINES) {
            if (entry.startsWith(prefix)) {
                try {
                    keys.add(Long.parseLong(entry.substring(prefix.length())));
                } catch (NumberFormatException malformed) {
                    // skipped
                }
            }
        }
        long[] out = new long[keys.size()];
        for (int i = 0; i < out.length; i++) {
            out[i] = keys.get(i);
        }
        return out;
    }

    /** {@code family} compiled the variant for {@code key}, taking {@code nanos}. */
    public static void pipelineCreated(String family, long key, long nanos) {
        load();
        coldPipelines++;
        coldPipelineNanos += nanos;
        if (PIPELINES.add(family + " " + key)) {
            dirty = true;
        }
    }

    /** A texture was read back and uploaded on first use. */
    public static void textureCaptured(long nanos) {
        coldTextures++;
        coldTextureNanos += nanos;
    }

    /** Classes loaded lazily in earlier sessions, oldest first. */
    public static List<String> classes() {
        load();
        return new ArrayList<>(CLASSES);
    }

    /** {@code name} was loaded lazily this session. */
    public static void classLoaded(String name) {
        load();
        if (CLASSES.size() < MAX_CLASSES && CLASSES.add(name)) {
            dirty = true;
        }
    }

    /** {@code name} can no longer be loaded (a mod was removed): forget it. */
    public static void classGone(String name) {
        if (CLASSES.remove(name)) {
            dirty = true;
        }
    }

    /** Writes the lists when they changed. Called a few times a minute. */
    public static void saveIfDirty() {
        if (!dirty) {
            return;
        }
        dirty = false;
        List<String> lines = new ArrayList<>(PIPELINES.size() + CLASSES.size() + 1);
        lines.add(HEADER);
        for (String entry : PIPELINES) {
            lines.add("pipeline " + entry);
        }
        for (String entry : CLASSES) {
            lines.add("class " + entry);
        }
        try {
            Files.createDirectories(FILE.getParent());
            Path temp = FILE.resolveSibling(FILE.getFileName() + ".tmp");
            Files.write(temp, lines, StandardCharsets.UTF_8);
            Files.move(temp, FILE, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException | RuntimeException unwritable) {
            // The warm-up list is an optimisation: losing it is harmless.
        }
    }
}
