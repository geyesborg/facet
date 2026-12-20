package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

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
}
