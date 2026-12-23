package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Async-present opt-out padding: {@code facet.vulkan.asyncPresent} reads
 * {@code false} with surrounding ASCII whitespace ignored, like
 * {@code StageGate.isOffValue}, {@code PatchLedger.isOffValue} and
 * {@code DebugProps}, so a padded value from a launcher or config still
 * disables async present instead of failing open. The deliberate default-on
 * rule is kept: only {@code false} disables, so {@code 0} and any other
 * unrecognised value stay enabled. A control or Unicode pad is not switch
 * whitespace and stays unrecognised. Drives the pure helper the static
 * switch initialiser reads through, since the switch itself is latched at
 * class load.
 */
class AsyncPresentSwitchPadContractTest {

    @Test
    void anAsciiPaddedFalseStillDisablesAsyncPresent() {
        assertFalse(AsyncPresentSubmitter.asyncPresentPropertyEnabled(" false "));
        assertFalse(AsyncPresentSubmitter.asyncPresentPropertyEnabled("\tFALSE\r\n"));
        assertFalse(AsyncPresentSubmitter.asyncPresentPropertyEnabled("\u000bFaLsE\f"));
        assertFalse(AsyncPresentSubmitter.asyncPresentPropertyEnabled("  false"));
        assertFalse(AsyncPresentSubmitter.asyncPresentPropertyEnabled("false  "));
    }

    @Test
    void canonicalAndUnrecognisedValuesAreUnchanged() {
        assertFalse(AsyncPresentSubmitter.asyncPresentPropertyEnabled("false"));
        assertFalse(AsyncPresentSubmitter.asyncPresentPropertyEnabled("FALSE"));
        assertFalse(AsyncPresentSubmitter.asyncPresentPropertyEnabled("False"));
        assertTrue(AsyncPresentSubmitter.asyncPresentPropertyEnabled("true"));
        assertTrue(AsyncPresentSubmitter.asyncPresentPropertyEnabled(" true "));
        assertTrue(AsyncPresentSubmitter.asyncPresentPropertyEnabled("0"));
        assertTrue(AsyncPresentSubmitter.asyncPresentPropertyEnabled(" 0 "));
        assertTrue(AsyncPresentSubmitter.asyncPresentPropertyEnabled("off"));
        assertTrue(AsyncPresentSubmitter.asyncPresentPropertyEnabled(""));
        assertTrue(AsyncPresentSubmitter.asyncPresentPropertyEnabled("   "));
        assertTrue(AsyncPresentSubmitter.asyncPresentPropertyEnabled(null));
        assertTrue(AsyncPresentSubmitter.asyncPresentPropertyEnabled("anything"));
        assertTrue(AsyncPresentSubmitter.asyncPresentPropertyEnabled("fal\u017fe"));
        assertTrue(AsyncPresentSubmitter.asyncPresentPropertyEnabled(" fal\u017fe "));
    }

    @Test
    void aControlOrUnicodePadStaysUnrecognised() {
        assertTrue(AsyncPresentSubmitter.asyncPresentPropertyEnabled("\u001cfalse"));
        assertTrue(AsyncPresentSubmitter.asyncPresentPropertyEnabled("false\u001c"));
        assertTrue(AsyncPresentSubmitter.asyncPresentPropertyEnabled("\u2003false"));
        assertTrue(AsyncPresentSubmitter.asyncPresentPropertyEnabled("false\u00a0"));
        assertTrue(AsyncPresentSubmitter.asyncPresentPropertyEnabled(" \u001cfalse "));
    }
}
