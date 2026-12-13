package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The diagnostics gate's launch-time resolution (issue #1561): an explicit
 * {@code -Dfacet.vulkan.diagnostics} value wins over the validation-layer term, so a frame-time
 * leg can decline the repeating censuses (and the batch timings that follow them) without
 * declining the Khronos layer. A run that names no value keeps the layer term's answer, so
 * census legs keep their default.
 */
class VulkanDiagnosticsResolveTest {

    @Test
    void explicitFalseDeclinesDiagnosticsEvenWithValidation() {
        assertFalse(VulkanDiagnostics.facet$resolveEnabled("false", true));
    }

    @Test
    void explicitTrueRequestsDiagnosticsWithoutValidation() {
        assertTrue(VulkanDiagnostics.facet$resolveEnabled("true", false));
    }

    @Test
    void absentValueFallsBackToTheValidationTerm() {
        assertTrue(VulkanDiagnostics.facet$resolveEnabled(null, true));
        assertFalse(VulkanDiagnostics.facet$resolveEnabled(null, false));
    }
}
