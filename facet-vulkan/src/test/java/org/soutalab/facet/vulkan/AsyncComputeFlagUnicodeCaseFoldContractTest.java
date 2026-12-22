package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A Unicode case-fold spelling of the {@code facet.vulkan.asyncCompute}
 * probe value must not disable dedicated async compute as the canonical
 * value: probe names are ASCII (the seat already ASCII-trims pads), but
 * {@code String.equalsIgnoreCase} folds Unicode case, so a long-s
 * spelling (fal&#x017F;e) canonicalised to {@code false}. It must read
 * unrecognised (enabled), like any mistyped A/B arm. ASCII case variants
 * still disable.
 */
class AsyncComputeFlagUnicodeCaseFoldContractTest {

    @Test
    void unicodeCaseFoldValueStaysEnabled() {
        assertTrue(QueueFamilySelection.isAsyncComputeEnabledFlag("fal\u017fe"),
                "a long-s spelling must miss like any mistyped value");
        assertTrue(QueueFamilySelection.isAsyncComputeEnabledFlag("FAL\u017fE"),
                "an uppercase long-s spelling must miss like any mistyped value");
        assertTrue(QueueFamilySelection.isAsyncComputeEnabledFlag(" fal\u017fe "),
                "ASCII padding must not rescue a Unicode case-fold spelling");
    }

    @Test
    void asciiCaseVariantsStillDisable() {
        assertFalse(QueueFamilySelection.isAsyncComputeEnabledFlag("false"));
        assertFalse(QueueFamilySelection.isAsyncComputeEnabledFlag("FALSE"));
        assertFalse(QueueFamilySelection.isAsyncComputeEnabledFlag("False"));
        assertFalse(QueueFamilySelection.isAsyncComputeEnabledFlag("off"));
        assertFalse(QueueFamilySelection.isAsyncComputeEnabledFlag("OFF"));
        assertFalse(QueueFamilySelection.isAsyncComputeEnabledFlag(" Off "));
        assertFalse(QueueFamilySelection.isAsyncComputeEnabledFlag("0"));
        assertTrue(QueueFamilySelection.isAsyncComputeEnabledFlag(null));
        assertTrue(QueueFamilySelection.isAsyncComputeEnabledFlag(""));
        assertTrue(QueueFamilySelection.isAsyncComputeEnabledFlag("true"));
        assertTrue(QueueFamilySelection.isAsyncComputeEnabledFlag("garbage"));
    }
}
