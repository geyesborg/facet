package org.soutalab.facet.vulkan;

import java.util.Locale;

/**
 * Per-frame split of one slow frame's unattributed time: {@code FACET_FRAME_SLOW}.
 * <p>
 * Why this exists (tail discrimination run, 2026-12-10): the run that separated the warm-window tail
 * spike found a 562 ms frame (world tick 411) whose named spans claimed about 7 ms in total - frame
 * passes 3.5 ms, winHead 0.1 ms, flush 0.5 ms - with the rest sitting inside the loop span
 * unattributed (about 225 ms) and outside every span (about 330 ms). The audit's Step 2B could clear
 * the integrated server's tick (every warm tick was calm) and the texture staging ring, but the GC
 * branch stayed undecidable for a structural reason: the only GC readout in the renderer,
 * {@code dGc} in {@link WinHeadSlowTimings}, is taken per <em>window head</em>, and this frame's
 * window head was 0.1 ms, so no GC delta for the frame that mattered was ever captured. The
 * discrimination table's last two rows - "a collection" versus "an outside pre-emption or an
 * unmarked driver block" - both need a frame-level CPU clock and a frame-level GC delta, and no
 * instrument took either at frame level.
 * <p>
 * Named in the {@link WinHeadSlowTimings} family rather than {@code FACET_FRAME_TAIL}: that tag
 * already belongs to the game loop's batch instrument ({@code GameLoopTiming} in forge122), whose
 * subject is the loop's parts over a batch of iterations, not one frame's remainder, and a shared
 * tag would mix the two in every log search that reads either.
 * <p>
 * This instrument takes them. While armed it snapshots, at every frame boundary, the client thread's
 * CPU time and the GC beans' totals - the same two reads {@link WinHeadSlowTimings} takes per window
 * head - and when one frame's wall time crosses the threshold it prints one line carrying that
 * frame's own parts: the wall time, the thread's CPU time inside the same interval, the off-CPU
 * remainder ({@code wall - cpu}), the GC count/time delta, the frame budget's named spans for the
 * frame (record, batch, submit, fence, slot, present, acquire, packRecord, the frame's slowest
 * window head), the budget's {@code other} remainder, the loop span's outside sample that this
 * boundary filed (total and its pacing / events / display / rest parts), and the last tick duration
 * {@link TickTimings} measured. The reading rule is the audit's table, one frame at a time:
 * <ul>
 * <li>{@code cpuMs} near {@code wallMs} with the named spans and {@code dGc} near zero: the thread
 *     was on-CPU in code no span covers - the chunk-load synchronous block is the named candidate,
 *     and {@code lastTickMs} plus {@code outsideMs[rest]} say which side of the boundary it sat on;</li>
 * <li>{@code cpuMs} far below {@code wallMs} with a {@code dGc} matching the gap: a stop-the-world
 *     collection paid for the frame;</li>
 * <li>{@code cpuMs} far below {@code wallMs} with {@code dGc} near zero: the thread was blocked off
 *     CPU outside the named waits - a driver block no span wraps, a contended lock, or an OS
 *     descheduling; the fence / slot / present / acquire columns clear the named waits first;</li>
 * <li>a named span carrying the time: the seat was instrumented all along and the window
 *     percentiles had averaged it away.</li>
 * </ul>
 * A value of {@code -1.0} is unmeasured, never zero: the first armed frame has no previous snapshot,
 * an unsupported CPU clock files {@code cpuMs} and {@code offCpuMs} as unmeasured rather than letting
 * a missing clock fake either an on-CPU or a stop-the-world reading, and the outside parts are
 * unmeasured on a run whose loop span filed no sample for the boundary.
 * <p>
 * Off unless asked for twice over, the rule {@link WinHeadSlowTimings} states for its own arming:
 * {@code -Dfacet.debug.probes=facet.vulkan.frameSlow} arms it, and it only measures on a run that
 * already pays for the frame budget ({@code frameBudget=true}), because the line's span columns are
 * the budget's own accumulators. While unarmed the frame path reads two static booleans per frame
 * and nothing else: no clock, no bean, no allocation. While armed the per-frame price is one thread
 * CPU read and one GC bean walk - the price the window-head instrument already pays per window -
 * plus the snapshot stores; printing is bounded by {@link #MAX_LINES}, and slow frames past the
 * budget are counted for the summary so the tail's length is never understated. The budget is
 * split by tick state (the tail leg of 2026-12-13, issue #1654): frames filed before the first
 * tick completes ({@code tick=0} - loading and menu frames, whose slow shapes are startup cost,
 * not the warm tail this instrument exists to name) draw on the small separate
 * {@link #MAX_PRE_TICK_LINES} budget, so a run whose startup alone produces more slow frames than
 * the whole old shared budget still prints its warm slow frames against the full
 * {@link #MAX_LINES}.
 * <p>
 * The line is P95/P99 material for release gate (3), not a verdict: the gate reads the warm frame's
 * percentiles, and a tail that lives outside the spans moves P99 while the span means stand still.
 * Naming which of the table's rows a slow frame sits in is what turns the next leg from a hunt into
 * a confirmation.
 */
