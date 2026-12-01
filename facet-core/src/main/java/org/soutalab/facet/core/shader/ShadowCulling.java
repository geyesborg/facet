package org.soutalab.facet.core.shader;

import java.util.Objects;

/**
 * The pack's shadow-pass culling directives in core form, the plan's carrier
 * from the compiler to the terrain culling seat: the {@code shadow.culling}
 * mode, the {@code frustum.culling} switch and the reversed mode's safe-zone
 * radius (the pack's {@code voxelDistance} shadow constant).
 *
 * <p>The mode meanings are the grammar's: {@link Mode#ADVANCED} ({@code
 * shadow.culling=true}) additionally culls casters that cannot cast a shadow
 * into the main view frustum; {@link Mode#DISTANCE} ({@code shadow.culling=false})
 * culls nothing inside the shadow distance; {@link Mode#SAFE_ZONE} ({@code
 * shadow.culling=reversed}) never culls within {@code voxelDistance} of the
 * player and keeps the shadow-frustum culling outside it; {@link Mode#DEFAULT}
 * (undeclared) is the engine's standard shadow-frustum culling. The {@code
 * frustumCulling} switch ({@code frustum.culling}, default on) turns every
 * frustum test in the shadow pass off when false, whatever the mode.
 */
public record ShadowCulling(Mode mode, boolean frustumCulling, float voxelDistance) {

    /** The {@code shadow.culling} mode in core form. */
    public enum Mode {
        DEFAULT,
        ADVANCED,
        DISTANCE,
        SAFE_ZONE
    }

    /** The undeclared shape: standard shadow-frustum culling, frustum culling on. */
    public static final ShadowCulling DEFAULTS = new ShadowCulling(Mode.DEFAULT, true, 0.0f);

    public ShadowCulling {
        Objects.requireNonNull(mode, "mode");
    }

    /** Whether any frustum-based culling runs in the shadow pass at all. */
    public boolean cullingActive() {
        return frustumCulling && mode != Mode.DISTANCE;
    }
}
