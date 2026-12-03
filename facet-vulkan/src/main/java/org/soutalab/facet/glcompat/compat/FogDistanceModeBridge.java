package org.soutalab.facet.glcompat.compat;

import java.util.Objects;
import java.util.function.BooleanSupplier;

/** Supplies the client fog preference when the fixed-function vertex variant is selected. */
public final class FogDistanceModeBridge {

    // VertexKey carries mode 0 to the vertex shader generator, which emits length(eye.xyz).
    private static final int RADIAL_VARIANT = 0;

    private static volatile BooleanSupplier circularFog = () -> false;

    private FogDistanceModeBridge() {
    }

    public static void setCircularFogEnabledProvider(BooleanSupplier provider) {
        circularFog = Objects.requireNonNull(provider);
    }

    public static int resolveFogDistanceMode(int stateMode) {
        if (circularFog.getAsBoolean()) {
            return RADIAL_VARIANT;
        }
        return stateMode;
    }
}