public final class FrameSlowTimings {

    /** The {@code facet.vulkan.frameSlow} probe token: arm the instrument (subject to {@link #armed()}). */
    static final boolean FLAG = org.soutalab.facet.core.FacetDebugFlags.probeBool("facet.vulkan.frameSlow");

    /**
     * The threshold in nanoseconds: a frame slower than this prints.
     * <p>
     * 50 ms by default ({@code facet.vulkan.frameSlowMs} in the probe tokens): the steady frame is
     * single-digit milliseconds on both fixture GPUs, so the threshold sits an order of magnitude
     * above the noise, and it still catches the smallest spike the discrimination run separated
     * (47 ms is below it on purpose - that spike's seat, setupTerrain/stAsync, is already named by
     * the pass brackets, and the line budget is for the unexplained ones).
     */
    static final long THRESHOLD_NANOS = org.soutalab.facet.core.FacetDebugFlags
            .probeLong("facet.vulkan.frameSlowMs", 50L).longValue() * 1_000_000L;

    /** Lines printed per run for ticked (warm) frames; slow frames past the budget are counted, not printed. */
    static final int MAX_LINES = 32;

    /**
     * Lines printed per run for frames filed before the first tick completes ({@code tick=0}).
     * Startup slow frames keep a small sample for the record without consuming the warm budget.
     */
    static final int MAX_PRE_TICK_LINES = 8;

    private static final LineBudget BUDGET = new LineBudget();

    /** Whether the previous armed frame's snapshots exist; the first armed frame only snapshots. */
    private static boolean snapshotValid;
    private static long prevCpuNanos;
    private static long prevGcCount;
    private static long prevGcTimeMs;
    /** The slowest armed frame seen, printed or not; the summary carries it. */
    private static long worstWallNanos;

    private FrameSlowTimings() {
    }

    /**
     * {@return whether this instrument measures}: the operator armed it <em>and</em> the run already
     * pays for the frame budget. Resolved per call, for the same lazy-switch reason
     * {@link WinHeadSlowTimings#armed()} states.
     */
    public static boolean armed() {
        return FLAG && FrameBudgetTimings.enabled();
    }

    /** {@return whether a frame of {@code nanos} is over the printing threshold}. */
    static boolean overThreshold(long nanos) {
        return nanos > THRESHOLD_NANOS;
    }

    /**
     * {@return the off-CPU remainder of one frame}: the wall time the client thread was not on CPU.
     * -1 when the CPU clock was unmeasured - a missing clock must fake neither an on-CPU reading
     * (which would name uninstrumented code) nor a blocked reading (which would name a pause).
     */
    static long offCpuNanos(long wallNanos, long cpuNanos) {
        if (cpuNanos < 0L) {
            return -1L;
        }
        return Math.max(0L, wallNanos - cpuNanos);
    }

