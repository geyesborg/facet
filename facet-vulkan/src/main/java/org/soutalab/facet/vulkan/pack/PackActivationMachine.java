/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.vulkan.pack;

/**
 * The pack activation state machine (Opus window ruling Q-A, 2026-11-29): a pack that
 * fails once must not stay dead for the whole session, and a pack that keeps failing
 * must not be retried every frame either. This class owns the states, the failure
 * budget and the counters; {@link ShaderPackRuntime} owns the GPU objects and drives
 * the machine from its compile and frame seats. The machine is pure logic - no Vulkan,
 * no IO - so the transition contract is unit-testable without a device.
 *
 * <p>States: {@code OFF} (no selection), {@code COMPILE_FAILED} (the selected pack did
 * not compile), {@code ACTIVE} (frames are being recorded), {@code BACKOFF} (a frame
 * failed; waiting out a seat-frame budget before one retry), {@code FAILED} (the budget
 * is exhausted; terminal until the user acts). {@code FAILED} and
 * {@code COMPILE_FAILED} are released only by an explicit re-activation - a selection
 * change, an option apply, or an explicit re-selection of the same pack on the shader
 * pack screen - which all funnel into {@link #activated(String, long)} or
 * {@link #compileFailed(String, long)} through a fresh compile. Nothing in the
 * per-frame path releases them: {@link #frameAttemptDue(long)} is a pure query and
 * never changes a terminal state.
 *
 * <p>Every granted attempt must settle exactly once - by {@link #frameSucceeded},
 * {@link #frameFailed}, or {@link #attemptAbandoned} when the frame that was granted
 * the attempt ended without either (diagnosis T1-5e: a retry granted at the world
 * pass' head whose return seat never ran left the machine in BACKOFF forever,
 * because the outstanding flag was only ever cleared by a settle that could no
 * longer happen). An abandoned attempt counts as a failure: the attempt was
 * consumed and did not succeed, and honesty about that is what unsticks BACKOFF.
 *
 * <p>The budget numbers are the ruling's uncalibrated [estimate] values, named constants
 * here; changing one takes a new ruling, not a code review opinion.
 */
public final class PackActivationMachine {

    public enum State {
        OFF, COMPILE_FAILED, ACTIVE, BACKOFF, FAILED
    }

    /** Notified on every actual state change, after the change has been applied. */
    public interface TransitionListener {
        /**
         * @param packName    the selection the transition concerns (null when none)
         * @param from        the state before the transition
         * @param to          the state after the transition
         * @param reason      a short machine-stable reason token
         * @param failures    the activation's cumulative frame-failure count after the transition
         * @param frame       the seat frame the transition happened on
         */
        void onTransition(String packName, State from, State to, String reason,
                          long failures, long frame);
    }

    /** Seat frames to wait after the 1st consecutive frame failure. */
    public static final long FIRST_BACKOFF_FRAMES = 60L;
    /** Seat frames to wait after the 2nd consecutive frame failure. */
    public static final long SECOND_BACKOFF_FRAMES = 600L;
    /** The 3rd consecutive frame failure is terminal. */
    public static final int CONSECUTIVE_FAILURE_LIMIT = 3;
    /** Five frame failures within one activation are terminal regardless of streaks. */
    public static final int CUMULATIVE_FAILURE_LIMIT = 5;
    /** Consecutive successful frames that reset the consecutive-failure counter (only). */
    public static final long SUCCESS_STREAK_RESET_FRAMES = 1_200L;

    private final TransitionListener listener;

    private State state = State.OFF;
    private String selectedName;
    /** The reason token of the most recent transition (null before the first). */
    private String lastTransitionReason;

    // Per-activation budget.
    private int consecutiveFailures;
    private int cumulativeFailures;
    private long successStreak;
    private long backoffFramesRemaining;
    /** A frame attempt was granted by {@link #frameAttemptDue} and has not settled yet. */
    private boolean attemptOutstanding;
    /**
     * The world pass' attempt lost its frame buffer to an early submit (a mid-frame readback) while
     * the pass was still running. The pass' own end drops it without a verdict; see {@link #holdAttempt()}.
     */
    private boolean attemptHeld;
    private boolean firstFailurePending = true;

    // Lifetime counters (the VERIFY readings).
    private long activations;
    private long compileFailures;
    private long frameFailures;
    private long retries;
    private long failedTerminal;

    public PackActivationMachine(TransitionListener listener) {
        this.listener = listener == null ? (pack, from, to, reason, failures, frame) -> {
        } : listener;
    }

