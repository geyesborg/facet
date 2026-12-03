package org.soutalab.facet.glcompat.compat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;

final class FogDistanceModeBridgeContractTest {

    @Test
    void liveClientPreferenceSelectsTheRadialVariant() {
        assertEquals(2, FogDistanceModeBridge.resolveFogDistanceMode(2));

        AtomicBoolean enabled = new AtomicBoolean(true);
        try {
            FogDistanceModeBridge.setCircularFogEnabledProvider(enabled::get);
            assertEquals(0, FogDistanceModeBridge.resolveFogDistanceMode(2));
            assertThrows(NullPointerException.class,
                () -> FogDistanceModeBridge.setCircularFogEnabledProvider(null));
            assertEquals(0, FogDistanceModeBridge.resolveFogDistanceMode(2));

            enabled.set(false);
            assertEquals(1, FogDistanceModeBridge.resolveFogDistanceMode(1));
            assertEquals(-1, FogDistanceModeBridge.resolveFogDistanceMode(-1));
        } finally {
            FogDistanceModeBridge.setCircularFogEnabledProvider(() -> false);
        }
    }
}