    /**
     * Files one frame and returns its {@code FACET_FRAME_SLOW} line, or {@code null} when the frame
     * was not slow, or was slow past the line budget (counted for the summary instead).
     * <p>
     * Called from {@link FrameBudgetTimings}' filing path on the client thread, once per frame, only
     * while {@link #armed()}. The CPU/GC snapshots advance on every armed frame, printed or not: the
     * deltas a slow frame reports must be that frame's own, not the sum since the last printed line.
     *
     * @param tickIndex    the tick counter the filing path supplies: {@link FrameTailTimings}' own
     *                     counter, which advances on every world tick whether or not any tick
     *                     instrument is armed. It must never be sourced from
     *                     {@link TickTimings#currentTickIndex()}: that counter stays 0 while
     *                     {@code TickTimings}' own switches are off, and this instrument arms on
     *                     its own probe alone, so a frameSlow-only run would print {@code tick=0}
     *                     on every line and file every warm frame against the pre-tick line
     *                     budget (issue #1654, the frameTail defect's sibling)
     * @param split        the frame's budget split, in {@link FrameBudgetTimings#split} order
     * @param outsideParts the loop span's outside sample this boundary filed, in
     *                     {@link FrameBudgetTimings#lastOutsideParts} order; negative entries are
     *                     unmeasured
     * @param lastTickNanos the last tick duration {@link TickTimings} measured, or a negative value
     *                     when the tick instrument measured none
     */
    static String noteFrame(long frameIndex, long tickIndex, long frameNanos, long[] split,
            long winHeadWorstNanos, long[] outsideParts, long lastTickNanos) {
        long cpuNow = WinHeadSlowTimings.currentThreadCpuNanos();
        long[] gcNow = WinHeadSlowTimings.gcTotals();
        Frame frame = new Frame();
        frame.frameIndex = frameIndex;
        frame.tickIndex = tickIndex;
        frame.wallNanos = frameNanos;
        frame.cpuNanos = snapshotValid && cpuNow >= 0L && prevCpuNanos >= 0L
                ? Math.max(0L, cpuNow - prevCpuNanos) : -1L;
        frame.dGcCount = snapshotValid ? Math.max(0L, gcNow[0] - prevGcCount) : -1L;
        frame.dGcMs = snapshotValid ? Math.max(0L, gcNow[1] - prevGcTimeMs) : -1L;
        frame.recordNanos = split[1];
        frame.batchNanos = split[2];
        frame.submitNanos = split[3];
        frame.fenceNanos = split[4];
        frame.slotNanos = split[5];
        frame.presentNanos = split[6];
        frame.acquireNanos = split[7];
        frame.packRecordNanos = split[8];
        frame.winHeadWorstNanos = winHeadWorstNanos;
        frame.otherNanos = split[11];
        frame.outsideNanos = outsideParts[0];
        frame.outsidePacingNanos = outsideParts[1];
        frame.outsideEventsNanos = outsideParts[2];
        frame.outsideDisplayNanos = outsideParts[3];
        frame.outsideRestNanos = outsideParts[4];
        frame.lastTickNanos = lastTickNanos;
        prevCpuNanos = cpuNow;
        prevGcCount = gcNow[0];
        prevGcTimeMs = gcNow[1];
        snapshotValid = true;
        if (frameNanos > worstWallNanos) {
            worstWallNanos = frameNanos;
        }
        return evaluate(frame, BUDGET);
    }

    /** Applies the threshold and the line budget to one frame and formats its line. */
    static String evaluate(Frame frame, LineBudget budget) {
        if (!overThreshold(frame.wallNanos)) {
            return null;
        }
        if (!budget.claim(frame.tickIndex > 0L)) {
            return null;
        }
        installSummaryHook();
        return formatLine(frame);
    }

    /** Builds the printed line from one slow frame's measured parts. Pure, so the format is testable. */
    static String formatLine(Frame f) {
        return "[Facet] FACET_FRAME_SLOW frame=" + f.frameIndex
                + " tick=" + f.tickIndex
                + " wallMs=" + ms(f.wallNanos)
                + " cpuMs=" + msOrUnmeasured(f.cpuNanos)
                + " offCpuMs=" + msOrUnmeasured(offCpuNanos(f.wallNanos, f.cpuNanos))
                + " dGc=" + (f.dGcCount < 0L ? "-1/-1" : f.dGcCount + "/" + f.dGcMs)
                + " spansMs[record=" + ms(f.recordNanos)
                + " batch=" + ms(f.batchNanos)
                + " submit=" + ms(f.submitNanos)
                + " fence=" + ms(f.fenceNanos)
                + " slot=" + ms(f.slotNanos)
                + " present=" + ms(f.presentNanos)
                + " acquire=" + ms(f.acquireNanos)
                + " packRecord=" + ms(f.packRecordNanos)
                + " winHeadWorst=" + ms(f.winHeadWorstNanos) + "]"
                + " otherMs=" + ms(f.otherNanos)
                + " outsideMs[total=" + msOrUnmeasured(f.outsideNanos)
                + " pacing=" + msOrUnmeasured(f.outsidePacingNanos)
                + " events=" + msOrUnmeasured(f.outsideEventsNanos)
                + " display=" + msOrUnmeasured(f.outsideDisplayNanos)
                + " rest=" + msOrUnmeasured(f.outsideRestNanos) + "]"
                + " lastTickMs=" + msOrUnmeasured(f.lastTickNanos);
    }

