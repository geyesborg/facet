package org.soutalab.facet.core.shader;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Input ids are longs, but the consumption marks are indexed by int.
 * {@code consumedMain} narrowed {@code id - 1} before bounding it, so an
 * id a multiple of 2^32 away from a consumed input's id answered with
 * that input's mark: an input that was never captured read as already
 * consumed in the main view.
 */
class Lane2CaptureLedgerConsumedMainAliasContractTest {

    private static final long TWO_POW_32 = 1L << 32;

    private static long capture(Lane2CaptureLedger ledger, boolean shadowOnly) {
        return ledger.capture(Lane2CaptureLedger.InputKind.ENTITY, false, true, 4, 24, 7, 0,
                false, Lane2CaptureLedger.SkySubStage.NONE, shadowOnly);
    }

    @Test
    void idAboveTheIntRangeDoesNotAliasAConsumedInput() {
        Lane2CaptureLedger ledger = new Lane2CaptureLedger(4);
        long id = capture(ledger, false);
        ledger.seal();
        assertTrue(ledger.consumeDrawnMain(id));
        assertTrue(ledger.consumedMain(id));
        assertFalse(ledger.consumedMain(id + TWO_POW_32));
        assertFalse(ledger.consumedMain(id + 2L * TWO_POW_32));
    }

    @Test
    void idBelowZeroDoesNotAliasAConsumedInput() {
        Lane2CaptureLedger ledger = new Lane2CaptureLedger(4);
        long id = capture(ledger, false);
        ledger.seal();
        assertTrue(ledger.consumeDrawnMain(id));
        assertFalse(ledger.consumedMain(id - TWO_POW_32));
        assertFalse(ledger.consumedMain(0L));
        assertFalse(ledger.consumedMain(-1L));
        assertFalse(ledger.consumedMain(Long.MIN_VALUE));
        assertFalse(ledger.consumedMain(Long.MAX_VALUE));
    }

    @Test
    void realMarksAreUnchanged() {
        Lane2CaptureLedger ledger = new Lane2CaptureLedger(4);
        long drawn = capture(ledger, false);
        long skipped = capture(ledger, false);
        long pending = capture(ledger, false);
        assertFalse(ledger.consumedMain(drawn));
        ledger.seal();
        assertTrue(ledger.consumeDrawnMain(drawn));
        assertTrue(ledger.consumeSkippedMain(skipped,
                Lane2CaptureLedger.SkipReason.DISABLED_BY_DIRECTIVE));
        assertTrue(ledger.consumedMain(drawn));
        assertTrue(ledger.consumedMain(skipped));
        assertFalse(ledger.consumedMain(pending));
        assertFalse(ledger.consumedMain(pending + 1L));
    }

    @Test
    void shadowOnlyAliasAttemptIsUnmatchedExactlyOnce() {
        Lane2CaptureLedger ledger = new Lane2CaptureLedger(4);
        long shadowOnly = capture(ledger, true);
        ledger.seal();
        // Names no captured input: unmatched once, never a duplicate, and
        // the real shadow-only input stays consumable in the shadow view.
        assertFalse(ledger.consumeDrawnMain(shadowOnly + TWO_POW_32));
        var counters = ledger.counters();
        assertEquals(1L, counters.unmatchedConsume());
        assertEquals(0L, counters.duplicateConsume());
        assertFalse(ledger.consumedMain(shadowOnly));
        assertTrue(ledger.consumeDrawnShadow(shadowOnly));
        // The real id in the main view is still refused as unmatched.
        assertFalse(ledger.consumeDrawnMain(shadowOnly));
        assertEquals(2L, ledger.counters().unmatchedConsume());
    }
}
