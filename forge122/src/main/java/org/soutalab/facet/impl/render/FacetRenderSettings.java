package org.soutalab.facet.impl.render;

import org.soutalab.facet.FacetMod;
import org.soutalab.facet.forge.ui.FacetConfig;
import org.soutalab.facet.impl.render.entity.FacetRenderDistanceTable;
import org.soutalab.facet.impl.render.particle.FacetParticleLightCache;
import org.soutalab.facet.impl.render.particle.FacetParticleSpawnBudget;
import org.soutalab.facet.impl.render.particle.FacetParticleTickPolicy;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The bridge between the settings file and the two render-side controls of issue #429 sections 12 and 13
 * (per-type particle spawn rates, per-type entity draw distances and the element toggles).
 * <p>
 * Both controls are read on hot paths - once per particle spawn, once per entity visibility test - so they
 * keep their own pre-configured instances and never touch the config file from those paths. The instances are
 * re-derived from {@link FacetConfig.ElementsSettings} at most once a second: a settings screen edit is
 * visible to the next second of play without a restart, and the per-call cost stays a few field reads.
 * The clock behind that once-a-second check is itself sampled (see {@link #refreshIfDue()}): these
 * accessors run per particle per render pass, per entity visibility test, per particle spawn and per
 * block-entity render, so an unsampled {@code System.nanoTime()} on every call would cost more than
 * the field reads it guards.
 * <p>
 * The defaults are the vanilla behaviour in both directions (every particle admitted, no entity rule), so a
 * player who never opens the settings screen plays exactly the game they played before this class existed.
 */
public final class FacetRenderSettings {

    /** How long a configured instance is trusted before the settings file is re-read. */
    static final long REFRESH_INTERVAL_NANOS = 1_000_000_000L;

    /**
     * Hot accesses between clock reads in {@link #refreshIfDue()}. The refresh
     * interval is a whole second, so reading the clock on every access buys
     * nothing: the sampled check still re-reads the settings at the first
     * clock read after the interval, at most this many hot accesses later -
     * under a frame in any scene busy enough for the accessors to matter,
     * and bounded by access count rather than time in a quiet one.
     * {@link #invalidate()} bypasses the sampling and forces the next access
     * to re-read, exactly as before.
     */
    static final int CLOCK_CHECK_EVERY_CALLS = 256;

    private static final FacetRenderDistanceTable DISTANCE = new FacetRenderDistanceTable();
    private static final FacetParticleSpawnBudget PARTICLES = new FacetParticleSpawnBudget();
    private static final FacetParticleTickPolicy PARTICLE_TICK_POLICY = new FacetParticleTickPolicy();
    private static final FacetParticleLightCache PARTICLE_LIGHT_CACHE = new FacetParticleLightCache();

    private static long lastRefreshNanos;
    private static boolean configured;
    /** Hot accesses since the last clock read; see {@link #CLOCK_CHECK_EVERY_CALLS}. */
    private static int callsSinceClockCheck;
    private static boolean drawParticles = true;
    private static boolean drawBlockEntities = true;

    private FacetRenderSettings() {
    }

    /** {@return the entity distance table, refreshed from the settings file if a second has passed}. */
    public static FacetRenderDistanceTable distanceTable() {
        refreshIfDue();
        return DISTANCE;
    }

    /** {@return the particle spawn budget, refreshed from the settings file if a second has passed}. */
    public static FacetParticleSpawnBudget particleBudget() {
        refreshIfDue();
        return PARTICLES;
    }

    /** {@return the async particle tick policy, refreshed from the settings file if a second has passed}. */
    public static FacetParticleTickPolicy particleTickPolicy() {
        refreshIfDue();
        return PARTICLE_TICK_POLICY;
    }

    /** {@return the per-tick particle light cache, refreshed from the settings file if a second has passed}. */
    public static FacetParticleLightCache particleLightCache() {
        refreshIfDue();
        return PARTICLE_LIGHT_CACHE;
    }

    /** {@return whether the particle passes should draw (the settings screen's "particles" toggle)}. */
    public static boolean particlesEnabled() {
        refreshIfDue();
        return drawParticles;
    }

    /** {@return whether block entities (TESRs) should draw}. */
    public static boolean blockEntitiesEnabled() {
        refreshIfDue();
        return drawBlockEntities;
    }

    /** Forces the next access to re-read the settings; a settings screen calls this after a save. */
    public static void invalidate() {
        lastRefreshNanos = 0L;
        configured = false;
        callsSinceClockCheck = CLOCK_CHECK_EVERY_CALLS;
    }

    private static void refreshIfDue() {
        if (configured && ++callsSinceClockCheck < CLOCK_CHECK_EVERY_CALLS) {
            return;
        }
        callsSinceClockCheck = 0;
        long now = System.nanoTime();
        if (configured && now - lastRefreshNanos < REFRESH_INTERVAL_NANOS) {
            return;
        }
        lastRefreshNanos = now;
        configured = true;
        FacetConfig current = FacetMod.optionsOrNull();
        if (current != null) {
            current.refreshElementsFromDisk();
        }
        apply(current);
    }

    /**
     * Applies one config snapshot. Package-visible so a test can drive it without a settings file and without
     * waiting for a refresh interval.
     */
    static void apply(FacetConfig config) {
        // An applied snapshot counts as fresh, so an access right after it reads the values just configured
        // rather than triggering a second refresh (a test drives apply() directly).
        configured = true;
        lastRefreshNanos = System.nanoTime();
        callsSinceClockCheck = 0;
        if (config == null || config.elements == null) {
            DISTANCE.configure(true, -1.0, -1.0, Map.of());
            PARTICLES.configure(1.0, Map.of());
            PARTICLE_TICK_POLICY.setAsyncTickEnabled(false);
            PARTICLE_LIGHT_CACHE.setEnabled(true);
            drawParticles = true;
            drawBlockEntities = true;
            return;
        }
        FacetConfig.ElementsSettings elements = config.elements;
        drawParticles = elements.drawParticles;
        drawBlockEntities = elements.drawBlockEntities;
        Map<String, FacetRenderDistanceTable.Rule> rules = new LinkedHashMap<>();
        if (elements.entityMaxDistanceByType != null) {
            for (Map.Entry<String, Double> entry : elements.entityMaxDistanceByType.entrySet()) {
                if (entry.getKey() == null || entry.getValue() == null) {
                    continue;
                }
                // Registry ids are namespace:path and case-insensitive in configuration; a
                // class simple-name fallback keeps its case so distinct mod classes are not
                // folded together. ASCII-only: String.toLowerCase also folds the Kelvin
                // sign to k, so a minecraf\u212a:zombie key landed as the minecraft:zombie
                // rule and culled real zombies instead of missing like any other
                // non-ASCII key spelling.
                String key = asciiTrim(entry.getKey());
                if (key.indexOf(':') >= 0) {
                    key = asciiLower(key);
                }
                rules.put(key,
                        new FacetRenderDistanceTable.Rule(entry.getValue().doubleValue(),
                                elements.entityMaxYDifferenceBlocks));
            }
        }
        DISTANCE.configure(elements.drawEntities, elements.entityMaxDistanceBlocks,
                elements.entityMaxYDifferenceBlocks, rules);

        Map<Integer, Double> rates = new LinkedHashMap<>();
        if (elements.particleSpawnRateByType != null) {
            for (Map.Entry<String, Double> entry : elements.particleSpawnRateByType.entrySet()) {
                if (entry.getKey() == null || entry.getValue() == null) {
                    continue;
                }
                try {
                    rates.put(particleTypeId(asciiTrim(entry.getKey())), entry.getValue());
                } catch (NumberFormatException ignored) {
                    // A key that is not a particle id is a config typo; the default rate still applies to it.
                }
            }
        }
        PARTICLES.configure(elements.particleSpawnRate, rates);
        PARTICLE_TICK_POLICY.setAsyncTickEnabled(elements.asyncParticleTick);
        PARTICLE_LIGHT_CACHE.setEnabled(elements.particleLightCache);
    }

    /**
     * The particle type id a config key names: plain ASCII digits, with a
     * leading {@code -} only before a non-zero value. Bare
     * {@code Integer.parseInt} also accepts a leading {@code +} and
     * non-ASCII digits through {@code Character.digit}, so a {@code +9} or
     * Arabic-Indic/fullwidth digit key landed as the canonical particle
     * rate even though a control-padded key in the same map already misses
     * and a garbled key is ignored as a config typo. Leading zeros,
     * negative ids and the overflow refusal are unchanged.
     */
    private static int particleTypeId(String key) {
        int start = key.startsWith("-") ? 1 : 0;
        boolean nonZero = false;
        for (int i = start; i < key.length(); i++) {
            char c = key.charAt(i);
            if (c < '0' || c > '9') {
                throw new NumberFormatException("Not a particle type id: " + key);
            }
            nonZero |= c != '0';
        }
        if (start == key.length() || (start == 1 && !nonZero)) {
            throw new NumberFormatException("Not a particle type id: " + key);
        }
        return Integer.parseInt(key);
    }

    /** {@return one line for the F3 overlay and the diagnostics dump}. */
    public static String summary() {
        return DISTANCE.summary() + " " + PARTICLES.summary();
    }

    /**
     * Trims ASCII whitespace only. {@code String.trim} also removes every control at or below space, so a
     * control-padded config key would land as the canonical entity rule or particle rate even though key
     * whitespace is ASCII; keeping the pad makes it miss like an em-space pad.
     */
    private static String asciiLower(String text) {
        StringBuilder out = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            out.append(c >= 'A' && c <= 'Z' ? (char) (c + ('a' - 'A')) : c);
        }
        return out.toString();
    }

    private static String asciiTrim(String value) {
        int start = 0;
        int end = value.length();
        while (start < end && isAsciiWhitespace(value.charAt(start))) {
            start++;
        }
        while (end > start && isAsciiWhitespace(value.charAt(end - 1))) {
            end--;
        }
        return value.substring(start, end);
    }

    private static boolean isAsciiWhitespace(char c) {
        return c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == '\u000b' || c == '\f';
    }
}
