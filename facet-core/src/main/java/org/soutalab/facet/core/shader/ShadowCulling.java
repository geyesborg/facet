package org.soutalab.facet.core.shader;

/**
 * The pack's shadow-pass culling in core form, the plan's carrier from the
 * compiler to the terrain culling seats: a single parameter, the safe-zone
 * radius (the pack's {@code voxelDistance} shadow constant, armed only when
 * the pack's {@code shadow.culling} grammar asks for the safe zone).
 *
 * <p>The shadow pass runs one unified, mode-free visibility predicate for
 * every pack (design ruling q-facet-v040-0119): a section is visible when it
 * passes the shadow-distance gate and either lies within
 * {@code safeZoneRadius} of the main pose (the player) - the safe-zone OR
 * bypass, which overrides both frustum tests - or it intersects both the
 * shadow camera's frustum and the main frustum swept along the light
 * direction by the shadow distance. The grammar still accepts every
 * {@code shadow.culling} / {@code frustum.culling} value it ever did; the
 * compiler folds them into this one parameter, and no value switches the
 * unified pass off.
 */
public record ShadowCulling(float safeZoneRadius) {

    /** The undeclared shape: no safe zone, the unified pass at full strength. */
    public static final ShadowCulling DEFAULTS = new ShadowCulling(0.0f);

    public ShadowCulling {
        if (!(safeZoneRadius > 0.0f) || !Float.isFinite(safeZoneRadius)) {
            safeZoneRadius = 0.0f;
        }
    }

    /** Whether the safe-zone OR bypass is armed. */
    public boolean hasSafeZone() {
        return safeZoneRadius > 0.0f;
    }
}
