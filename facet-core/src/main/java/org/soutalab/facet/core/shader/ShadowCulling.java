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
 * frustumCulling} switch ({@code frustum.culling}, default on) turns the
 * shadow pass's culling layers off when false, whatever the mode. The shadow
 * volume's own trivial reject is not one of those layers: a section whose
 * AABB misses the shadow camera's frustum writes no fragment into the shadow
 * map, so the terrain seats drop it in every mode (the SAFE_ZONE keep above
 * stands as the reject's exception), switch or no switch.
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

    /**
     * Whether the pack's culling layers run in the shadow pass. The shadow
     * volume's trivial reject is not a layer and runs regardless (see the
     * class doc).
     */
    public boolean cullingActive() {
        return frustumCulling && mode != Mode.DISTANCE;
    }
}
