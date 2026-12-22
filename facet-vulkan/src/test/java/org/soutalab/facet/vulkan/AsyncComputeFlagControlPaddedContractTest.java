package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A control-padded {@code facet.vulkan.asyncCompute} probe value must not
 * disable dedicated async compute as the canonical value: probe whitespace
 * is ASCII, so a pad such as U+001C stays attached and the value reads
 * unrecognised (enabled), exactly like an em-space pad. Canonical and
 * ASCII-padded values still disable.
 */
class AsyncComputeFlagControlPaddedContractTest {

    @Test
    void controlPaddedValueStaysEnabled() {
        assertTrue(QueueFamilySelection.isAsyncComputeEnabledFlag("\u001cfalse"),
                "a leading control pad must miss like an em-space pad");
        assertTrue(QueueFamilySelection.isAsyncComputeEnabledFlag("off\u001d"),
                "a trailing control pad must miss like an em-space pad");
        assertTrue(QueueFamilySelection.isAsyncComputeEnabledFlag("\u00010"),
                "a U+0001 pad must miss like an em-space pad");
        assertTrue(QueueFamilySelection.isAsyncComputeEnabledFlag("\u2003false"),
                "an em-space-padded value already stays enabled and must keep staying enabled");
    }

    @Test
    void canonicalAndAsciiPaddedValuesStillDisable() {
        assertFalse(QueueFamilySelection.isAsyncComputeEnabledFlag("false"));
        assertFalse(QueueFamilySelection.isAsyncComputeEnabledFlag("FALSE"));
        assertFalse(QueueFamilySelection.isAsyncComputeEnabledFlag(" off "));
        assertFalse(QueueFamilySelection.isAsyncComputeEnabledFlag("\t0\u000b"));
        assertTrue(QueueFamilySelection.isAsyncComputeEnabledFlag(null));
        assertTrue(QueueFamilySelection.isAsyncComputeEnabledFlag(""));
        assertTrue(QueueFamilySelection.isAsyncComputeEnabledFlag("   "));
        assertTrue(QueueFamilySelection.isAsyncComputeEnabledFlag("garbage"));
        assertTrue(QueueFamilySelection.isAsyncComputeEnabledFlag("true"));
    }
}
