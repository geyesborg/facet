package org.soutalab.facet.core.shader;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.shader.Lane2CaptureLedger.SkipReason;

/**
 * The skipped-reason counters keep SkipReason ordinal order. counters() builds
 * them in EnumMap order like the byKind/byProgram/bySkySubStage siblings, and
 * the verification summary prints the maps as-is, so storing them through
 * Map.copyOf (unspecified, per-run iteration order) would scramble the reason
 * list between runs of the same scene. Consumption order must not matter:
 * reasons consumed last-to-first still read first-to-last.
 */
class Lane2CaptureLedgerSkippedOrderContractTest {

    private static long capture(Lane2CaptureLedger ledger) {
        return ledger.capture(Lane2CaptureLedger.InputKind.ENTITY, false, true, 4, 24, 7, 0,
                false, Lane2CaptureLedger.SkySubStage.NONE);
    }

    @Test
    void skippedMapsIterateInOrdinalOrderWhateverTheConsumeOrder() {
        SkipReason[] reasons = SkipReason.values();
        int mainTotal = 0;
        for (int i = 0; i < reasons.length; i++) {
            mainTotal += i + 1;
        }
        Lane2CaptureLedger ledger = new Lane2CaptureLedger(mainTotal);
        List<Long> ids = new ArrayList<>();
        for (int i = 0; i < mainTotal; i++) {
            ids.add(capture(ledger));
        }
        ledger.seal();

        // Main view: every reason, consumed in reverse ordinal order, reason i
        // taking i + 1 inputs so each count names its reason.
        int next = 0;
        for (int i = reasons.length - 1; i >= 0; i--) {
            for (int n = 0; n < i + 1; n++) {
                assertTrue(ledger.consumeSkippedMain(ids.get(next++), reasons[i]));
            }
        }
        // Shadow view: a subset (ordinals 7, 5, 2, 0), also consumed in
        // reverse, reusing ids the main view already consumed - the two views
        // mark separately.
        int[] shadowOrdinals = {7, 5, 2, 0};
        int[] shadowCounts = {3, 2, 1, 4};
        next = 0;
        for (int s = 0; s < shadowOrdinals.length; s++) {
            for (int n = 0; n < shadowCounts[s]; n++) {
                assertTrue(ledger.consumeSkippedShadow(ids.get(next++),
                        reasons[shadowOrdinals[s]]));
            }
        }

        var counters = ledger.counters();
        assertEquals(List.of(reasons), List.copyOf(counters.skippedMain().keySet()));
        for (int i = 0; i < reasons.length; i++) {
            assertEquals((long) (i + 1), counters.skippedMain().get(reasons[i]));
        }
        assertEquals(
                List.of(reasons[0], reasons[2], reasons[5], reasons[7]),
                List.copyOf(counters.skippedShadow().keySet()));
        assertEquals(4L, counters.skippedShadow().get(reasons[0]));
        assertEquals(1L, counters.skippedShadow().get(reasons[2]));
        assertEquals(2L, counters.skippedShadow().get(reasons[5]));
        assertEquals(3L, counters.skippedShadow().get(reasons[7]));

        // Still unmodifiable snapshots, like the sibling counter maps.
        assertThrows(UnsupportedOperationException.class,
                () -> counters.skippedMain().put(reasons[0], 99L));
        assertThrows(UnsupportedOperationException.class,
                () -> counters.skippedShadow().remove(reasons[0]));
    }

    @Test
    void emptySkippedMapsStayEmptyAndUnmodifiable() {
        Lane2CaptureLedger ledger = new Lane2CaptureLedger(4);
        long id = capture(ledger);
        ledger.seal();
        assertTrue(ledger.consumeDrawnMain(id));

        var counters = ledger.counters();
        assertTrue(counters.skippedMain().isEmpty());
        assertTrue(counters.skippedShadow().isEmpty());
        assertThrows(UnsupportedOperationException.class,
                () -> counters.skippedMain().put(SkipReason.NO_PROGRAM, 1L));
        assertThrows(UnsupportedOperationException.class,
                () -> counters.skippedShadow().put(SkipReason.NO_PROGRAM, 1L));
    }

    @Test
    void countersAreASnapshotLaterConsumptionDoesNotMove() {
        Lane2CaptureLedger ledger = new Lane2CaptureLedger(4);
        long first = capture(ledger);
        long second = capture(ledger);
        ledger.seal();
        assertTrue(ledger.consumeSkippedMain(first, SkipReason.NO_PROGRAM));

        var counters = ledger.counters();
        assertTrue(ledger.consumeSkippedMain(second, SkipReason.NO_PROGRAM));
        assertTrue(ledger.consumeSkippedShadow(second, SkipReason.DISTANCE_CULLED));

        assertEquals(1L, counters.skippedMain().get(SkipReason.NO_PROGRAM));
        assertTrue(counters.skippedShadow().isEmpty());
        assertEquals(2L, ledger.counters().skippedMain().get(SkipReason.NO_PROGRAM));
    }
}
