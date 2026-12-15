package org.soutalab.facet.vulkan;

import org.soutalab.facet.vulkan.hal.SlabAllocator;

import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.util.Locale;

/**
 * Threshold-triggered split of one slow window head: {@code FACET_WINHEAD_SLOW}.
 * <p>
 * Why this exists (S3 tail-hunt audit, 2026-12-09): the record bucket's warm-window spikes live inside
 * {@code Lane2ImmediateRecorder.recordImmediateOnlyPass}'s {@code winHead} bracket - tick 415 measured
 * winRecord 105.1 ms of which winHead was 104.8 ms, on the CPU clock as well as the wall clock - but the
 * only instrument that splits winHead, {@code FACET_WINDOW_SPLIT}, reports run-cumulative per-window
 * <em>means</em>, so a single 100 ms window is averaged into invisibility and no line says which identity
 * paid, or whether anything was created while it paid. This instrument answers that for the individual
 * window: when one window's head takes longer than the threshold (default 20 ms,
 * {@code -Dfacet.vulkan.winheadSlowMs}), it prints one line with that window's own segment times (the
 * window split's marks, taken for this window whether or not the split's own report is on), the
 * first-use flags that separate the candidate seats (chain-pair generation delta, extra colour slots
 * added, shared-depth creation, default-pair creation, newly published names), and the deltas of the
 * three outside counters the discrimination table needs: pipeline creations (a creation burst inside
 * the window), slab creations (the pair's allocation seat), and the GC beans' collection count/time
 * (a stop-the-world pause shows up as wall time the CPU clock and every segment miss).
 * <p>
 * Off unless asked for twice over: {@code -Dfacet.vulkan.winheadSlow=true} arms it, and it only
 * measures on a run that already pays for the frame instruments ({@code frameBudget=true} or the pass
 * timings on) - the same rule {@link FrameBudgetTimings} states for its neighbours, because a normal
 * run must not pay clock reads for a hunt it did not join. While unarmed the window path reads one
 * static boolean per window and nothing else: no clock, no bean, no allocation. While armed but under
 * the threshold the cost is the window split's own marks plus four counter reads a window, and nothing
 * is printed. At most {@link #MAX_LINES} lines print per run; further slow windows are counted and
 * carried by the summary, so a pathological run cannot turn the diagnostic into the log's own problem.
 * <p>
 * The line is a discrimination instrument, not a verdict: it names which segment and which flags a
 * slow window carried, and the audit's table reads the seat off that shape (pair segment + generation
 * delta = first pair/slab creation; publish segment + publishedNew = first publication; hud segment on
 * identity 0 = the HUD cache back-face acquire; cpuMs far below windowMs with a matching GC delta = a
 * collection; the same with no delta anywhere = an outside pre-emption or an unmarked driver block).
 * A slow window whose time sits in no named segment is itself a result: the marks grow, the window
 * runs again.
 */
public final class WinHeadSlowTimings {

    /** {@code -Dfacet.vulkan.winheadSlow=true}: arm the instrument (subject to {@link #armed()}). */
    static final boolean FLAG = org.soutalab.facet.core.FacetDebugFlags.probeBool("facet.vulkan.winheadSlow");

    /**
     * The threshold in nanoseconds: a window head slower than this prints.
     * <p>
     * 20 ms by default ({@code -Dfacet.vulkan.winheadSlowMs}): winHead's steady value is 0.1-0.3 ms, so
     * the threshold sits two orders of magnitude above the noise and still catches the smallest spike
     * the audit separated (15.5 ms is below it on purpose - that window's shape is already known to be
     * the same seat's smaller sibling, and the line budget is for the unexplained ones).
     */
    static final long THRESHOLD_NANOS = org.soutalab.facet.core.FacetDebugFlags
            .probeLong("facet.vulkan.winheadSlowMs", 20L).longValue() * 1_000_000L;

    /** Lines printed per run; slow windows past the budget are counted, not printed. */
    static final int MAX_LINES = 32;

    private static final LineBudget BUDGET = new LineBudget();

    private WinHeadSlowTimings() {
    }

    /**
     * {@return whether this window path measures}: the operator armed the instrument <em>and</em> the
     * run already pays for a frame instrument. Resolved per call rather than latched, because
     * {@link FramePassTimings}' switches resolve lazily from the harness and an early latch would pin
     * them at whatever an unrelated class load happened to see first.
     */
    public static boolean armed() {
        return FLAG && (FrameBudgetTimings.enabled() || FramePassTimings.enabled());
    }

    /** {@return whether a window head of {@code nanos} is over the printing threshold}. */
    static boolean overThreshold(long nanos) {
        return nanos > THRESHOLD_NANOS;
    }

