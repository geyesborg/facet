package org.soutalab.facet.vulkan;

import java.util.Locale;

/**
 * Per-frame correlation row for the warm tail: {@code FACET_FRAME_TAIL}.
 * <p>
 * Why this exists (facet-comptail-1213, release gate conditions (2)/(3)): the HD Comp P99
 * residual at tip {@code c4ded6f79} was separated statically into a primary seat - the
 * frames-in-flight fence wait, which is GPU-throughput time showing up as a wait - and an
 * amplifier, the shadow cadence: frames that rebuild the shadow map carry roughly +10 ms of
 * extra record and the shadow pass's GPU time, and the fence coupling pushes that cost into
 * the following frames' wall time. Neither seat could be confirmed per frame, because the
 * instruments each held only one side of the correlation: {@link FrameBudgetTimings} files
 * the fence wait per frame but knows nothing about the shadow decision, the pass split
 * ({@link FramePassTimings}) files the pack executor's CPU brackets per frame but prints
 * only window aggregates, the shadow controller's decision was visible only as run totals
 * in {@code FACET_SHADOW_CACHE}, and {@link FrameSlowTimings} - the one per-frame line -
 * prints at most {@code MAX_LINES} slow frames, which the tail leg of 2026-12-13
 * (issue #1654) showed can be spent before the warm window even starts.
 * <p>
 * This instrument joins the sides on one line. For every frame whose wall time crosses the
 * threshold it prints the frame index, the tick index, the shadow decision the pack executor
 * took for that frame ({@code rebuilt} / {@code reused} / {@code partial} / {@code none}),
 * the frame's fence wait, the frame's pack executor CPU time and its shadow / gbuffers /
 * fullscreen parts (the {@code packExec*} brackets of {@link FramePassTimings}), and the
 * most recently harvested pack GPU stage times (shadow / gbuffers / fullscreen) from the
 * executor's own stage timestamp pool. The reading the leg design (facet-comptail-1213
 * RESULT section 5) asks for is then a grep, not a reconstruction: do the warm tail frames
 * carry {@code shadow=rebuilt}, and does {@code fenceMs} grow on the frames that follow
 * them?
 * <p>
 * Provenance and phase, stated plainly because the columns are not all the same frame's
 * measurement in the same sense:
 * <ul>
 * <li>{@code fenceMs} and {@code wallMs} are this frame's own, from
 *     {@link FrameBudgetTimings}' filing - the same values its window line aggregates;</li>
 * <li>{@code shadow} is the decision {@code PackFrameExecutor} published for the pack frame
 *     it executed inside this budget frame (see {@link #noteShadowDecision}); a run with no
 *     shadow pass files {@code none}, and a frame the executor never visited keeps the last
 *     published decision, which the summary's decision counts expose;</li>
 * <li>{@code packExecMs} and its parts are the most recent pass frame
 *     {@link FramePassTimings} filed when this budget frame closed. The pass frame and the
 *     budget frame are offset by half a frame (the same offset {@code otherSplit} documents),
 *     so these are the pack CPU spans of the frame whose world pass this budget frame's
 *     boundary closed, not a window mean;</li>
 * <li>{@code packGpuMs} is the executor's stage-timestamp harvest: GPU durations read back
 *     from the query pool when a frame slot's fence completed, so they belong to a frame
 *     some frames earlier - the same readback lag the budget's {@code terrainGpu} column
 *     carries, and the reason the column is a comparison (is the GPU stage time large on
 *     the harvested frames at all) rather than a per-frame identity. The fullscreen part
 *     sums the deferred, composite and final stages, which are the pack's fullscreen chain;
 *     the executor has no stage literally named fullscreen.</li>
 * </ul>
 * A value of {@code -1.0} is unmeasured, never zero: no harvest yet, a stage absent from the
 * harvested frame, or the pass split off. A harvested shadow time of {@code 0.0} is a real
 * measurement - the executor files 0 for a reuse frame, whose shadow stage never ran.
 * <p>
 * Off unless asked for twice over, the rule {@link FrameSlowTimings} states for its own
 * arming: {@code -Dfacet.debug.probes=facet.vulkan.frameTail} arms it, and it only measures
 * on a run that already pays for the frame budget ({@code frameBudget=true}), because the
 * fence column is the budget's own accumulator. The threshold is
 * {@code facet.vulkan.frameTailMs} in the probe tokens (default 25 ms: the steady HD Comp
 * frame is ~45 ms of which the tail frames are the ones above the pack's own cadence swing,
 * and 25 ms keeps the line count at the cadence's rebuilt frames plus the true tail rather
 * than every frame). While unarmed the frame path reads two static booleans per frame; the
 * executor's two publish calls are one volatile store each, taken only when the caller
 * already computed the values for its own instruments. Printing is bounded by
 * {@link #MAX_LINES} for ticked frames with a separate small pre-tick budget, the split
 * {@link FrameSlowTimings} adopted for issue #1654, and slow frames past the budget are
 * counted for the summary.
 * <p>
 * The line is evidence for release gate (2)/(3), not a verdict: it names which frames paid
 * for the shadow rebuild and what the fence did around them, and the leg's percentiles over
 * the {@code shadow} split are what confirms or refutes the cadence amplifier.
 */
