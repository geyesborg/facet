package com.rustvulkan;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;

/** Suppression switch for draws Rust already reproduces: while a token is live
 * the vanilla scope masks its framebuffer writes and drops real draw
 * submissions (see {@link GuiCapture#dropping}) — record-only mode, so the
 * work never reaches GL.
 *
 * <p>Tokens: hand, hud, crack, particles, font, weather, selection, border,
 * entities, panorama ({@code -panorama} restores the vanilla skybox through the
 * generic capture path, for comparison), guirects ({@code -guirects} routes
 * {@code Gui} helper rects back through Tessellator capture), sky, clouds,
 * lightmap (method cancels: Rust draws the sky/clouds/lightmap from the
 * camera block, so the vanilla GL work is dead).
 * Scope tokens default to ON while the Rust window presents ({@link
 * NativeRender#ready}): the GL framebuffer is never shown then, so executing
 * captured draws on it is pure waste. Experiment tokens like {@code terrain}
 * (which cancels methods rather than masking draws) stay opt-in.
 *
 * <p>{@code <minecraft>/rustvulkan-vanilla-off.txt} or
 * {@code -Drustvulkan.vanillaOff=a,b} list tokens — a plain name force-enables
 * (including experiments and even while Rust is down, for debugging), a
 * {@code -name} opts that default back out, and {@code *} disables every
 * default at once. */
final class VanillaOff {
    private static final Path FILE = Path.of("rustvulkan-vanilla-off.txt");
    private static volatile Set<String> tokens = parse(
            System.getProperty("rustvulkan.vanillaOff", ""));
    private static long nextPoll;

    /** Suppress-scope categories whose draws Rust reproduces — on by default
     * once the Rust window presents. */
    private static final Set<String> DEFAULT = Set.of(
            "hand", "hud", "crack", "particles", "font", "weather", "selection", "border",
            "entities", "panorama", "guirects", "terrain", "sky", "clouds", "lightmap");

    private VanillaOff() {
    }

    /** Answers per token for one token set and readiness. This runs per draw,
     * state change and render chunk, so it is an identity-compared array (callers
     * pass string literals, which are interned) rather than a hashed map. Replaced
     * wholesale — never mutated in place — so readers on any thread see a
     * consistent snapshot. */
    private record Answers(Set<String> tokens, boolean ready, String[] keys, boolean[] values) {
    }

    private static volatile Answers answers = new Answers(null, false, new String[0], new boolean[0]);
    /** Call-budgeted refresh of the external inputs. {@link #poll()} is already
     * time-gated, so re-reading them every call only pays the clock and the
     * readiness check for nothing — this re-synchronises every few thousand
     * calls instead, on the same order as the poll gate. */
    private static int callsUntilRefresh;
    private static boolean javaDefaults;

    static boolean enabled(String token) {
        Answers cache = answers;
        if (--callsUntilRefresh <= 0) {
            callsUntilRefresh = 4096;
            Set<String> live = poll();
            boolean ready = NativeRender.ready();
            if (cache.tokens != live || cache.ready != ready) {
                cache = new Answers(live, ready, new String[0], new boolean[0]);
                answers = cache;
            }
        }
        // The defaults depend on which renderer presents: answers cached
        // before the Java renderer came up are dropped once.
        boolean javaMode = JavaGpuProbe.active();
        if (javaMode != javaDefaults) {
            javaDefaults = javaMode;
            cache = new Answers(cache.tokens, cache.ready, new String[0], new boolean[0]);
            answers = cache;
        }
        String[] keys = cache.keys;
        for (int i = 0; i < keys.length; i++) {
            if (keys[i] == token) {
                return cache.values[i];
            }
        }
        Set<String> live = cache.tokens;
        boolean ready = cache.ready;
        // With the Java renderer the terrain is vanilla's own chunk compile
        // drawn by JavaTerrain, lit by vanilla's lightmap: the Rust-era
        // "terrain" and "lightmap" cancellations default off and "javaterrain"
        // on. Without this an instance with no token file showed no terrain.
        boolean byDefault = javaMode
                ? token.equals("javaterrain")
                        || DEFAULT.contains(token) && !token.equals("terrain") && !token.equals("lightmap")
                : DEFAULT.contains(token);
        boolean known = live != null && (live.contains(token)
                || !(live.contains("-" + token) || live.contains("*")) && byDefault && ready);
        // Only interned (literal) tokens are cached, so the identity scan stays exact and bounded.
        if (token == token.intern() && keys.length < 64) {
            String[] nextKeys = java.util.Arrays.copyOf(keys, keys.length + 1);
            boolean[] nextValues = java.util.Arrays.copyOf(cache.values, keys.length + 1);
            nextKeys[keys.length] = token;
            nextValues[keys.length] = known;
            answers = new Answers(live, ready, nextKeys, nextValues);
        }
        return known;
    }

    /** The file/property explicitly lists this token — a debugging override
     * that suppresses even without a live capture feed. */
    static boolean explicit(String token) {
        return poll().contains(token);
    }

    private static Set<String> poll() {
        long now = System.currentTimeMillis();
        if (now >= nextPoll) {
            nextPoll = now + 1000;
            try {
                Set<String> read = parse(String.join(",", Files.readAllLines(FILE)));
                // Keep the same instance when unchanged, so cached answers stay valid.
                if (!read.equals(tokens)) {
                    tokens = read;
                }
            } catch (IOException e) {
                // Missing file keeps the current set (property-seeded or last read).
            }
        }
        return tokens;
    }

    private static Set<String> parse(String raw) {
        java.util.Set<String> set = new java.util.HashSet<>();
        for (String token : raw.toLowerCase().split("[,\r\n]+")) {
            String trimmed = token.trim();
            if (!trimmed.isEmpty()) {
                set.add(trimmed);
            }
        }
        return Set.copyOf(set);
    }
}