    /** {@return the chain-pair generation delta a window carries}: never negative, 0 when unread. */
    static long pairGenerationDelta(long generationAtOpen, long generationAtClose) {
        return Math.max(0L, generationAtClose - generationAtOpen);
    }

    /**
     * Opens a capture for one window head. Called only while {@link #armed()}, so the bean walk and the
     * CPU clock read it performs are part of the armed price, never of a normal run's.
     */
    static Capture openCapture() {
        return new Capture();
    }

    /**
     * Closes one window head and returns its {@code FACET_WINHEAD_SLOW} line, or {@code null} when the
     * window was not slow, or was slow past the line budget (counted for the summary instead).
     *
     * @param pipeNow  pipeline creations so far, read by the caller from {@link VulkanContext} so this
     *                 class never loads it on the test path
     * @param slabNow  slab creations so far, read by the caller from {@link SlabAllocator}
     */
    static String evaluate(Capture capture, Window window, long wallNanos, long pipeNow, long slabNow) {
        if (!overThreshold(wallNanos)) {
            return null;
        }
        if (!BUDGET.claim()) {
            return null;
        }
        long cpuNanos = cpuDelta(capture.cpuStartNanos);
        if (cpuNanos < 0L) {
            // Unmeasured is filed as the wall interval: printing a zero or a negative would read as a
            // stop-the-world pause to the discrimination table, which is the one seat a missing CPU
            // clock must never fake.
            cpuNanos = wallNanos;
        }
        long[] gc = gcTotals();
        return formatLine(window, wallNanos, cpuNanos,
                Math.max(0L, pipeNow - capture.pipeCreations),
                Math.max(0L, slabNow - capture.slabCreations),
                Math.max(0L, gc[0] - capture.gcCount),
                Math.max(0L, gc[1] - capture.gcTimeMs));
    }

    /** Builds the printed line from one slow window's measured parts. Pure, so the format is testable. */
    static String formatLine(Window w, long wallNanos, long cpuNanos, long dPipe, long dSlab,
            long dGcCount, long dGcMs) {
        return "[Facet] FACET_WINHEAD_SLOW frame=" + w.frameId
                + " tick=" + w.tick
                + " windowMs=" + ms(wallNanos)
                + " cpuMs=" + ms(cpuNanos)
                + " identity=0x" + Long.toHexString(w.identity)
                + " chain=" + (w.chain ? 1 : 0)
                + " hudBack=" + (w.hudBack ? 1 : 0)
                + " route=" + us(w.routeNanos)
                + " pair=" + us(w.pairNanos)
                + " sync=" + us(w.syncNanos)
                + " trans=" + us(w.transNanos)
                + " clear=" + us(w.clearNanos)
                + " fb=" + us(w.fbNanos)
                + " publish=" + us(w.publishNanos)
                + " hud=" + us(w.hudNanos)
                + " flags[pairGenDelta=" + w.pairGenDelta
                + " extrasAdded=" + w.extrasAdded
                + " sharedDepthCreated=" + (w.sharedDepthCreated ? 1 : 0)
                + " offTargetCreated=" + (w.offTargetCreated ? 1 : 0)
                + " publishedNew=" + w.publishedNew + "]"
                + " dPipe=" + dPipe
                + " dSlab=" + dSlab
                + " dGc=" + dGcCount + "/" + dGcMs
                + " groups=" + w.groups;
    }

    /**
     * {@return the run's summary line}, or {@code null} when no window ever crossed the threshold.
     * The suppressed count is the part that matters most: a run whose tail is longer than the line
     * budget must say so, or the printed lines read as the whole tail.
     */
    static String summaryLine() {
        if (BUDGET.printed() == 0 && BUDGET.suppressed() == 0) {
            return null;
        }
        return "[Facet] FACET_WINHEAD_SLOW_SUMMARY printed=" + BUDGET.printed()
                + " suppressed=" + BUDGET.suppressed()
                + " thresholdMs=" + (THRESHOLD_NANOS / 1_000_000L);
    }

    private static boolean summaryHookInstalled;

