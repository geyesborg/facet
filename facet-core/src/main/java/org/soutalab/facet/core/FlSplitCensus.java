package org.soutalab.facet.core;

/**
 * #1735 flSplit instrument: the A/B/C split inside one Fairy Lights Fastener
 * drive, as pre-registered on issue #1735 (comment 7721445648).
 * <p>
 * The terrain driver opens a window around a timed Fastener-class dispatcher
 * render (only while the pass-split timings are on, so a normal frame never
 * pays for this). While a window is open, the backend entry points report
 * their inner spans here:
 * <ul>
 *   <li>A - {@link #noteCallList(long)}: display-list replay reaches
 *       ({@code facet$drawModelList} count and time).</li>
 *   <li>B - {@link #noteImmediateVerts(int, long)}: immediate tessellation
 *       submitted through {@code submitImmediateBatch} (vertex count and
 *       time).</li>
 *   <li>C - the residual: drive total minus the two inner times, computed by
 *       {@link #endWindow(long)} - the Fairy Lights renderer's own CPU work,
 *       which no Facet capture/replay mechanism removes.</li>
 * </ul>
 * Totals are cumulative for the life of the process and are read back by the
 * driver when it prints its FACET_BE_CENSUS line. All state is confined to
 * the render thread by construction (windows open and close inside one
 * dispatcher render call); no synchronisation is taken on the hot path.
 */
public final class FlSplitCensus {

    private static boolean windowOpen;
    private static long windowCallLists;
    private static long windowCallListNanos;
    private static long windowImmediateVerts;
    private static long windowImmediateNanos;

    private static long totalWindows;
    private static long totalCallLists;
    private static long totalCallListNanos;
    private static long totalImmediateVerts;
    private static long totalImmediateNanos;
    private static long totalSelfNanos;

    private FlSplitCensus() {
    }

    /** Opens a Fastener drive window. A nested open is ignored: the outer window owns the split. */
    public static void beginWindow() {
        if (windowOpen) {
            return;
        }
        windowOpen = true;
        windowCallLists = 0L;
        windowCallListNanos = 0L;
        windowImmediateVerts = 0L;
        windowImmediateNanos = 0L;
    }

    public static boolean windowOpen() {
        return windowOpen;
    }

    /** Path A: one display-list replay reach inside the open window. Ignored outside a window. */
    public static void noteCallList(long nanos) {
        if (!windowOpen) {
            return;
        }
        windowCallLists++;
        windowCallListNanos += nanos;
    }

    /** Path B: one immediate batch inside the open window. Ignored outside a window. */
    public static void noteImmediateVerts(int vertexCount, long nanos) {
        if (!windowOpen) {
            return;
        }
        windowImmediateVerts += vertexCount;
        windowImmediateNanos += nanos;
    }

    /**
     * Closes the window against the drive's total elapsed time and folds the
     * window into the cumulative totals. The self (path C) residual is the
     * drive total minus the two inner times, clamped at zero: the inner spans
     * are inclusive, so clock granularity can make them sum past the total.
     *
     * @return {callLists, callListNanos, immediateVerts, immediateNanos, selfNanos}
     *         for this window, or all zeros when no window was open
     */
    public static long[] endWindow(long driveNanos) {
        if (!windowOpen) {
            return new long[5];
        }
        windowOpen = false;
        long self = driveNanos - windowCallListNanos - windowImmediateNanos;
        if (self < 0L) {
            self = 0L;
        }
        totalWindows++;
        totalCallLists += windowCallLists;
        totalCallListNanos += windowCallListNanos;
        totalImmediateVerts += windowImmediateVerts;
        totalImmediateNanos += windowImmediateNanos;
        totalSelfNanos += self;
        return new long[]{windowCallLists, windowCallListNanos,
                windowImmediateVerts, windowImmediateNanos, self};
    }

    /**
     * Cumulative totals since the last {@link #reset()}:
     * {windows, callLists, callListNanos, immediateVerts, immediateNanos, selfNanos}.
     */
    public static long[] totals() {
        return new long[]{totalWindows, totalCallLists, totalCallListNanos,
                totalImmediateVerts, totalImmediateNanos, totalSelfNanos};
    }

    /** Clears the window and every cumulative total (test and re-arm seat). */
    public static void reset() {
        windowOpen = false;
        windowCallLists = 0L;
        windowCallListNanos = 0L;
        windowImmediateVerts = 0L;
        windowImmediateNanos = 0L;
        totalWindows = 0L;
        totalCallLists = 0L;
        totalCallListNanos = 0L;
        totalImmediateVerts = 0L;
        totalImmediateNanos = 0L;
        totalSelfNanos = 0L;
    }
}
