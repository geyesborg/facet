package org.soutalab.facet.vulkan;

/**
 * Issue #1878 instrument: the always-on burst-window census of what
 * {@link VulkanContext#submitBatch} hands to the graphics queue.
 *
 * <p>The hang-burst separation this serves could previously read a batch's
 * composition only from the failure-only {@code FACET_BATCH_SUBMIT_DETAIL}
 * line: the roughly two thousand batches that succeeded in a burst left no
 * record at all, so a non-reproduction run (PREREG Band C) said nothing about
 * whether the burst's content mix had even matched the reproducing run's, and
 * a loss that surfaced only through a path that never printed the detail
 * (PREREG Band B) left the window unrecorded. This census closes both gaps:
 * it aggregates the per-entry content flags {@code submitBatch} already
 * computes for the detail string into counters over consecutive 30-second
 * windows - the burst window of the reproduction form is join to join+30 s,
 * and in the scripted reproduction schedule the world join falls inside the
 * session's early windows - and emits exactly one
 * {@code FACET_BURST_CENSUS} line per window, unconditionally.
 *
 * <p>Counters only: noting a batch is a fixed set of long additions. No
 * string is built per submit - the one formatting pass runs at window close
 * (or at device loss), never on the submit path. That restraint is itself
 * part of the instrument's contract: the {@code /k=} detail instrument it
 * complements builds its detail string on every submit, and that per-submit
 * formatting is one of the two timing-class deltas the #1878 re-plan left
 * standing, so this census must not add another one.
 *
 * <p>Device-free and clock-injected so the window arithmetic and the line
 * format stay unit-testable. Access follows the single-submitter discipline
 * of the submit path it rides: every call happens inside
 * {@code submitBatch} or on the failure path that batch's caller runs, and
 * no synchronisation is taken.
 */
final class BurstSubmitCensus {

    /** The burst window: 30 s from the window's first noted batch. */
    static final long WINDOW_NANOS = 30_000_000_000L;

    private boolean windowOpen;
    private long windowIndex;
    private long windowStartNanos;
    private long batches;
    private long entries;
    private long frameEntries;
    private long deferredEntries;
    private long presentsAtWindowStart;
    private long presentsAtLastNote;
    private long timelineAllocations;
    private long lastTimelineValue;
    private long textureStaging;
    private long uploadRing;
    private long resolver;
    private long frameGeneration;
    private long unflagged;

    /**
     * Notes one batch about to reach the queue. {@code presentSubmitsTotal}
     * is the caller's snapshot of the raw present-submit counter the
     * present seats keep ({@code VulkanContext.rawPresentSubmits}):
     * presents are not a submit-batch event, so the window's present count
     * is the counter's delta across the window, taken from these snapshots.
     * The flag counts are per-entry incidences of the content flags
     * {@code submitBatch} already computed (an entry carrying two flags
     * counts under both); {@code unflagged} counts the entries carrying
     * none. {@return the closed previous window's census line when this
     * batch arrives at or after its end - the batch itself is counted into
     * the fresh window that opens at its timestamp - or null when the
     * window this batch joins is still open}
     */
    String noteBatch(long nowNanos, int entryCount, int frameCount, int deferredCount,
            long presentSubmitsTotal, boolean timelineAllocated, long timelineValue,
            int textureCount, int uploadCount, int resolverCount, int generationCount,
            int unflaggedCount) {
        String closed = null;
        if (this.windowOpen && nowNanos - this.windowStartNanos >= WINDOW_NANOS) {
            closed = format("schedule", nowNanos);
            resetWindow();
            this.windowStartNanos = nowNanos;
        }
        if (!this.windowOpen) {
            this.windowOpen = true;
            this.windowStartNanos = nowNanos;
            this.presentsAtWindowStart = presentSubmitsTotal;
        }
        this.presentsAtLastNote = presentSubmitsTotal;
        this.batches++;
        this.entries += entryCount;
        this.frameEntries += frameCount;
        this.deferredEntries += deferredCount;
        if (timelineAllocated) {
            this.timelineAllocations++;
        }
        if (timelineValue != 0L) {
            this.lastTimelineValue = timelineValue;
        }
        this.textureStaging += textureCount;
        this.uploadRing += uploadCount;
        this.resolver += resolverCount;
        this.frameGeneration += generationCount;
        this.unflagged += unflaggedCount;
        return closed;
    }

    /**
     * The device-lost reading: the in-progress window's census line, marked
     * {@code closedBy=deviceLost}, so a loss inside the burst window leaves
     * the window's composition on record even when no failure line carries
     * it (PREREG Band B). The window is sealed: a later batch opens a fresh
     * one instead of resurrecting the lost window's counters.
     * {@return the line, or null when no window is open}
     */
    String noteDeviceLost(long nowNanos, long presentSubmitsTotal) {
        if (!this.windowOpen) {
            return null;
        }
        this.presentsAtLastNote = presentSubmitsTotal;
        String line = format("deviceLost", nowNanos);
        resetWindow();
        this.windowOpen = false;
        return line;
    }

    private void resetWindow() {
        this.windowIndex++;
        this.batches = 0L;
        this.entries = 0L;
        this.frameEntries = 0L;
        this.deferredEntries = 0L;
        this.presentsAtWindowStart = this.presentsAtLastNote;
        this.timelineAllocations = 0L;
        this.lastTimelineValue = 0L;
        this.textureStaging = 0L;
        this.uploadRing = 0L;
        this.resolver = 0L;
        this.frameGeneration = 0L;
        this.unflagged = 0L;
    }

    private String format(String closedBy, long nowNanos) {
        return formatCensus(this.windowIndex, (nowNanos - this.windowStartNanos) / 1_000_000L,
                closedBy, this.batches, this.entries, this.frameEntries, this.deferredEntries,
                this.presentsAtLastNote - this.presentsAtWindowStart,
                this.timelineAllocations, this.lastTimelineValue,
                this.textureStaging, this.uploadRing, this.resolver, this.frameGeneration,
                this.unflagged);
    }

    /** Pure formatter, kept apart so the exact line shape is testable on its own. */
    static String formatCensus(long windowIndex, long windowMillis, String closedBy,
            long batches, long entries, long frameEntries, long deferredEntries,
            long presentEntries, long timelineAllocations, long lastTimelineValue,
            long textureStaging, long uploadRing, long resolver, long frameGeneration,
            long unflagged) {
        return "FACET_BURST_CENSUS window=" + windowIndex
                + " windowMs=" + windowMillis
                + " closedBy=" + closedBy
                + " batches=" + batches
                + " entries=" + entries
                + " frame=" + frameEntries
                + " deferred=" + deferredEntries
                + " presents=" + presentEntries
                + " timelineAllocations=" + timelineAllocations
                + " lastTimelineValue=" + lastTimelineValue
                + " content{T=" + textureStaging
                + " U=" + uploadRing
                + " R=" + resolver
                + " G=" + frameGeneration
                + " none=" + unflagged + "}";
    }
}
