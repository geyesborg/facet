package org.soutalab.facet.core.mcpatcher;

import java.util.List;
import java.util.Objects;

/**
 * Pure evaluation functions for Custom Sky layers (issue #429 §7 / D5).
 *
 * <p>Implements both the MCPatcher Better Skies profile (cosine fade,
 * {@code 1 - rainStrength} weather weight, continuous {@code worldTime},
 * simple {@code celestialAngle * 360 * speed} rotation) and the OptiFine G5
 * profile (night/days gates, biome+height AND position weight with
 * {@link SkySmoothState} smoothing, normalized clear/rain/thunder weights,
 * piecewise-linear integer-tick fade, and non-integer speed day-continuity
 * correction).</p>
 */
public final class SkyEvaluator {

    public static final float MIN_VISIBLE_BRIGHTNESS = 1e-4f;

    private SkyEvaluator() {
    }

    /** Evaluated per-frame draw parameters for one sky layer. */
    public record Evaluation(boolean visible, float brightness, float rotationDegrees) {
        public static final Evaluation INACTIVE = new Evaluation(false, 0.0f, 0.0f);
    }

    /** Normalizes a tick value into {@code [0, 23999]}. */
    public static int normalizeTicks(int ticks) {
        return Math.floorMod(ticks, SkyLayer.TICKS_PER_DAY);
    }

    /**
     * Inclusive wrap-around tick interval test {@code t in [start, end]}.
     * When {@code start <= end}, checks {@code t >= start && t <= end};
     * otherwise checks {@code t >= start || t <= end}.
     */
    public static boolean timeBetween(int t, int start, int end) {
        int nt = normalizeTicks(t);
        int ns = normalizeTicks(start);
        int ne = normalizeTicks(end);
        if (ns <= ne) {
            return nt >= ns && nt <= ne;
        }
        return nt >= ns || nt <= ne;
    }

    /**
     * Evaluates pre-draw gates for a layer.
     *
     * <p>Under {@link SkyLayer.Profile#OPTIFINE_G5}:
     * <ol>
     *   <li>Night gate: skips when {@code timeBetween(dayTicks, endFadeOut, startFadeIn)}.</li>
     *   <li>Days gate: when {@code days} is non-empty, computes day index
     *       {@code floor(((worldTime - startFadeIn) mod (24000 * daysLoop)) / 24000) % daysLoop}
     *       (phased at {@code startFadeIn}) and requires membership in {@code days}.</li>
     * </ol>
     * Under {@link SkyLayer.Profile#MCPATCHER}, no pre-draw gate applies.</p>
     */
    public static boolean isActive(SkyLayer layer, SkyFrameInputs inputs) {
        Objects.requireNonNull(layer, "layer");
        Objects.requireNonNull(inputs, "inputs");

        if (layer.profile() == SkyLayer.Profile.MCPATCHER) {
            return true;
        }

        int dayTicks = normalizeTicks(inputs.dayTicks());
        if (timeBetween(dayTicks, layer.endFadeOutTicks(), layer.startFadeInTicks())) {
            return false;
        }

        List<SkyLayer.IntRange> days = layer.days();
        if (!days.isEmpty()) {
            int dayIndex = g5DayIndex(inputs.worldTime(), layer.startFadeInTicks(), layer.daysLoop());
            if (!matchesAny(days, dayIndex)) {
                return false;
            }
        }
        return true;
    }

    /** Computes the G5 day index phased at {@code startFadeInTicks}. */
    public static int g5DayIndex(double worldTime, int startFadeInTicks, int daysLoop) {
        long loopTicks = (long) SkyLayer.TICKS_PER_DAY * daysLoop;
        long shifted = (long) Math.floor(worldTime) - startFadeInTicks;
        long mod = Math.floorMod(shifted, loopTicks);
        return (int) ((mod / SkyLayer.TICKS_PER_DAY) % daysLoop);
    }

