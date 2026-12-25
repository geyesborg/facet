package org.soutalab.facet.vulkan;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * The null-allocated classification is a registration seat like addName and
 * addSync: 0 is GL's reserved null name and a negative name is never issued,
 * so neither may enter the null-allocated set. TextureCaptureStore's
 * fileTexImage calls addNullAllocated(targetName) with no guard of its own,
 * so a texImage against the reserved 0 name (nothing bound, or a failed
 * creation handing back 0) filed a record the allocated-without-data answer
 * then reported true for a name no generation seat handed out.
 * markNullAllocated had the same hole beside its guarded addName call.
 * Positive names classify exactly as before.
 * <p>
 * The positive name is drawn from a high range no other test uses: the
 * ledger is the process-wide singleton production uses.
 */
class GlsmNameLedgerNullAllocatedReservedContractTest {

    private static final int BASE = 940_000;

    @Test
    void reservedAndNegativeNamesNeverEnterTheNullAllocatedSet() {
        GlsmNameLedger ledger = GlsmNameLedger.current();

        ledger.addNullAllocated(0);
        ledger.addNullAllocated(-1);
        ledger.markNullAllocated(0);
        ledger.markNullAllocated(-7);

        assertFalse(ledger.isNullAllocated(0));
        assertFalse(ledger.isNullAllocated(-1));
        assertFalse(ledger.isNullAllocated(-7));
        assertFalse(ledger.isLive(0));
        assertFalse(ledger.isLive(-7));
    }

    @Test
    void positiveNamesStillClassifyAsNullAllocated() {
        GlsmNameLedger ledger = GlsmNameLedger.current();
        int marked = BASE + 1;
        int addedOnly = BASE + 2;
        try {
            ledger.markNullAllocated(marked);
            assertTrue(ledger.isLive(marked));
            assertTrue(ledger.isNullAllocated(marked));

            ledger.addNullAllocated(addedOnly);
            assertTrue(ledger.isNullAllocated(addedOnly));

            ledger.removeNullAllocated(marked);
            assertFalse(ledger.isNullAllocated(marked));
            assertTrue(ledger.isLive(marked));
        } finally {
            ledger.removeName(marked);
            ledger.removeName(addedOnly);
            ledger.removeNullAllocated(addedOnly);
        }
        assertFalse(ledger.isNullAllocated(marked));
        assertFalse(ledger.isNullAllocated(addedOnly));
    }
}