    /**
     * Prints {@link #summaryLine()} at process exit, through the descriptor the process was started
     * with - the mechanism and the reason are the window split's (Forge's Log4j teardown stops the
     * appenders a plain {@code System.out} print would need). Registered once, on the first armed
     * window; a JVM that refuses the hook loses only the summary, never a frame.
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
            }, "facet-winhead-slow"));
        } catch (RuntimeException | LinkageError ignored) {
            // Shutting down already: the hook is a reporting nicety, not frame work.
        }
    }

    private static final ThreadMXBean THREAD_BEAN = ManagementFactory.getThreadMXBean();
    private static final boolean THREAD_CPU_SUPPORTED = THREAD_BEAN.isCurrentThreadCpuTimeSupported();
    private static final java.util.List<GarbageCollectorMXBean> GC_BEANS =
            ManagementFactory.getGarbageCollectorMXBeans();

    /** {@return the calling thread's CPU time in nanoseconds}, or -1 when the platform cannot say. */
    static long currentThreadCpuNanos() {
        if (!THREAD_CPU_SUPPORTED) {
            return -1L;
        }
        return THREAD_BEAN.getCurrentThreadCpuTime();
    }

    /**
     * {@return the CPU time since a capture opened}, or -1 when either read was unavailable (the
     * platform cannot time the thread); {@link #evaluate} maps the -1 onto the wall interval.
     */
    private static long cpuDelta(long cpuStartNanos) {
        if (cpuStartNanos < 0L) {
            return -1L;
        }
        long now = currentThreadCpuNanos();
        return now < 0L ? -1L : Math.max(0L, now - cpuStartNanos);
    }

    /** {@return the GC beans' summed collection count and collection time in milliseconds}. */
    static long[] gcTotals() {
        long count = 0L;
        long timeMs = 0L;
        for (GarbageCollectorMXBean bean : GC_BEANS) {
            long beanCount = bean.getCollectionCount();
            if (beanCount > 0L) {
                count += beanCount;
            }
            long beanTime = bean.getCollectionTime();
            if (beanTime > 0L) {
                timeMs += beanTime;
            }
        }
        return new long[] {count, timeMs};
    }

    private static String ms(long nanos) {
        return String.format(Locale.ROOT, "%.1f", nanos / 1_000_000.0D);
    }

    private static long us(long nanos) {
        return nanos / 1000L;
    }

    /**
     * One window head's start-of-window counter snapshots. The outside counters (pipeline creations,
     * slab creations) are read by the caller and filed through {@link #noteCounters}, so this class
     * loads neither {@link VulkanContext} nor the allocator on a path that only formats lines.
     */
    static final class Capture {
        final long cpuStartNanos = currentThreadCpuNanos();
        final long gcCount;
        final long gcTimeMs;
        long pipeCreations;
        long slabCreations;
        /** The pair-owning target's generation total at the routing's start; 0 when no target applies. */
        long pairGeneration;
        /** Shared depth images held when the routing started. */
        int sharedDepths;
        /** Published-name creations when the routing started. */
        int publishedCreated;

        Capture() {
            long[] gc = gcTotals();
            this.gcCount = gc[0];
            this.gcTimeMs = gc[1];
        }

        void noteCounters(long pipeCreationsNow, long slabCreationsNow) {
            this.pipeCreations = pipeCreationsNow;
            this.slabCreations = slabCreationsNow;
        }

        void noteTarget(long pairGenerationNow, int sharedDepthsNow, int publishedCreatedNow) {
            this.pairGeneration = pairGenerationNow;
            this.sharedDepths = sharedDepthsNow;
            this.publishedCreated = publishedCreatedNow;
        }
    }

    /** One window head's measured parts, filled by the recorder at the head's close. */
    static final class Window {
        long frameId;
        /**
         * The tick the printed line names: {@link FrameTailTimings}' own counter, which advances
         * on every world tick whether or not any tick instrument is armed. It must never be
         * sourced from {@link TickTimings#currentTickIndex()}: that counter stays 0 while
         * {@code TickTimings}' own switches are off, and this instrument arms independently of
         * them, so a winheadSlow-only run would print {@code tick=0} on every line (issue #1654).
         * Print-only: no budget or classification reads this field.
         */
        long tick;
        long identity;
        boolean chain;
        boolean hudBack;
        long routeNanos;
        long pairNanos;
        long syncNanos;
        long transNanos;
        long clearNanos;
        long fbNanos;
        long publishNanos;
        long hudNanos;
        long pairGenDelta;
        long extrasAdded;
        boolean sharedDepthCreated;
        boolean offTargetCreated;
        long publishedNew;
        int groups;
    }

    /** The line budget: the first {@link #MAX_LINES} slow windows print, the rest are counted. */
    static final class LineBudget {
        private int printed;
        private int suppressed;

        /** {@return whether this slow window may print}; a refusal is itself counted. */
        boolean claim() {
            if (this.printed < MAX_LINES) {
                this.printed++;
                return true;
            }
            this.suppressed++;
            return false;
        }

        int printed() {
            return this.printed;
        }

        int suppressed() {
            return this.suppressed;
        }
    }
}
