package org.soutalab.celtium.vulkan.pack;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The Q-A state machine's acceptance shape (ruling A1): a transient failure recovers
 * on the seat-frame budget, a persistently failing pack terminates and stays
 * terminated under polling, the cumulative budget stops slow oscillation, and only
 * an explicit re-activation releases a terminal state. Pure logic - no device.
 */
class PackActivationMachineTest {

    private static PackActivationMachine machine() {
        return new PackActivationMachine(null);
    }

    /** Polls the frame entry until an attempt is due; returns the polls it took. */
    private static int pollsUntilDue(PackActivationMachine m, int cap) {
        for (int i = 1; i <= cap; i++) {
            if (m.frameAttemptDue(i)) {
                return i;
            }
        }
        return -1;
    }

    @Test
    void oneFailureRecoversAfterSixtySeatFrames() {
        PackActivationMachine m = machine();
        m.activated("pack", 0L);
        assertTrue(m.frameAttemptDue(1L));
        assertTrue(m.frameFailed(1L), "first failure of the activation is the traced one");
        assertEquals(PackActivationMachine.State.BACKOFF, m.state());

        assertEquals(60, pollsUntilDue(m, 1_000), "retry is due on the 60th seat frame");
        assertEquals(1, m.retries());
        m.frameSucceeded(61L);
        assertEquals(PackActivationMachine.State.ACTIVE, m.state());
        assertEquals(1, m.frameFailures());
        assertTrue(m.frameAttemptDue(62L), "an active pack attempts every frame");
    }

    @Test
    void alwaysFailingPackTerminatesAtTheThirdConsecutiveFailure() {
        PackActivationMachine m = machine();
        m.activated("pack", 0L);

        assertTrue(m.frameAttemptDue(1L));
        m.frameFailed(1L);
        assertEquals(60, pollsUntilDue(m, 10_000));
        m.frameFailed(61L);
        assertEquals(PackActivationMachine.State.BACKOFF, m.state());
        assertEquals(600, pollsUntilDue(m, 10_000), "the second failure waits 600 seat frames");
        m.frameFailed(661L);
        assertEquals(PackActivationMachine.State.FAILED, m.state());
        assertEquals(1, m.failedTerminal());
        assertEquals(3, m.frameFailures());
        assertEquals(2, m.retries());

        // Terminal means terminal: ten thousand polls attempt nothing.
        for (int i = 0; i < 10_000; i++) {
            assertFalse(m.frameAttemptDue(1_000L + i));
        }
        assertEquals(2, m.retries(), "no further executor attempts while FAILED");
        assertEquals(PackActivationMachine.State.FAILED, m.state());
    }

    @Test
    void cumulativeBudgetTerminatesDespiteStreakResets() {
        PackActivationMachine m = machine();
        m.activated("pack", 0L);
        // Fail, recover, then run 1,200 clean frames so the consecutive counter
        // resets; repeat. The waits stay at 60 (consecutive is 1 each time), yet
        // the 5th failure of the activation is terminal by the cumulative budget.
        for (int failure = 1; failure <= 5; failure++) {
            assertTrue(m.frameAttemptDue(failure), "attempt due before failure " + failure);
            m.frameFailed(failure);
            if (failure == 5) {
                break;
            }
            assertEquals(PackActivationMachine.State.BACKOFF, m.state());
            assertEquals(60, pollsUntilDue(m, 10_000),
                    "consecutive counter was reset by the clean streak, so the wait is 60");
            m.frameSucceeded(0L);
            assertEquals(PackActivationMachine.State.ACTIVE, m.state());
            for (int i = 0; i < PackActivationMachine.SUCCESS_STREAK_RESET_FRAMES; i++) {
                assertTrue(m.frameAttemptDue(0L));
                m.frameSucceeded(0L);
            }
        }
        assertEquals(PackActivationMachine.State.FAILED, m.state());
        assertEquals(5, m.frameFailures());
        assertEquals(1, m.failedTerminal());
    }

