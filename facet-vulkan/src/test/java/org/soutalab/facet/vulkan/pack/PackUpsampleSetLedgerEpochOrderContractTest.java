/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code epochAtFrameHead} is the graph epoch when the frame began and {@code epoch} is
 * the epoch now, so the second can only be the same or later. An acquire that reports
 * the epoch going backwards must be refused before it touches the ledger: the reuse
 * rule trusts the frame head to say which epochs have ended, so a head ahead of the
 * current epoch marks sets stamped in later epochs as ended and hands one back for
 * rewriting while a recording from that later epoch can still bind it.
 */
class PackUpsampleSetLedgerEpochOrderContractTest {

    @Test
    void anEpochBeforeTheFrameHeadIsRefusedAndLeavesTheLedgerUntouched() {
        PackUpsampleSetLedger ledger = new PackUpsampleSetLedger(1);
        assertEquals(0, ledger.acquire(0, 7, 7, 10, 2, 3, 4, 5));
        assertTrue(ledger.needsWrite());

        // Without the refusal this reuses set 0 (stamped 7, which is before the
        // claimed frame head 10) and reports it writable for other views, even
        // though the current epoch 6 predates the epoch that set belongs to.
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> ledger.acquire(0, 10, 6, 11, 2, 3, 4, 5));
        assertTrue(e.getMessage().contains("epoch"), e.getMessage());

        // The refusal stored nothing: the original views still resolve to set 0
        // without a write.
        assertEquals(0, ledger.acquire(0, 7, 7, 10, 2, 3, 4, 5));
        assertFalse(ledger.needsWrite());
    }

    @Test
    void anEpochAtOrAfterTheFrameHeadStillAcquires() {
        PackUpsampleSetLedger ledger = new PackUpsampleSetLedger(1);
        assertEquals(0, ledger.acquire(0, 7, 7, 10, 2, 3, 4, 5));
        // The epoch ending mid-frame is the documented case: a later epoch in the
        // same frame gets its own set rather than rewriting the frame's set.
        assertEquals(1, ledger.acquire(0, 7, 8, 10, 2, 3, 4, 5));
        assertTrue(ledger.needsWrite());
    }
}
