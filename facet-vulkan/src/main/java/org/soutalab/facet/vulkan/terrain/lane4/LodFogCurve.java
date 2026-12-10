package org.soutalab.facet.vulkan.terrain.lane4;

/**
 * Extends the near scene's fog curve out to the Lane 4 (LOD) view distance
 * (q-facet-v040-0292).
 * <p>
 * Lane 4 exists precisely where the near scene's fog has already saturated:
 * with the unmodified curve every LOD fragment would be pure fog color, and
 * with a merely clamped curve the LOD far edge cuts a hard silhouette against
 * the sky. This curve instead stretches the fog so its terminal point tracks
 * the LOD far edge ({@code lodFar}):
 * <ul>
 *   <li><b>Linear (mode 1)</b>: start and end are scaled by the same factor,
 *       preserving the start/end ratio of the source curve, so the attenuation
 *       shape is unchanged and only its reach grows. The end never shrinks
 *       below the source end. A short-range linear curve whose end sits
 *       inside the near scene is medium/effect fog (the linear form of the
 *       EXP medium fog below), not horizon fog, and is left untouched:
 *       stretching it would erase the effect exactly as in item 28 seat D1.</li>
 *   <li><b>EXP (mode 2) / EXP2 (mode 3)</b>: density is rescaled so the
 *       distance at which visibility falls to {@code e^-3} (the effective fog
 *       wall) moves from its source position out to {@code lodFar}. A source
 *       curve that already reaches past {@code lodFar} is left untouched.
 *       So is a <i>medium</i> fog whose wall sits inside the near scene
 *       (underwater density 0.1, wall 30 blocks; lava; blindness): that fog
 *       describes the medium the camera is inside, not the horizon, and
 *       stretching it to {@code lodFar} would erase it (item 28, seat D1,
 *       q-facet-v040-1121). LOD fragments under a medium fog saturate to the
 *       fog color, exactly as vanilla renders them.</li>
 *   <li><b>No fog (mode 0)</b>: a linear horizon blend is synthesized
 *       (start at 70% of {@code lodFar}, end at {@code lodFar}) toward the
 *       fog/sky color the caller supplies, so the LOD far edge still melts
 *       into the horizon instead of ending in a hard ring.</li>
 * </ul>
 * Pure function of its inputs; the fragment shaders consume the result
 * unchanged (mode 1 = linear, 2 = EXP, 3 = EXP2 in {@link Lane4Shaders}).
 */
public final class LodFogCurve {

    /** Effective fog parameters for the LOD pass, in Lane4Shaders mode numbering. */
    public record Effective(int mode, float start, float end, float density) {
    }

    /** Visibility at the fog wall used to anchor the EXP / EXP2 rescale. */
    private static final double WALL_EXPONENT = 3.0;

    /** Horizon-blend start, as a fraction of the LOD far edge, when fog is off. */
    private static final float NO_FOG_BLEND_START_FRACTION = 0.70f;

    /**
     * Fog walls closer than this (blocks) are medium fog (underwater wall 30,
     * lava/blindness shorter still), not horizon fog (vanilla/pack EXP walls
     * sit at 300+), and are never stretched to the LOD far edge.
     */
    private static final double MEDIUM_FOG_WALL_MAX = 256.0;

    /**
     * Linear fog ending closer than this (blocks) is medium/effect fog, not
     * horizon fog: the shortest vanilla horizon curve ends at the far plane
     * of render distance 2 (32 blocks), while short-range linear effect
     * curves end in the single digits / low tens. Such a curve is never
     * stretched to the LOD far edge (linear form of the item 28 seat D1
     * medium-fog exclusion).
     */
    private static final float MEDIUM_LINEAR_FOG_END_MAX = 32.0f;

    private LodFogCurve() {
    }

    /**
     * @param fogMode    0 = none, 1 = linear, 2 = EXP, 3 = EXP2 (Lane4Shaders numbering)
     * @param fogStart   source linear fog start (blocks)
     * @param fogEnd     source linear fog end (blocks)
     * @param fogDensity source EXP / EXP2 density (per block)
     * @param lodFar     LOD far edge in blocks (the distance fog must reach)
     */
    public static Effective extend(int fogMode, float fogStart, float fogEnd, float fogDensity, float lodFar) {
        if (!(lodFar > 0.0f) || !Float.isFinite(lodFar)) {
            return new Effective(fogMode, fogStart, fogEnd, fogDensity);
        }
        switch (fogMode) {
            case 1: {
                if (fogEnd > 0.0f && fogEnd < MEDIUM_LINEAR_FOG_END_MAX) {
                    // Medium/effect linear fog: keep the captured curve
                    // verbatim on both lanes (see MEDIUM_LINEAR_FOG_END_MAX).
                    return new Effective(1, fogStart, fogEnd, fogDensity);
                }
                if (fogEnd > fogStart && fogEnd > 0.0f) {
                    float scale = Math.max(1.0f, lodFar / fogEnd);
                    return new Effective(1, fogStart * scale, fogEnd * scale, fogDensity);
                }
                // Degenerate source curve (end <= start): fall back to a blend
                // over the outer half of the LOD range.
                return new Effective(1, lodFar * 0.5f, lodFar, fogDensity);
            }
            case 2: {
                if (fogDensity > 0.0f) {
                    double wall = WALL_EXPONENT / fogDensity;
                    if (wall >= MEDIUM_FOG_WALL_MAX && wall < lodFar) {
                        return new Effective(2, fogStart, fogEnd, (float) (WALL_EXPONENT / lodFar));
                    }
                }
                return new Effective(2, fogStart, fogEnd, fogDensity);
            }
            case 3: {
                if (fogDensity > 0.0f) {
                    double wall = Math.sqrt(WALL_EXPONENT) / fogDensity;
                    if (wall >= MEDIUM_FOG_WALL_MAX && wall < lodFar) {
                        return new Effective(3, fogStart, fogEnd, (float) (Math.sqrt(WALL_EXPONENT) / lodFar));
                    }
                }
                return new Effective(3, fogStart, fogEnd, fogDensity);
            }
            case 0:
                return new Effective(1, lodFar * NO_FOG_BLEND_START_FRACTION, lodFar, fogDensity);
            default:
                return new Effective(fogMode, fogStart, fogEnd, fogDensity);
        }
    }
}