    public State state() {
        return state;
    }

    /** The selected pack's name, retained through BACKOFF / FAILED / COMPILE_FAILED. */
    public String selectedName() {
        return selectedName;
    }

    /**
     * The reason token of the most recent transition (the same token the transition
     * listener received), or null before the first transition. This is what the
     * shader pack screen shows next to a FAILED / COMPILE_FAILED state (ruling
     * Q-A section 7: the state and its reason are user-visible, not log-only).
     */
    public String lastTransitionReason() {
        return lastTransitionReason;
    }

    public long activations() {
        return activations;
    }

    public long compileFailures() {
        return compileFailures;
    }

    public long frameFailures() {
        return frameFailures;
    }

    public long retries() {
        return retries;
    }

    /** How many times a pack has entered the terminal FAILED state. */
    public long failedTerminal() {
        return failedTerminal;
    }

    /** The current activation's cumulative frame failures (the budget consumption). */
    public int cumulativeFailures() {
        return cumulativeFailures;
    }

    /**
     * A compile succeeded and the pack is live. This is also the release seat for
     * FAILED / COMPILE_FAILED: every explicit user route (selection change, option
     * apply, explicit re-selection) recompiles through here.
     */
    public void activated(String packName, long frame) {
        State from = state;
        selectedName = packName;
        activations++;
        consecutiveFailures = 0;
        cumulativeFailures = 0;
        successStreak = 0L;
        backoffFramesRemaining = 0L;
        attemptOutstanding = false;
        attemptHeld = false;
        firstFailurePending = true;
        state = State.ACTIVE;
        fire(packName, from, State.ACTIVE, "activated", frame);
    }

    /** A compile attempt failed; the selection is retained so the state stays visible. */
    public void compileFailed(String packName, long frame) {
        State from = state;
        selectedName = packName;
        compileFailures++;
        consecutiveFailures = 0;
        cumulativeFailures = 0;
        successStreak = 0L;
        backoffFramesRemaining = 0L;
        attemptOutstanding = false;
        attemptHeld = false;
        firstFailurePending = true;
        state = State.COMPILE_FAILED;
        fire(packName, from, State.COMPILE_FAILED, "compile_failed", frame);
    }

    /** The selection was cleared (packs off). No transition fires when already OFF. */
    public void cleared(long frame) {
        State from = state;
        String was = selectedName;
        int endedFailures = cumulativeFailures;
        selectedName = null;
        consecutiveFailures = 0;
        cumulativeFailures = 0;
        successStreak = 0L;
        backoffFramesRemaining = 0L;
        attemptOutstanding = false;
        attemptHeld = false;
        firstFailurePending = true;
        state = State.OFF;
        if (from != State.OFF) {
            // The log line reports the activation that just ended, not the reset budget.
            lastTransitionReason = "selection_cleared";
            listener.onTransition(was, from, State.OFF, "selection_cleared", endedFailures, frame);
        }
    }

    /**
     * The frame-entry query, called once per seat frame while a selection exists.
     * In ACTIVE every frame is due. In BACKOFF each call consumes one seat frame of
     * the wait; the call that completes the wait is the single retry attempt (counted
     * in {@link #retries()}) and is due. In OFF / COMPILE_FAILED / FAILED no frame is
     * ever due - in particular, polling this method cannot release a terminal state.
     * A due answer marks the attempt outstanding ({@link #attemptOutstanding()})
     * until it settles; while an attempt is outstanding no second attempt is granted.
     *
     * @return true when this seat frame must attempt a pack frame
     */
    public boolean frameAttemptDue(long frame) {
        if (attemptHeld) {
            return false;
        }
        switch (state) {
            case ACTIVE:
                attemptOutstanding = true;
                return true;
            case BACKOFF:
                if (attemptOutstanding) {
                    return false;
                }
                if (backoffFramesRemaining > 0L) {
                    backoffFramesRemaining--;
                }
                if (backoffFramesRemaining == 0L) {
                    retries++;
                    attemptOutstanding = true;
                    return true;
                }
                return false;
            default:
                return false;
        }
    }

    /** A pack frame was recorded successfully. */
    public void frameSucceeded(long frame) {
        attemptOutstanding = false;
        attemptHeld = false;
        if (state == State.BACKOFF) {
            State from = state;
            state = State.ACTIVE;
            fire(selectedName, from, State.ACTIVE, "retry_succeeded", frame);
        }
        if (state != State.ACTIVE) {
            return;
        }
        successStreak++;
        if (successStreak >= SUCCESS_STREAK_RESET_FRAMES) {
            consecutiveFailures = 0;
            successStreak = 0L;
        }
    }