    @Test
    void shortStreakDoesNotResetTheConsecutiveCounter() {
        PackActivationMachine m = machine();
        m.activated("pack", 0L);
        assertTrue(m.frameAttemptDue(1L));
        m.frameFailed(1L);
        assertEquals(60, pollsUntilDue(m, 10_000));
        m.frameSucceeded(0L);
        // The retry success itself is clean frame 1; 1,198 more make a streak of
        // 1,199 - one short of the reset threshold.
        for (int i = 0; i < PackActivationMachine.SUCCESS_STREAK_RESET_FRAMES - 2; i++) {
            assertTrue(m.frameAttemptDue(0L));
            m.frameSucceeded(0L);
        }
        assertTrue(m.frameAttemptDue(0L));
        m.frameFailed(0L);
        assertEquals(600, pollsUntilDue(m, 10_000),
                "the second consecutive failure still waits 600");
    }

    @Test
    void terminalStatesAreReleasedOnlyByExplicitReactivation() {
        PackActivationMachine m = machine();
        m.compileFailed("pack", 0L);
        assertEquals(PackActivationMachine.State.COMPILE_FAILED, m.state());
        assertEquals(1, m.compileFailures());
        for (int i = 0; i < 10_000; i++) {
            assertFalse(m.frameAttemptDue(i), "compile-failed packs never retry on their own");
        }
        // An explicit route (selection change / option apply / re-selection) recompiles.
        m.activated("pack", 0L);
        assertEquals(PackActivationMachine.State.ACTIVE, m.state());
        assertTrue(m.frameAttemptDue(0L));

        // Drive to FAILED and show polling alone cannot release it either.
        m.frameFailed(0L);
        assertEquals(60, pollsUntilDue(m, 10_000));
        m.frameFailed(0L);
        assertEquals(600, pollsUntilDue(m, 10_000));
        m.frameFailed(0L);
        assertEquals(PackActivationMachine.State.FAILED, m.state());
        for (int i = 0; i < 10_000; i++) {
            assertFalse(m.frameAttemptDue(i));
        }
        assertEquals(PackActivationMachine.State.FAILED, m.state());
        m.activated("pack", 0L);
        assertEquals(PackActivationMachine.State.ACTIVE, m.state());
        assertEquals(0, m.cumulativeFailures(), "a fresh activation gets a fresh budget");
    }

    @Test
    void abandonedRetryAttemptUnsticksBackoff() {
        // T1-5e: the retry is granted at the world pass' head, but the frame ends
        // without the return seat ever settling it. Before the fix the outstanding
        // flag was never cleared and BACKOFF never granted another attempt.
        PackActivationMachine m = machine();
        m.activated("pack", 0L);
        assertTrue(m.frameAttemptDue(1L));
        m.frameFailed(1L);
        assertEquals(PackActivationMachine.State.BACKOFF, m.state());
        assertEquals(60, pollsUntilDue(m, 1_000), "the retry is granted on the 60th seat frame");
        assertTrue(m.attemptOutstanding(), "the granted retry is outstanding");
        assertFalse(m.frameAttemptDue(62L), "no second attempt while one is outstanding");

        assertTrue(m.attemptAbandoned(62L), "the frame-end backstop settles the granted retry");
        assertFalse(m.attemptOutstanding());
        assertEquals(2, m.frameFailures(), "an abandoned attempt counts as a failure");
        assertEquals(PackActivationMachine.State.BACKOFF, m.state(),
                "the second consecutive failure waits out the longer budget");

        assertEquals(600, pollsUntilDue(m, 10_000), "a further retry is granted - BACKOFF is not stuck");
        m.frameSucceeded(663L);
        assertEquals(PackActivationMachine.State.ACTIVE, m.state());
    }

    @Test
    void abandonedAttemptsTerminateLikeFailures() {
        PackActivationMachine m = machine();
        m.activated("pack", 0L);
        assertTrue(m.frameAttemptDue(1L));
        m.frameFailed(1L);
        assertEquals(60, pollsUntilDue(m, 10_000));
        assertTrue(m.attemptAbandoned(61L));
        assertEquals(600, pollsUntilDue(m, 10_000));
        assertTrue(m.attemptAbandoned(661L), "the third consecutive non-success is terminal");
        assertEquals(PackActivationMachine.State.FAILED, m.state());
        assertEquals(1, m.failedTerminal());
        assertEquals(3, m.frameFailures());
    }

