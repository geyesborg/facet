package org.soutalab.facet.vulkan;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Switch whitespace is ASCII, so a control-padded
 * {@code -Dfacet.vulkan.diagnostics} value must read false like an
 * em-space pad instead of arming the repeating diagnostic lines as the
 * canonical spelling through {@code String.trim} (which removes every
 * control at or below space).
 */
class VulkanDiagnosticsControlPaddedContractTest {

    @Test
    void controlPaddedTrueDoesNotArmDiagnostics() {
        assertFalse(VulkanDiagnostics.facet$resolveEnabled("\u001ctrue"));
        assertFalse(VulkanDiagnostics.facet$resolveEnabled("true\u001d"));
        assertFalse(VulkanDiagnostics.facet$resolveEnabled("\u0001true\u001f"));
        assertFalse(VulkanDiagnostics.facet$resolveEnabled("\u0000true"));
    }

    @Test
    void canonicalAnyCaseAndAsciiPaddedFormsStillArm() {
        assertTrue(VulkanDiagnostics.facet$resolveEnabled("true"));
        assertTrue(VulkanDiagnostics.facet$resolveEnabled("TRUE"));
        assertTrue(VulkanDiagnostics.facet$resolveEnabled(" true "));
        assertTrue(VulkanDiagnostics.facet$resolveEnabled("\t\n\u000b\ftrue\r"));
    }

    @Test
    void falseNullBlankGarbageAndEmSpaceFormsUnchanged() {
        assertFalse(VulkanDiagnostics.facet$resolveEnabled("false"));
        assertFalse(VulkanDiagnostics.facet$resolveEnabled(null));
        assertFalse(VulkanDiagnostics.facet$resolveEnabled(""));
        assertFalse(VulkanDiagnostics.facet$resolveEnabled("  \t "));
        assertFalse(VulkanDiagnostics.facet$resolveEnabled("garbage"));
        assertFalse(VulkanDiagnostics.facet$resolveEnabled("\u2003true"));
    }
}
