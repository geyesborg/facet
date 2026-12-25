package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins that the ledger's byte accounts saturate at {@link Long#MAX_VALUE} instead of wrapping
 * negative: a wrapped window would read as under budget, and a wrapped deferred backlog as cap
 * room it never freed.
 */
final class UploadBudgetLedgerSaturationContractTest {

    @Test
    void aHugeFlushSaturatesTheWindowAndTotalsInsteadOfWrappingUnderBudget() {
        UploadBudgetLedger ledger = new UploadBudgetLedger(100L, 0L);
        assertEquals(Long.MAX_VALUE - 100L, ledger.noteFlushed(1L, Long.MAX_VALUE));
        assertEquals(Long.MAX_VALUE, ledger.windowBytes());
        assertEquals(Long.MAX_VALUE - 100L, ledger.windowOverrunBytes());
        assertEquals(Long.MAX_VALUE, ledger.totalFlushedBytes());
        assertEquals(Long.MAX_VALUE - 100L, ledger.totalOverrunBytes());
        // The saturated window is still over budget, not wrapped back under it.
        assertTrue(ledger.wouldExceed(1L, 1L));
        assertEquals(0L, ledger.noteFlushed(1L, Long.MAX_VALUE));
        assertEquals(Long.MAX_VALUE, ledger.windowBytes());
        assertEquals(Long.MAX_VALUE, ledger.totalFlushedBytes());
    }

    @Test
    void wouldExceedSeesAHugeCountAgainstAnUnopenedWindow() {
        UploadBudgetLedger ledger = new UploadBudgetLedger(Long.MAX_VALUE - 10L, 0L);
        assertFalse(ledger.wouldExceed(1L, Long.MAX_VALUE - 10L));
        assertTrue(ledger.wouldExceed(1L, Long.MAX_VALUE));
    }

    @Test
    void aHugeDeferralCannotWrapPastTheCap() {
        UploadBudgetLedger ledger = new UploadBudgetLedger(0L, 100L);
        assertTrue(ledger.noteDeferred(60L));
        assertFalse(ledger.noteDeferred(Long.MAX_VALUE));
        assertEquals(60L, ledger.deferredOutstandingBytes());
        assertEquals(60L, ledger.deferredTotalBytes());
        assertEquals(1L, ledger.deferredCapForce());
    }

    @Test
    void anUncappedBacklogSaturatesInsteadOfWrappingNegative() {
        UploadBudgetLedger ledger = new UploadBudgetLedger(0L, 0L);
        assertTrue(ledger.noteDeferred(Long.MAX_VALUE));
        assertTrue(ledger.noteDeferred(Long.MAX_VALUE));
        assertEquals(Long.MAX_VALUE, ledger.deferredOutstandingBytes());
        assertEquals(Long.MAX_VALUE, ledger.deferredTotalBytes());
        assertEquals(2L, ledger.deferredCount());
    }
}
