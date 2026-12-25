package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins that a negative byte count is refused before it can run any of the ledger's accounts
 * backwards: the frame window (including rolling it), the cumulative flushed/overrun totals,
 * and the deferred backlog with its cap. Zero and positive counts keep the existing arithmetic.
 */
final class UploadBudgetLedgerNegativeBytesContractTest {

    @Test
    void negativeFlushRefusesWithoutRollingTheWindowOrTouchingTotals() {
        UploadBudgetLedger ledger = new UploadBudgetLedger(100L, 0L);
        assertEquals(20L, ledger.noteFlushed(1L, 120L));
        // A refused call under a new frame key must not roll frame 1's window away.
        assertThrows(IllegalArgumentException.class, () -> ledger.noteFlushed(2L, -50L));
        assertThrows(IllegalArgumentException.class, () -> ledger.wouldExceed(1L, -1L));
        assertEquals(120L, ledger.windowBytes());
        assertEquals(20L, ledger.windowOverrunBytes());
        assertEquals(120L, ledger.totalFlushedBytes());
        assertEquals(20L, ledger.totalOverrunBytes());
        // Frame 1 is still the open window: the next flush there is all overrun.
        assertEquals(10L, ledger.noteFlushed(1L, 10L));
        assertEquals(130L, ledger.windowBytes());
    }

    @Test
    void negativeDeferralAndIssueRefuseWithoutFreeingOrGrowingTheBacklog() {
        UploadBudgetLedger ledger = new UploadBudgetLedger(0L, 100L);
        assertTrue(ledger.noteDeferred(60L));
        // A negative deferral would free cap room it never held; a negative issue would
        // grow the backlog past the cap without a deferral ever being counted.
        assertThrows(IllegalArgumentException.class, () -> ledger.noteDeferred(-60L));
        assertThrows(IllegalArgumentException.class, () -> ledger.noteDeferredIssued(-40L));
        assertEquals(60L, ledger.deferredOutstandingBytes());
        assertEquals(60L, ledger.deferredTotalBytes());
        assertEquals(1L, ledger.deferredCount());
        assertEquals(0L, ledger.deferredCapForce());
        // The cap still sees the real 60 outstanding.
        assertFalse(ledger.noteDeferred(60L));
        assertEquals(1L, ledger.deferredCapForce());
    }

    @Test
    void zeroAndPositiveCountsKeepTheExistingArithmetic() {
        UploadBudgetLedger ledger = new UploadBudgetLedger(100L, 100L);
        assertEquals(0L, ledger.noteFlushed(1L, 0L));
        assertFalse(ledger.wouldExceed(1L, 0L));
        assertEquals(0L, ledger.noteFlushed(1L, 100L));
        assertTrue(ledger.wouldExceed(1L, 1L));
        assertTrue(ledger.noteDeferred(100L));
        ledger.noteDeferredIssued(0L);
        assertEquals(100L, ledger.deferredOutstandingBytes());
        ledger.noteDeferredIssued(100L);
        assertEquals(0L, ledger.deferredOutstandingBytes());
        assertEquals(100L, ledger.totalFlushedBytes());
        assertEquals(0L, ledger.totalOverrunBytes());
    }
}