    /**
     * Evaluates the unsmoothed position weight ({@code 0.0f} or {@code 1.0f}).
     *
     * <p>Returns {@code 1.0f} when neither {@code biomes} nor {@code heights}
     * is set (or under {@link SkyLayer.Profile#MCPATCHER}). Otherwise returns
     * {@code 0.0f} if no view entity exists ({@code cameraY == null}) or if
     * either the biome or height predicate fails (AND semantics).</p>
     */
    public static float rawPositionWeight(SkyLayer layer, SkyFrameInputs inputs) {
        Objects.requireNonNull(layer, "layer");
        Objects.requireNonNull(inputs, "inputs");

        if (layer.profile() == SkyLayer.Profile.MCPATCHER) {
            return 1.0f;
        }
        boolean hasBiomes = !layer.biomes().isEmpty();
        boolean hasHeights = !layer.heights().isEmpty();
        if (!hasBiomes && !hasHeights) {
            return 1.0f;
        }
        if (inputs.cameraY() == null) {
            return 0.0f;
        }
        if (hasBiomes) {
            String biome = inputs.cameraBiome();
            if (biome == null || !layer.biomes().contains(biome)) {
                return 0.0f;
            }
        }
        if (hasHeights && !matchesAny(layer.heights(), inputs.cameraY())) {
            return 0.0f;
        }
        return 1.0f;
    }

    /**
     * Evaluates the weather weight in {@code [0, 1]}.
     *
     * <p>Under {@link SkyLayer.Profile#MCPATCHER}, returns {@code 1 - rainStrength}.
     * Under {@link SkyLayer.Profile#OPTIFINE_G5}, normalizes {@code thunder = rain > 0 ? thunder / rain : thunder},
     * then sums the selected weights from {@code clear = 1 - rain}, {@code rain = rain - thunder},
     * {@code thunder = thunder}, and clamps to {@code [0, 1]}.</p>
     */
    public static float weatherWeight(SkyLayer layer, float rainStrength, float thunderStrength) {
        Objects.requireNonNull(layer, "layer");
        float rain = clamp01(rainStrength);
        if (layer.profile() == SkyLayer.Profile.MCPATCHER) {
            return 1.0f - rain;
        }
        float thunder = clamp01(thunderStrength);
        if (rain > 0.0f) {
            thunder = thunder / rain;
        }
        // The three weights partition the sky: clear + rain + thunder = 1
        // with each in [0, 1]. A thunder strength past the rain strength
        // (a modded weather provider; vanilla caps thunder at rain)
        // normalizes past 1 and drove the rain weight negative, so a
        // clear+rain layer summed below zero and a rain+thunder layer
        // read as the rain strength instead of full thunder. Clamp the
        // normalized thunder and floor the rain weight at zero.
        thunder = clamp01(thunder);
        float clearWeight = 1.0f - rain;
        float rainWeight = Math.max(0.0f, rain - thunder);
        float thunderWeight = thunder;

        float total = 0.0f;
        for (SkyLayer.Weather w : layer.weather()) {
            switch (w) {
                case CLEAR -> total += clearWeight;
                case RAIN -> total += rainWeight;
                case THUNDER -> total += thunderWeight;
            }
        }
        return clamp01(total);
    }

    /**
     * Evaluates the time-of-day fade factor.
     *
     * <p>Under {@link SkyLayer.Profile#OPTIFINE_G5}, piecewise-linear on integer {@code dayTicks}:
     * {@code [s0, s1]} ramps {@code 0 -> 1}, {@code [s1, e0]} is {@code 1},
     * {@code [e0, e1]} ramps {@code 1 -> 0}, outside is {@code 0}.</p>
     *
     * <p>Under {@link SkyLayer.Profile#MCPATCHER}, returns {@code 1.0f} if {@code fade=false};
     * otherwise evaluates {@code a*cos(x) + b*sin(x) + c} at {@code x = 2*PI*(worldTime/24000)}
     * clamped to {@code [0, 1]}.</p>
     */
    public static float timeFade(SkyLayer layer, SkyFrameInputs inputs) {
        Objects.requireNonNull(layer, "layer");
        Objects.requireNonNull(inputs, "inputs");

        if (layer.profile() == SkyLayer.Profile.MCPATCHER) {
            if (!layer.fade()) {
                return 1.0f;
            }
            double x = 2.0 * Math.PI * (inputs.worldTime() / (double) SkyLayer.TICKS_PER_DAY);
            double value = layer.cosA() * Math.cos(x) + layer.cosB() * Math.sin(x) + layer.cosC();
            return clamp01((float) value);
        }

        int t = normalizeTicks(inputs.dayTicks());
        int s0 = layer.startFadeInTicks();
        int s1 = layer.endFadeInTicks();
        int e0 = layer.startFadeOutTicks();
        int e1 = layer.endFadeOutTicks();

        if (timeBetween(t, s0, s1)) {
            int dur = normalizeTicks(s1 - s0);
            return dur <= 0 ? 1.0f : (float) normalizeTicks(t - s0) / (float) dur;
        }
        if (timeBetween(t, s1, e0)) {
            return 1.0f;
        }
        if (timeBetween(t, e0, e1)) {
            int dur = normalizeTicks(e1 - e0);
            return dur <= 0 ? 0.0f : 1.0f - (float) normalizeTicks(t - e0) / (float) dur;
        }
        return 0.0f;
    }

