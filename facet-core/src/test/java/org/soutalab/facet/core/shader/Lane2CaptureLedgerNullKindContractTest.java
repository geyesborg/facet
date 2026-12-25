package org.soutalab.facet.core.shader;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * A null kind is refused at capture, before the id is burned or the slot
 * joins the inputs. capture() used to accept it (a null skySubStage is
 * normalised to NONE, but kind had no guard at all), and the session was
 * then poisoned: counters() merges the kind into an EnumMap and
 * Input.programName()/castsShadow() switch on it, so every later reading
 * threw NullPointerException with no way to remove the input short of
 * reset(). OTHER is a real classification, not a guess this table may
 * make for a caller that failed to classify, so the refusal lands at the
 * capture seat instead. The seal contract is unchanged: a capture after
 * the seal still returns -1 and counts as captureAfterSeal, null kind or
 * not.
 */
class Lane2CaptureLedgerNullKindContractTest {

    @Test
    void nullKindThrowsBeforeAnythingIsCapturedAndNextIdIsNotBurned() {
        Lane2CaptureLedger ledger = new Lane2CaptureLedger(64);

        assertThrows(NullPointerException.class, () -> ledger.capture(null, false, true,
                4, 24, 7, 0, false, Lane2CaptureLedger.SkySubStage.NONE));
        assertTrue(ledger.inputs().isEmpty());
        var counters = ledger.counters();
        assertEquals(0L, counters.captured());
        assertTrue(counters.capturedByKind().isEmpty());
        assertEquals(0L, counters.captureAfterSeal());

        long id = ledger.capture(Lane2CaptureLedger.InputKind.ENTITY, false, true,
                4, 24, 7, 0, false, Lane2CaptureLedger.SkySubStage.NONE);
        assertEquals(1L, id);
        assertEquals(1L, ledger.counters().captured());
    }

    @Test
    void nullKindShadowOnlyFullFormThrowsAndCapturesNothing() {
        Lane2CaptureLedger ledger = new Lane2CaptureLedger(64);

        assertThrows(NullPointerException.class, () -> ledger.capture(null, false, true,
                4, 24, 7, 0, false, Lane2CaptureLedger.SkySubStage.NONE, true,
                GameBlendState.UNKNOWN));
        assertTrue(ledger.inputs().isEmpty());
        assertEquals(0L, ledger.counters().capturedShadowOnly());

        long id = ledger.capture(Lane2CaptureLedger.InputKind.ENTITY, false, true,
                4, 24, 7, 0, false, Lane2CaptureLedger.SkySubStage.NONE, true,
                GameBlendState.UNKNOWN);
        assertEquals(1L, id);
        assertEquals(1L, ledger.counters().capturedShadowOnly());
    }

    @Test
    void nullKindAfterSealStillReturnsMinusOneAndCountsCaptureAfterSeal() {
        Lane2CaptureLedger ledger = new Lane2CaptureLedger(64);
        ledger.capture(Lane2CaptureLedger.InputKind.ENTITY, false, true,
                4, 24, 7, 0, false, Lane2CaptureLedger.SkySubStage.NONE);
        ledger.seal();

        assertEquals(-1L, ledger.capture(null, false, true,
                4, 24, 7, 0, false, Lane2CaptureLedger.SkySubStage.NONE));
        var counters = ledger.counters();
        assertEquals(1L, counters.captured());
        assertEquals(1L, counters.captureAfterSeal());
    }
}
