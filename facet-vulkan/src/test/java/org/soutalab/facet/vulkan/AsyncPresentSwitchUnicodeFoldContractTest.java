package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Case folding is ASCII-only: a long-s spelling of the async-present
 * opt-out stays enabled, instead of disabling async present because
 * {@code equalsIgnoreCase} folded U+017F to {@code s}. Drives the pure
 * helper the static switch initialiser reads through, since the switch
 * itself is latched at class load.
 */
class AsyncPresentSwitchUnicodeFoldContractTest {

    @Test
    void longSSpellingStaysEnabled() {
        assertTrue(AsyncPresentSubmitter.asyncPresentPropertyEnabled("fal\u017fe"));
        assertTrue(AsyncPresentSubmitter.asyncPresentPropertyEnabled("FAL\u017fE"));
    }

    @Test
    void canonicalAsciiAnyCaseSwitchIsUnchanged() {
        assertFalse(AsyncPresentSubmitter.asyncPresentPropertyEnabled("false"));
        assertFalse(AsyncPresentSubmitter.asyncPresentPropertyEnabled("FALSE"));
        assertFalse(AsyncPresentSubmitter.asyncPresentPropertyEnabled("False"));
        assertTrue(AsyncPresentSubmitter.asyncPresentPropertyEnabled("true"));
        assertTrue(AsyncPresentSubmitter.asyncPresentPropertyEnabled("anything"));
        assertTrue(AsyncPresentSubmitter.asyncPresentPropertyEnabled(null));
    }
}
