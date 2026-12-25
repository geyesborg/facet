package org.soutalab.facet.core.shader;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * A main-view consumption attempted before the seal is a consume-before-seal
 * fault whatever input it names. The shadow-only refusal used to run ahead of
 * the seal-state check, so reaching for a shadow-only input while the session
 * was still open was counted as unmatched instead - the ordering fault the
 * consumeBeforeSeal counter exists to surface stayed hidden, and the unmatched
 * count absorbed a refusal it does not describe. Once sealed, the shadow-only
 * refusal still applies exactly as before, and after close the attempt is
 * unmatched either way.
 */
class Lane2CaptureLedgerShadowOnlyBeforeSealContractTest {

    private static long captureShadowOnly(Lane2CaptureLedger ledger) {
        return ledger.capture(Lane2CaptureLedger.InputKind.TESR, false, true, 3, 24, 7,
                0, false, Lane2CaptureLedger.SkySubStage.NONE, true);
    }

    @Test
    void drawnMainBeforeSealCountsAsConsumeBeforeSealNotUnmatched() {
        Lane2CaptureLedger ledger = new Lane2CaptureLedger(4);
        long sweep = captureShadowOnly(ledger);
        assertFalse(ledger.consumeDrawnMain(sweep));
        var counters = ledger.counters();
        assertEquals(1L, counters.consumeBeforeSeal());
        assertEquals(0L, counters.unmatchedConsume());
        assertEquals(0L, counters.drawnMain());
        // Sealed, the shadow-only refusal itself applies: counted unmatched,
        // and the shadow window still consumes the input normally.
        ledger.seal();
        assertFalse(ledger.consumeDrawnMain(sweep));
        assertEquals(1L, ledger.counters().unmatchedConsume());
        assertEquals(1L, ledger.counters().consumeBeforeSeal());
        assertTrue(ledger.consumeDrawnShadow(sweep));
    }

    @Test
    void skippedMainBeforeSealCountsAsConsumeBeforeSealNotUnmatched() {
        Lane2CaptureLedger ledger = new Lane2CaptureLedger(4);
        long sweep = captureShadowOnly(ledger);
        assertFalse(ledger.consumeSkippedMain(sweep,
                Lane2CaptureLedger.SkipReason.NO_PROGRAM));
        var counters = ledger.counters();
        assertEquals(1L, counters.consumeBeforeSeal());
        assertEquals(0L, counters.unmatchedConsume());
        assertTrue(counters.skippedMain().isEmpty());
        ledger.seal();
        assertFalse(ledger.consumeSkippedMain(sweep,
                Lane2CaptureLedger.SkipReason.NO_PROGRAM));
        assertEquals(1L, ledger.counters().unmatchedConsume());
        assertTrue(ledger.counters().skippedMain().isEmpty());
    }

    @Test
    void mainConsumeAfterCloseStaysUnmatched() {
        Lane2CaptureLedger ledger = new Lane2CaptureLedger(4);
        long sweep = captureShadowOnly(ledger);
        ledger.seal();
        ledger.close();
        assertFalse(ledger.consumeDrawnMain(sweep));
        var counters = ledger.counters();
        assertEquals(1L, counters.unmatchedConsume());
        assertEquals(0L, counters.consumeBeforeSeal());
    }
}