public final class FrameTailTimings {

    /** The {@code facet.vulkan.frameTail} probe token: arm the instrument (subject to {@link #armed()}). */
    static final boolean FLAG = org.soutalab.facet.core.FacetDebugFlags.probeBool("facet.vulkan.frameTail");

    /** The threshold in nanoseconds: a frame slower than this prints its correlation row. */
    static final long THRESHOLD_NANOS = org.soutalab.facet.core.FacetDebugFlags
            .probeLong("facet.vulkan.frameTailMs", 25L).longValue() * 1_000_000L;

    /** Lines printed per run for ticked (warm) frames; slow frames past the budget are counted, not printed. */
    static final int MAX_LINES = 256;

    /** Lines printed per run for frames filed before the first tick completes ({@code tick=0}). */
    static final int MAX_PRE_TICK_LINES = 8;

    /** Shadow decision codes published by the pack executor; see {@link #noteShadowDecision(int)}. */
    public static final int SHADOW_UNKNOWN = -1;
    /** The frame's pack has no shadow stage decision (no shadow pass, or none published yet). */
    public static final int SHADOW_NONE = 0;
    /** The shadow map was fully re-rendered this frame. */
    public static final int SHADOW_REBUILT = 1;
    /** The cached shadow map was fully reused; the shadow stage did not run. */
    public static final int SHADOW_REUSED = 2;
    /** A partial update ran (dynamic overlay over the cached static shadow). */
    public static final int SHADOW_PARTIAL = 3;

    private static final LineBudget BUDGET = new LineBudget();

    /** The last shadow decision the pack executor published; {@link #SHADOW_NONE} until it does. */
    private static volatile int lastShadowDecision = SHADOW_NONE;
    /** How many decisions of each code have been published, indexed by code + 1. */
    private static final long[] decisionCounts = new long[5];

    /** The most recent harvested pack GPU stage times; -1 until the first harvest lands. */
    private static volatile long gpuShadowNanos = -1L;
    private static volatile long gpuGbuffersNanos = -1L;
    private static volatile long gpuFullscreenNanos = -1L;

    private FrameTailTimings() {
    }

    /**
     * {@return whether this instrument measures}: the operator armed it <em>and</em> the run already
     * pays for the frame budget. Resolved per call, for the same lazy-switch reason
     * {@link FrameSlowTimings#armed()} states.
     */
    public static boolean armed() {
        return FLAG && FrameBudgetTimings.enabled();
    }

    /** {@return whether a frame of {@code nanos} is over the printing threshold}. */
    static boolean overThreshold(long nanos) {
        return nanos > THRESHOLD_NANOS;
    }

    /**
     * Publishes one pack frame's shadow decision. Called by {@code PackFrameExecutor} on the
     * client thread, once per pack frame that has a shadow pass, with the
     * {@code ShadowMapReuseController.Action} it decided for that frame translated to one of
     * the {@code SHADOW_*} codes. Frames without a shadow pass publish nothing and keep the
     * previous decision; a run that never executes a pack frame files {@code none}.
     */
    public static void noteShadowDecision(int decision) {
        lastShadowDecision = decision;
        if (decision >= SHADOW_UNKNOWN && decision <= SHADOW_PARTIAL) {
            decisionCounts[decision + 1]++;
        }
    }

    /**
     * Publishes the pack GPU stage times of one harvested frame, from the executor's stage
     * timestamp readback. Each value is that harvested frame's own GPU duration for the
     * stage, or -1 when the stage was absent from the harvest (the executor files a real 0
     * for a reuse frame's shadow stage, so -1 stays reserved for "not measured"). The
     * fullscreen value is the sum of the deferred, composite and final stage times.
     */
    public static void notePackGpuTimings(long shadowNanos, long gbuffersNanos, long fullscreenNanos) {
        gpuShadowNanos = shadowNanos;
        gpuGbuffersNanos = gbuffersNanos;
        gpuFullscreenNanos = fullscreenNanos;
    }

    /** {@return the shadow decision name a correlation row prints for {@code decision}}. */
    static String shadowName(int decision) {
        return switch (decision) {
            case SHADOW_REBUILT -> "rebuilt";
            case SHADOW_REUSED -> "reused";
            case SHADOW_PARTIAL -> "partial";
            default -> "none";
        };
    }

