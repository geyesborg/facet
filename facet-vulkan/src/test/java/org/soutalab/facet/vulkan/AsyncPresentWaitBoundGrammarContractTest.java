package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * {@code facet.vulkan.asyncPresentWaitBoundMillis} resolves through the
 * tree's numeric-knob grammar: surrounding ASCII whitespace is ignored, so
 * a padded {@code " 0 "} restores the unbounded waits it documents instead
 * of {@code Long.getLong} silently resolving it to the default 10000.
 * Drives the pure production parse.
 */
class AsyncPresentWaitBoundGrammarContractTest {

    @Test
    void asciiPaddedPropertyIsTheBoundAskedFor() {
        assertEquals(0L, AsyncPresentSubmitter.waitBoundMillis(" 0 "));
        assertEquals(2_000L, AsyncPresentSubmitter.waitBoundMillis("\t2000\r\n"));
        assertEquals(30_000L, AsyncPresentSubmitter.waitBoundMillis(" 30000"));
    }

    @Test
    void canonicalAndDecodeValuesAreUnchanged() {
        assertEquals(10_000L, AsyncPresentSubmitter.waitBoundMillis("10000"));
        assertEquals(0L, AsyncPresentSubmitter.waitBoundMillis("0"));
        assertEquals(4_096L, AsyncPresentSubmitter.waitBoundMillis("0x1000"));
        assertEquals(512L, AsyncPresentSubmitter.waitBoundMillis("01000"));
        assertEquals(2_000L, AsyncPresentSubmitter.waitBoundMillis("+2000"));
        assertEquals(5_000_000_000L, AsyncPresentSubmitter.waitBoundMillis("5000000000"));
    }

    @Test
    void unsetUnrecognisedAndNegativeKeepTheDefaultOrClamp() {
        assertEquals(10_000L, AsyncPresentSubmitter.waitBoundMillis(null));
        assertEquals(10_000L, AsyncPresentSubmitter.waitBoundMillis("garbage"));
        assertEquals(10_000L, AsyncPresentSubmitter.waitBoundMillis(""));
        assertEquals(0L, AsyncPresentSubmitter.waitBoundMillis("-4"));
        assertEquals(10_000L, AsyncPresentSubmitter.waitBoundMillis("\u20030"));
        assertEquals(10_000L, AsyncPresentSubmitter.waitBoundMillis("0\u001c"));
        assertEquals(10_000L, AsyncPresentSubmitter.waitBoundMillis("99999999999999999999"));
    }
}
