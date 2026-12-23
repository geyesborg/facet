package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Vulkan-diagnostics switch grammar: the explicit
 * {@code facet.vulkan.diagnostics} launch value resolves through the
 * {@code DebugProps} switch grammar - {@code 1}/{@code true} on,
 * {@code 0}/{@code false} off, surrounding ASCII whitespace ignored,
 * unset or unrecognised off. {@code Boolean.parseBoolean} read
 * {@code "1"} as off, so a leg arming the repeating diagnostic lines with
 * {@code -Dfacet.vulkan.diagnostics=1} got silence with no sign the
 * instrument never woke. A control or Unicode pad is not switch
 * whitespace and stays unrecognised.
 */
class VulkanDiagnosticsOneGrammarContractTest {

    @Test
    void oneAndAsciiPaddedOneArmDiagnostics() {
        assertTrue(VulkanDiagnostics.facet$resolveEnabled("1"));
        assertTrue(VulkanDiagnostics.facet$resolveEnabled(" 1 "));
        assertTrue(VulkanDiagnostics.facet$resolveEnabled("\t1\r\n"));
        assertTrue(VulkanDiagnostics.facet$resolveEnabled("true"));
        assertTrue(VulkanDiagnostics.facet$resolveEnabled("TRUE"));
        assertTrue(VulkanDiagnostics.facet$resolveEnabled(" true "));
    }

    @Test
    void zeroFalseAndUnrecognisedStayOff() {
        assertFalse(VulkanDiagnostics.facet$resolveEnabled("0"));
        assertFalse(VulkanDiagnostics.facet$resolveEnabled(" 0 "));
        assertFalse(VulkanDiagnostics.facet$resolveEnabled("false"));
        assertFalse(VulkanDiagnostics.facet$resolveEnabled(" false "));
        assertFalse(VulkanDiagnostics.facet$resolveEnabled(null));
        assertFalse(VulkanDiagnostics.facet$resolveEnabled(""));
        assertFalse(VulkanDiagnostics.facet$resolveEnabled("  \t "));
        assertFalse(VulkanDiagnostics.facet$resolveEnabled("garbage"));
        assertFalse(VulkanDiagnostics.facet$resolveEnabled("yes"));
        assertFalse(VulkanDiagnostics.facet$resolveEnabled("2"));
    }

    @Test
    void aControlOrUnicodePadStaysUnrecognised() {
        assertFalse(VulkanDiagnostics.facet$resolveEnabled("\u001Ctrue"));
        assertFalse(VulkanDiagnostics.facet$resolveEnabled("true\u001D"));
        assertFalse(VulkanDiagnostics.facet$resolveEnabled("\u2003true"));
        assertFalse(VulkanDiagnostics.facet$resolveEnabled("true\u00A0"));
        assertFalse(VulkanDiagnostics.facet$resolveEnabled("fal\u017Fe"));
        assertFalse(VulkanDiagnostics.facet$resolveEnabled("\u001C1"));
    }
}