    /**
     * {@return the run's summary line}, or {@code null} when no frame ever crossed the threshold.
     * The suppressed count and the worst wall are the parts that matter: a run whose tail is longer
     * than the line budget must say so, and the worst frame's size is the P99 the gate reads.
     */
    static String summaryLine() {
        if (BUDGET.printed() == 0 && BUDGET.suppressed() == 0) {
            return null;
        }
        return "[Facet] FACET_FRAME_SLOW_SUMMARY printed=" + BUDGET.printed()
                + " suppressed=" + BUDGET.suppressed()
                + " thresholdMs=" + (THRESHOLD_NANOS / 1_000_000L)
                + " worstWallMs=" + ms(worstWallNanos);
    }

    private static boolean summaryHookInstalled;

    /**
     * Prints {@link #summaryLine()} at process exit, through the descriptor the process was started
     * with - the mechanism and the reason are {@link WinHeadSlowTimings}' (Forge's Log4j teardown
     * stops the appenders a plain {@code System.out} print would need). Registered once, on the
     * first printed line; a JVM that refuses the hook loses only the summary, never a frame.
     */
    static void installSummaryHook() {
        if (summaryHookInstalled) {
            return;
        }
        summaryHookInstalled = true;
        try {
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                String line = summaryLine();
                if (line == null) {
                    return;
                }
                try {
                    java.io.PrintStream stream = new java.io.PrintStream(
                            new java.io.FileOutputStream(java.io.FileDescriptor.out), true,
                            java.nio.charset.StandardCharsets.UTF_8);
                    stream.println(line);
                    stream.flush();
                } catch (RuntimeException | LinkageError error) {
                    System.out.println(line);
                }
            }, "facet-frame-slow"));
        } catch (RuntimeException | LinkageError ignored) {
            // Shutting down already: the hook is a reporting nicety, not frame work.
        }
    }

    private static String ms(long nanos) {
        return String.format(Locale.ROOT, "%.1f", nanos / 1_000_000.0D);
    }

    /** {@return the millisecond form of a possibly-unmeasured value}: negative is -1.0, never -0.0. */
    private static String msOrUnmeasured(long nanos) {
        return nanos < 0L ? "-1.0" : ms(nanos);
    }

    /** One slow frame's measured parts, filled by {@link #noteFrame} at the frame's filing. */
    static final class Frame {
        long frameIndex;
        long tickIndex;
        long wallNanos;
        /** The client thread's CPU time inside the frame interval; -1 when unmeasured. */
        long cpuNanos;
        /** GC collections inside the frame interval; -1 when unmeasured (the first armed frame). */
        long dGcCount;
        long dGcMs;
        long recordNanos;
        long batchNanos;
        long submitNanos;
        long fenceNanos;
        long slotNanos;
        long presentNanos;
        long acquireNanos;
        long packRecordNanos;
        long winHeadWorstNanos;
        long otherNanos;
        /** The loop span's outside sample for this boundary; negative entries are unmeasured. */
        long outsideNanos;
        long outsidePacingNanos;
        long outsideEventsNanos;
        long outsideDisplayNanos;
        long outsideRestNanos;
        /** The last tick {@link TickTimings} measured; negative when it measured none. */
        long lastTickNanos;
    }

    /**
     * The line budget, split by tick state: the first {@link #MAX_LINES} slow ticked frames and
     * the first {@link #MAX_PRE_TICK_LINES} slow pre-tick frames print; the rest are counted.
     * {@link #printed()} reports the sum across both budgets, so the summary line's fields keep
     * their meaning for existing readers.
     */
    static final class LineBudget {
        private int printedTicked;
        private int printedPreTick;
        private int suppressed;

        /**
         * {@return whether this slow frame may print}; a refusal is itself counted.
         *
         * @param ticked whether at least one tick had completed when the frame was filed
         *               ({@code tick > 0}); pre-tick frames draw on the separate startup budget
         */
        boolean claim(boolean ticked) {
            if (ticked) {
                if (this.printedTicked < MAX_LINES) {
                    this.printedTicked++;
                    return true;
                }
            } else if (this.printedPreTick < MAX_PRE_TICK_LINES) {
                this.printedPreTick++;
                return true;
            }
            this.suppressed++;
            return false;
        }

        int printed() {
            return this.printedTicked + this.printedPreTick;
        }

        int suppressed() {
            return this.suppressed;
        }
    }
}
