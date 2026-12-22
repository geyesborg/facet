/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.shader.uniforms;

import java.util.LinkedHashSet;
import java.util.Set;

/**
 * State bucket key for pack shader specialization (SPEC-CONST-SCOPE-2026-12-06
 * seat 1, q-facet-v040-0460): a 7-bit summary of the low-frequency frame
 * state fields that {@code SpirvStateFoldPass} can pin to zero. Two frames
 * with the same bucket are interchangeable for every folded field - in the
 * bucket's zero fields the live values are exactly zero, so a module folded
 * for the bucket is value-identical to the unfolded module on those frames.
 *
 * <p>The overwhelmingly common bucket is {@link #CLEAR} (dry, on land, no
 * night vision, no blindness, no darkness effect). A bucket changes only on
 * weather/submersion/effect transitions, so per-bucket module variants stay
 * few in practice.
 */
public final class PackStateBucket {

    public static final int CLEAR = 0;
    public static final int RAIN = 1;
    public static final int WETNESS = 1 << 1;
    public static final int THUNDER = 1 << 2;
    public static final int EYE_IN_WATER = 1 << 3;
    public static final int NIGHT_VISION = 1 << 4;
    public static final int BLINDNESS = 1 << 5;
    /** Covers both darkness fields (they are driven by the same effect). */
    public static final int DARKNESS = 1 << 6;

    public static final int ALL = RAIN | WETNESS | THUNDER | EYE_IN_WATER
            | NIGHT_VISION | BLINDNESS | DARKNESS;

    private PackStateBucket() {
    }

    /** The bucket of one frame's state snapshot. */
    public static int of(ShaderFrameState state) {
        int bucket = CLEAR;
        if (isLive(state.rainStrength)) {
            bucket |= RAIN;
        }
        if (isLive(state.wetness)) {
            bucket |= WETNESS;
        }
        if (isLive(state.thunderStrength)) {
            bucket |= THUNDER;
        }
        if (state.isEyeInWater != 0) {
            bucket |= EYE_IN_WATER;
        }
        if (isLive(state.nightVision)) {
            bucket |= NIGHT_VISION;
        }
        if (isLive(state.blindness)) {
            bucket |= BLINDNESS;
        }
        if (isLive(state.darknessFactor) || isLive(state.darknessLightFactor)) {
            bucket |= DARKNESS;
        }
        return bucket;
    }

    // A field is foldable only when it is exactly zero: a negative or NaN
    // value (a modded weather/effect provider) is not zero, so folding it
    // to zero would change the frame the variant was compiled for.
    private static boolean isLive(float value) {
        return value != 0.0f || Float.isNaN(value);
    }

    /**
     * The {@code FacetModUniforms} member names that are exactly zero in
     * every frame of {@code bucket} - the fold candidates for a module
     * variant compiled for that bucket. A field whose bucket bit is set is
     * live in the bucket and must never be folded for it.
     */
    public static Set<String> zeroFoldFields(int bucket) {
        Set<String> fields = new LinkedHashSet<>();
        if ((bucket & RAIN) == 0) {
            fields.add("rainStrength");
        }
        if ((bucket & WETNESS) == 0) {
            fields.add("wetness");
        }
        if ((bucket & THUNDER) == 0) {
            fields.add("thunderStrength");
        }
        if ((bucket & EYE_IN_WATER) == 0) {
            fields.add("isEyeInWater");
        }
        if ((bucket & NIGHT_VISION) == 0) {
            fields.add("nightVision");
        }
        if ((bucket & BLINDNESS) == 0) {
            fields.add("blindness");
        }
        if ((bucket & DARKNESS) == 0) {
            fields.add("darknessFactor");
            fields.add("darknessLightFactor");
        }
        return fields;
    }
}
