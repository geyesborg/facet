package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The diagnostics gate's launch-time resolution: repeating diagnostic lines are
 * opt-in. An explicit {@code -Dfacet.vulkan.diagnostics=true} requests them; absent
 * or false means off, including in a validation session - the validation term used
 * to default the gate on, and a validation run's log filled with per-500-batch
 * censuses (FACET_RECORD / FACET_ACCEPTED / FACET_ARRIVALS) nobody asked for
 * (2026-12-19).
 */
class VulkanDiagnosticsResolveTest {

    @Test
    void explicitTrueRequestsDiagnostics() {
        assertTrue(VulkanDiagnostics.facet$resolveEnabled("true"));
    }

    @Test
    void explicitFalseDeclinesDiagnostics() {
        assertFalse(VulkanDiagnostics.facet$resolveEnabled("false"));
    }

    @Test
    void absentValueIsOff() {
        assertFalse(VulkanDiagnostics.facet$resolveEnabled(null));
    }

    @Test
    void propertyPresenceIsLatchedOnceNotReReadPerCall() throws Exception {
        // #1822 seat 38: enabled() is consulted on census and bounded-log-line
        // paths, so whether the launch line named the property must latch
        // once into a static-final field - the PeriodicLog.PROPERTY_SET
        // shape - instead of a synchronized System.getProperty lookup per
        // call. Structural pin: the latch exists, is static final, and holds
        // the launch-time presence fact.
        java.lang.reflect.Field latch = VulkanDiagnostics.class.getDeclaredField("PROPERTY_SET");
        int modifiers = latch.getModifiers();
        assertTrue(java.lang.reflect.Modifier.isStatic(modifiers), "PROPERTY_SET must be static");
        assertTrue(java.lang.reflect.Modifier.isFinal(modifiers), "PROPERTY_SET must be final");
        latch.setAccessible(true);
        assertEquals(System.getProperty(VulkanDiagnostics.PROPERTY) != null, latch.getBoolean(null),
                "the latch must hold the launch-time property presence");
    }
}