    /**
     * Files one frame and returns its {@code FACET_FRAME_TAIL} line, or {@code null} when the
     * frame was not over the threshold, or was over it past the line budget (counted for the
     * summary instead).
     * <p>
     * Called from {@link FrameBudgetTimings}' filing path on the client thread, once per
     * frame, only while {@link #armed()}. The pack CPU parts are read from
     * {@link FramePassTimings}' last filed pass frame at this moment; the shadow decision and
     * the GPU stage times are the latest values the executor published (see the class comment
     * for the phase each one carries).
     *
     * @param split the frame's budget split, in {@link FrameBudgetTimings#split} order
     */
    static String noteFrame(long frameIndex, long tickIndex, long frameNanos, long[] split) {
        Row row = new Row();
        row.frameIndex = frameIndex;
        row.tickIndex = tickIndex;
        row.wallNanos = frameNanos;
        row.shadowDecision = lastShadowDecision;
        row.fenceNanos = split[4];
        row.packExecNanos = FramePassTimings.lastFrameBracketNanos("packExec");
        row.packExecShadowNanos = FramePassTimings.lastFrameBracketNanos("packExecShadow");
        row.packExecGbuffersNanos = FramePassTimings.lastFrameBracketNanos("packExecGbuffers");
        row.packExecFullscreenNanos = FramePassTimings.lastFrameBracketNanos("packExecFullscreen");
        row.gpuShadowNanos = gpuShadowNanos;
        row.gpuGbuffersNanos = gpuGbuffersNanos;
        row.gpuFullscreenNanos = gpuFullscreenNanos;
        return evaluate(row, BUDGET);
    }

    /** Applies the threshold and the line budget to one frame and formats its line. */
    static String evaluate(Row row, LineBudget budget) {
        if (!overThreshold(row.wallNanos)) {
            return null;
        }
        if (!budget.claim(row.tickIndex > 0L)) {
            return null;
        }
        installSummaryHook();
        return formatLine(row);
    }

    /** Builds the printed line from one frame's measured parts. Pure, so the format is testable. */
    static String formatLine(Row r) {
        return "[Facet] FACET_FRAME_TAIL frame=" + r.frameIndex
                + " tick=" + r.tickIndex
                + " wallMs=" + ms(r.wallNanos)
                + " shadow=" + shadowName(r.shadowDecision)
                + " fenceMs=" + ms(r.fenceNanos)
                + " packExecMs=" + msOrUnmeasured(r.packExecNanos)
                + " packExecPartsMs[shadow=" + msOrUnmeasured(r.packExecShadowNanos)
                + " gbuffers=" + msOrUnmeasured(r.packExecGbuffersNanos)
                + " fullscreen=" + msOrUnmeasured(r.packExecFullscreenNanos) + "]"
                + " packGpuMs[shadow=" + msOrUnmeasured(r.gpuShadowNanos)
                + " gbuffers=" + msOrUnmeasured(r.gpuGbuffersNanos)
                + " fullscreen=" + msOrUnmeasured(r.gpuFullscreenNanos) + "]";
    }

    /**
     * {@return the run's summary line}, or {@code null} when no frame ever crossed the threshold.
     * The decision counts are the cross-check on the rows: they count decisions the executor
     * published, so a run whose rows claim {@code reused} throughout while the counts show
     * rebuilds is a phase problem in this instrument, not a cadence finding.
     */
    static String summaryLine() {
        if (BUDGET.printed() == 0 && BUDGET.suppressed() == 0) {
            return null;
        }
        return "[Facet] FACET_FRAME_TAIL_SUMMARY printed=" + BUDGET.printed()
                + " suppressed=" + BUDGET.suppressed()
                + " thresholdMs=" + (THRESHOLD_NANOS / 1_000_000L)
                + " shadowDecisions[rebuilt=" + decisionCounts[SHADOW_REBUILT + 1]
                + " reused=" + decisionCounts[SHADOW_REUSED + 1]
                + " partial=" + decisionCounts[SHADOW_PARTIAL + 1] + "]";
    }

    private static boolean summaryHookInstalled;

    /** Prints {@link #summaryLine()} at process exit; the mechanism is {@link FrameSlowTimings}'. */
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
            }, "facet-frame-tail"));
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

    /** One frame's correlation parts, filled by {@link #noteFrame} at the frame's filing. */
    static final class Row {
        long frameIndex;
        long tickIndex;
        long wallNanos;
        int shadowDecision;
        long fenceNanos;
        long packExecNanos;
        long packExecShadowNanos;
        long packExecGbuffersNanos;
        long packExecFullscreenNanos;
        long gpuShadowNanos;
        long gpuGbuffersNanos;
        long gpuFullscreenNanos;
    }

    /**
     * The line budget, split by tick state in the shape {@link FrameSlowTimings.LineBudget}
     * established for issue #1654: ticked frames draw on {@link #MAX_LINES}, pre-tick frames
     * on {@link #MAX_PRE_TICK_LINES}, and refusals are counted either way.
     */
    static final class LineBudget {
        private int printedTicked;
        private int printedPreTick;
        private int suppressed;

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