    /**
     * Evaluates the skybox rotation angle in degrees.
     *
     * <p>Under {@link SkyLayer.Profile#MCPATCHER}: {@code celestialAngle * 360 * speed}.
     * Under {@link SkyLayer.Profile#OPTIFINE_G5}: {@code 360 * (f4 + celestialAngle * speed)},
     * where for non-integer {@code speed},
     * {@code f4 = frac(floor((worldTime + 18000) / 24000) * frac(speed))}.</p>
     */
    public static float rotationDegrees(SkyLayer layer, SkyFrameInputs inputs) {
        Objects.requireNonNull(layer, "layer");
        Objects.requireNonNull(inputs, "inputs");

        if (!layer.rotate()) {
            return 0.0f;
        }
        float speed = layer.speed();
        double degrees;
        if (layer.profile() == SkyLayer.Profile.MCPATCHER) {
            degrees = (double) inputs.celestialAngle() * 360.0 * (double) speed;
        } else {
            double f4 = 0.0;
            if (speed != Math.rint(speed)) {
                double dayCount = Math.floor((inputs.worldTime() + 18000.0) / (double) SkyLayer.TICKS_PER_DAY);
                double speedFrac = frac(speed);
                f4 = frac(dayCount * speedFrac);
            }
            degrees = 360.0 * (f4 + (double) inputs.celestialAngle() * (double) speed);
        }
        // The consumer rotates by this angle, so only its value modulo a
        // full turn matters. Returning it unwrapped let a large finite
        // speed (speed=1e30 parses valid) hand the rotate call 9e31
        // degrees, whose float form has no fractional precision left and
        // points the layer at an arbitrary angle instead of the declared
        // one. Wrap into [0, 360); a non-finite angle does not rotate.
        if (!Double.isFinite(degrees)) {
            return 0.0f;
        }
        double wrapped = degrees % 360.0;
        return (float) (wrapped < 0.0 ? wrapped + 360.0 : wrapped);
    }

    /**
     * Evaluates a single sky layer for the current frame.
     *
     * <p>Final brightness is {@code clamp(positionSmooth * weatherWeight * fade, 0, 1)}.
     * Layers with {@code brightness < 1e-4} (or failing {@link #isActive}) return
     * {@code visible=false}.</p>
     */
    public static Evaluation evaluate(
            SkyLayer layer,
            SkyFrameInputs inputs,
            SkySmoothState smoothState,
            double nowSeconds) {
        Objects.requireNonNull(layer, "layer");
        Objects.requireNonNull(inputs, "inputs");

        if (!isActive(layer, inputs)) {
            return Evaluation.INACTIVE;
        }

        float rawPos = rawPositionWeight(layer, inputs);
        float posWeight = (layer.profile() == SkyLayer.Profile.OPTIFINE_G5 && smoothState != null)
                ? smoothState.update(rawPos, layer.transitionSeconds(), nowSeconds)
                : rawPos;

        float weather = weatherWeight(layer, inputs.rainStrength(), inputs.thunderStrength());
        float fade = timeFade(layer, inputs);
        float brightness = clamp01(posWeight * weather * fade);
        if (brightness < MIN_VISIBLE_BRIGHTNESS) {
            return new Evaluation(false, brightness, 0.0f);
        }
        float rotation = rotationDegrees(layer, inputs);
        return new Evaluation(true, brightness, rotation);
    }

    private static boolean matchesAny(List<SkyLayer.IntRange> ranges, int value) {
        for (SkyLayer.IntRange range : ranges) {
            if (range.contains(value)) {
                return true;
            }
        }
        return false;
    }

    private static double frac(double v) {
        return v - Math.floor(v);
    }

    private static float clamp01(float v) {
        if (!(v > 0.0f)) {
            return 0.0f;
        }
        return Math.min(v, 1.0f);
    }
}