    /**
     * A pack frame attempt threw. Applies the budget: the 1st consecutive failure
     * waits {@link #FIRST_BACKOFF_FRAMES} seat frames, the 2nd waits
     * {@link #SECOND_BACKOFF_FRAMES}, the 3rd consecutive - or the 5th cumulative of
     * the activation - is terminal FAILED.
     *
     * @return true when this is the activation's first frame failure (the caller logs
     *         it with a full stack trace; later failures log the summary only)
     */
    public boolean frameFailed(long frame) {
        attemptOutstanding = false;
        attemptHeld = false;
        frameFailures++;
        consecutiveFailures++;
        cumulativeFailures++;
        successStreak = 0L;
        boolean first = firstFailurePending;
        firstFailurePending = false;
        State from = state;
        if (consecutiveFailures >= CONSECUTIVE_FAILURE_LIMIT
                || cumulativeFailures >= CUMULATIVE_FAILURE_LIMIT) {
            state = State.FAILED;
            failedTerminal++;
            fire(selectedName, from, State.FAILED,
                    consecutiveFailures >= CONSECUTIVE_FAILURE_LIMIT
                            ? "consecutive_failure_limit" : "cumulative_failure_limit", frame);
        } else {
            backoffFramesRemaining = consecutiveFailures == 1
                    ? FIRST_BACKOFF_FRAMES : SECOND_BACKOFF_FRAMES;
            state = State.BACKOFF;
            fire(selectedName, from, State.BACKOFF, "frame_failed", frame);
        }
        return first;
    }

    /** Whether an attempt granted by {@link #frameAttemptDue} has not settled yet. */
    public boolean attemptOutstanding() {
        return attemptOutstanding;
    }

    /**
     * Settles an attempt whose frame ended without a settle (diagnosis T1-5e): the
     * attempt was granted - in BACKOFF, the single retry - but the seat that would
     * have reported its outcome never ran (the world pass died between its head and
     * its return, or the frame was abandoned at the seat close). The frame owner
     * calls this on every frame-exit path; it is a no-op unless an attempt is
     * actually outstanding, so a normally settled frame is never double-counted.
     * An abandoned attempt is accounted exactly like a failed one - it was consumed
     * and did not succeed - which is what releases BACKOFF instead of sticking it.
     *
     * @return true when an outstanding attempt was settled by this call
     */
    public boolean attemptAbandoned(long frame) {
        if (!attemptOutstanding) {
            return false;
        }
        frameFailed(frame);
        return true;
    }

    /**
     * Holds the outstanding attempt: the frame buffer it was granted on is being submitted early, for a
     * readback in the middle of the world pass. The pack did nothing wrong, so this is no failure; it
     * also cannot finish on that buffer, so no attempt is due for the rest of the pass. The pass' end
     * drops the hold ({@link #dropHeldAttempt()}); a pass that never ends is charged when the next one
     * starts ({@link #settleHeldAttempt}). A BACKOFF retry that was held is granted again next pass.
     */
    public void holdAttempt() {
        if (attemptOutstanding) {
            attemptOutstanding = false;
            attemptHeld = true;
        }
    }

    /**
     * The world pass already recorded its pack frame, ahead of a readback in the middle of the pass: no
     * second attempt is due before the pass ends. Released like a hold.
     */
    public void closePass() {
        attemptOutstanding = false;
        attemptHeld = true;
    }

    /** Whether the running world pass has no attempt left: cut off by an early submit, or recorded early. */
    public boolean attemptHeld() {
        return attemptHeld;
    }

    /** The world pass reached its end: a held attempt settles as neither success nor failure. */
    public void dropHeldAttempt() {
        attemptHeld = false;
    }

    /**
     * A new world pass starts. An attempt still held belongs to a pass that died before its end, and
     * counts as the frame failure it is.
     *
     * @return true when a held attempt was settled
     */
    public boolean settleHeldAttempt(long frame) {
        if (!attemptHeld) {
            return false;
        }
        frameFailed(frame);
        return true;
    }

    private void fire(String packName, State from, State to, String reason, long frame) {
        if (from == to) {
            return;
        }
        lastTransitionReason = reason;
        listener.onTransition(packName, from, to, reason, cumulativeFailures, frame);
    }
}