    @Test
    void abandonedAttemptInActiveCountsAsAFailure() {
        PackActivationMachine m = machine();
        m.activated("pack", 0L);
        assertTrue(m.frameAttemptDue(1L));
        assertTrue(m.attemptAbandoned(1L));
        assertEquals(1, m.frameFailures());
        assertEquals(PackActivationMachine.State.BACKOFF, m.state());
    }

    @Test
    void attemptAbandonedWithoutAnOutstandingAttemptIsANoOp() {
        PackActivationMachine m = machine();
        m.activated("pack", 0L);
        assertFalse(m.attemptAbandoned(1L), "nothing was granted, nothing settles");
        assertEquals(PackActivationMachine.State.ACTIVE, m.state());
        assertEquals(0, m.frameFailures());
        // A normally settled attempt is not settled twice by the backstop.
        assertTrue(m.frameAttemptDue(2L));
        m.frameSucceeded(2L);
        assertFalse(m.attemptAbandoned(2L));
        assertEquals(0, m.frameFailures());
        assertEquals(PackActivationMachine.State.ACTIVE, m.state());
    }

    @Test
    void clearedSelectionTurnsEverythingOff() {
        PackActivationMachine m = machine();
        m.activated("pack", 0L);
        m.cleared(0L);
        assertEquals(PackActivationMachine.State.OFF, m.state());
        assertFalse(m.frameAttemptDue(0L));
    }

    @Test
    void firstFailureIsFlaggedOncePerActivation() {
        PackActivationMachine m = machine();
        m.activated("pack", 0L);
        assertTrue(m.frameFailed(0L));
        assertEquals(60, pollsUntilDue(m, 10_000));
        assertFalse(m.frameFailed(0L), "later failures of the activation are summary-only");
        m.activated("pack", 0L);
        assertTrue(m.frameFailed(0L), "a new activation's first failure is flagged again");
    }

    @Test
    void lastTransitionReasonTracksTheLatestTransition() {
        PackActivationMachine m = machine();
        assertEquals(null, m.lastTransitionReason(), "no transition yet, no reason");
        m.activated("pack", 0L);
        assertEquals("activated", m.lastTransitionReason());
        m.compileFailed("pack", 1L);
        assertEquals(PackActivationMachine.State.COMPILE_FAILED, m.state());
        assertEquals("compile_failed", m.lastTransitionReason(),
                "the screen's reason for a compile failure is the transition's token");
        m.cleared(2L);
        assertEquals("selection_cleared", m.lastTransitionReason());
    }

    @Test
    void lastTransitionReasonNamesTheTerminalBudget() {
        PackActivationMachine m = machine();
        m.activated("pack", 0L);
        m.frameFailed(1L);
        assertEquals("frame_failed", m.lastTransitionReason());
        assertEquals(60, pollsUntilDue(m, 10_000));
        m.frameFailed(2L);
        assertEquals(600, pollsUntilDue(m, 10_000));
        m.frameFailed(3L);
        assertEquals(PackActivationMachine.State.FAILED, m.state());
        assertEquals("consecutive_failure_limit", m.lastTransitionReason(),
                "a terminal pack keeps the reason it died with");
    }

    @Test
    void transitionsAreReportedInOrder() {
        List<String> seen = new ArrayList<>();
        PackActivationMachine m = new PackActivationMachine(
                (pack, from, to, reason, failures, frame) ->
                        seen.add(from + "->" + to + ":" + reason + ":" + failures));
        m.activated("pack", 10L);
        m.frameFailed(11L);
        assertEquals(60, pollsUntilDue(m, 10_000));
        m.frameSucceeded(12L);
        m.cleared(13L);
        assertEquals(List.of(
                "OFF->ACTIVE:activated:0",
                "ACTIVE->BACKOFF:frame_failed:1",
                "BACKOFF->ACTIVE:retry_succeeded:1",
                "ACTIVE->OFF:selection_cleared:1"), seen);
    }
}
