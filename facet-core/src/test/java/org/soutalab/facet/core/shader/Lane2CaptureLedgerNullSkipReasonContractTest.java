package org.soutalab.facet.core.shader;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * A null skip reason is refused before any consumption mark lands.
 * consumeSkippedMain/Shadow used to mark the input consumed first and
 * dereference the reason only afterwards, so a null reason threw with the
 * mark already set and no skipped counter incremented: the input was
 * neither drawn nor skipped in the counters, the conservation law broke,
 * and a retry with a real reason read as a duplicate consume. The refusal
 * itself is unchanged (NullPointerException); only the partial mutation
 * goes away, so the input stays consumable.
 */
class Lane2CaptureLedgerNullSkipReasonContractTest {

    private static long capture(Lane2CaptureLedger ledger) {
        return ledger.capture(Lane2CaptureLedger.InputKind.ENTITY, false, true, 4, 24, 7, 0,
                false, Lane2CaptureLedger.SkySubStage.NONE);
    }

    @Test
    void nullReasonMainThrowsBeforeMarkingAndRetrySucceeds() {
        Lane2CaptureLedger ledger = new Lane2CaptureLedger(64);
        long id = capture(ledger);
        ledger.seal();

        assertThrows(NullPointerException.class, () -> ledger.consumeSkippedMain(id, null));
        assertFalse(ledger.consumedMain(id));
        var counters = ledger.counters();
        assertTrue(counters.skippedMain().isEmpty());
        assertEquals(0L, counters.duplicateConsume());
        assertEquals(1L, counters.unconsumedMain());

        assertTrue(ledger.consumeSkippedMain(id, Lane2CaptureLedger.SkipReason.NO_PROGRAM));
        assertEquals(0L, ledger.counters().unconsumedMain());
    }

    @Test
    void nullReasonShadowThrowsBeforeMarkingAndRetrySucceeds() {
        Lane2CaptureLedger ledger = new Lane2CaptureLedger(64);
        long id = capture(ledger);
        ledger.seal();

        assertThrows(NullPointerException.class, () -> ledger.consumeSkippedShadow(id, null));
        var counters = ledger.counters();
        assertTrue(counters.skippedShadow().isEmpty());
        assertEquals(0L, counters.duplicateConsume());
        assertEquals(counters.shadowEligible(), counters.unconsumedShadow());

        assertTrue(ledger.consumeSkippedShadow(id,
                Lane2CaptureLedger.SkipReason.DISABLED_BY_DIRECTIVE));
        assertEquals(0L, ledger.counters().unconsumedShadow());
    }
}
