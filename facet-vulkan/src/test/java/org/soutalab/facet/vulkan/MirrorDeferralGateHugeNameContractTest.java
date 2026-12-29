package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The deferral table is indexed by the GL name itself, so its growth arithmetic has to survive the
 * names a caller can hand it. Near {@link Integer#MAX_VALUE} the old growth computation wrapped:
 * {@code glTextureId + 1} went negative, the "grown" copy truncated the table to a few hundred
 * slots - dropping every deferral already recorded - and the write then threw out of the lookup
 * that was only trying to remember "no source". A merely large name (tens of millions) instead
 * bought a table of that many slots to skip one question. Remembering is an economy, never a
 * correctness input: a name past the tracked bound is not remembered, moves no state, and keeps
 * being asked, exactly like a name the gate has never seen.
 */
class MirrorDeferralGateHugeNameContractTest {

    @Test
    void aNameAtTheIntCeilingRecordsNothingAndKeepsEveryEarlierDeferral() {
        MirrorDeferralGate gate = new MirrorDeferralGate();
        gate.note(300, 7L);
        gate.note(5000, 11L);
        gate.note(Integer.MAX_VALUE, 7L);
        assertFalse(gate.isCurrent(Integer.MAX_VALUE, 7L),
                "a name past the tracked bound is not remembered, so it keeps being asked");
        assertTrue(gate.isCurrent(300, 7L), "the refused note must not truncate earlier deferrals");
        assertTrue(gate.isCurrent(5000, 11L), "nor the ones past the first table growth");
        assertEquals(2, gate.namesDeferred(), "the refused name is not counted as deferred");
    }

    @Test
    void aMerelyLargeNameIsNotRememberedEither() {
        MirrorDeferralGate gate = new MirrorDeferralGate();
        gate.note(300, 7L);
        gate.note(50_000_000, 7L);
        assertFalse(gate.isCurrent(50_000_000, 7L));
        assertTrue(gate.isCurrent(300, 7L));
        assertEquals(1, gate.namesDeferred());
    }

    @Test
    void theLargestTrackedNameStillRecordsAndTheNextOneDoesNot() {
        MirrorDeferralGate gate = new MirrorDeferralGate();
        // Literals, not the gate's own constant: the bound is part of the contract being pinned.
        gate.note(1_048_575, 7L);
        assertTrue(gate.isCurrent(1_048_575, 7L), "the largest tracked name keeps its deferral");
        gate.note(1_048_576, 7L);
        assertFalse(gate.isCurrent(1_048_576, 7L), "one past the bound is asked every time");
        assertTrue(gate.isCurrent(1_048_575, 7L), "and refusing it leaves the tracked name alone");
        assertEquals(1, gate.namesDeferred());
    }

    @Test
    void askingAndForgettingAHugeNameMoveNothing() {
        MirrorDeferralGate gate = new MirrorDeferralGate();
        gate.note(300, 7L);
        assertFalse(gate.isCurrent(Integer.MAX_VALUE, 7L));
        gate.forget(Integer.MAX_VALUE);
        gate.forget(50_000_000);
        assertTrue(gate.isCurrent(300, 7L), "a huge name's forget must not reach other names");
        assertEquals(1, gate.namesDeferred());
    }

    @Test
    void ordinaryNamesKeepTheirPreviousAnswers() {
        MirrorDeferralGate gate = new MirrorDeferralGate();
        gate.note(300, 7L);
        assertTrue(gate.isCurrent(300, 7L));
        assertFalse(gate.isCurrent(300, 8L), "a newer write is still a new question");
        gate.forget(300);
        assertFalse(gate.isCurrent(300, 7L), "a re-created name still inherits nothing");
        gate.note(0, 7L);
        gate.note(-3, 7L);
        assertFalse(gate.isCurrent(0, 7L));
        assertFalse(gate.isCurrent(-3, 7L));
    }
}
