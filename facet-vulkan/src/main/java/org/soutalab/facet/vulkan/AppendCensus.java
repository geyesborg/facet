package org.soutalab.facet.vulkan;

import org.soutalab.facet.harness.HarnessConfig;

import java.util.List;
import java.util.Locale;

/**
 * The append-side copy census for {@link VulkanDynamicMesh} (PREREG
 * facet-appendcensus-prereg-0432 section 0, gate condition (2)): guiBatch's inside time
 * could not be split by the existing instruments - FramePassTimings' offAppend bracket
 * has no GUI-section scope and no split inside the mesh - so the five copy families
 * below are promoted to a permanent instrument here.
 *
 * <p>Families: {@code appReserve} (write-address reservation plus the borrowed-to-owned
 * arena promotion), {@code appCopyPlain} (the modelView==null single memCopy),
 * {@code appCopyXform} (the whole transformed copy, with identity / non-identity calls
 * counted separately), {@code appIndex} (TopologyIndexEmitter.writeIndices plus the
 * shared-index materialisation), and {@code appAlphaScan} (the line-mode nativeAlpha
 * scan). Every family accumulates {calls, vertices, bytes, nanos} in two groups split
 * by {@link FramePassTimings#guiSectionActive()} at the seat of the work (mesh side, so
 * the append call sites do not change).
 *
 * <p>Timing is gated on the harness key {@code appendCensus}
 * ({@code HarnessConfig.bool("appendCensus", false)}, resolved like BATCH_TIMINGS):
 * nanoTime is read only while the key is on, because BATCH_TIMINGS' own javadoc records
 * that stacked nanoTime pairs can cost on the order of 1.3-1.9ms per frame - enough to
 * contaminate the speed legs this census is meant to serve. With the key off only the
 * integer counters (calls / vertices / bytes) advance. The readout is the
 * FACET_APPEND_CENSUS line printed by {@link FrameStatsReport} per report window.
 *
 * <p>Render thread only, like the mesh itself: plain static accumulators, no locking.
 */
public final class AppendCensus {

    public static final int APP_RESERVE = 0;
    public static final int APP_COPY_PLAIN = 1;
    public static final int APP_COPY_XFORM = 2;
    public static final int APP_INDEX = 3;
    public static final int APP_ALPHA_SCAN = 4;
    public static final int FAMILIES = 5;

    /**
     * Family names in family-index order (APP_RESERVE..APP_ALPHA_SCAN), frozen:
     * the readout labels each accumulator row by position, so a holder rewriting
     * an entry would silently relabel every later window's census line.
     */
    public static final List<String> FAMILY_NAMES = List.of(
            "appReserve", "appCopyPlain", "appCopyXform", "appIndex", "appAlphaScan");

    /** Whether nanoTime timing is live: the harness {@code appendCensus} key, off by default. */
    public static final boolean TIMING = HarnessConfig.bool("appendCensus", false);

    // [group][family]; group 0 = gui, 1 = nonGui.
    private static final long[][] calls = new long[2][FAMILIES];
    private static final long[][] vertices = new long[2][FAMILIES];
    private static final long[][] bytes = new long[2][FAMILIES];
    private static final long[][] nanos = new long[2][FAMILIES];
    private static final long[] xformIdentityCalls = new long[2];
    private static final long[] xformNonIdentityCalls = new long[2];

    private AppendCensus() {
    }

    private static int group() {
        return FramePassTimings.guiSectionActive() ? 0 : 1;
    }

    /** The nanoTime gate: 0 (and no clock read) while the census timing key is off. */
    public static long start() {
        return TIMING ? System.nanoTime() : 0L;
    }

    /** Closes a timed family span opened with {@link #start()}. */
    public static void end(int family, long startedNanos, long vertexCount, long byteCount) {
        int g = group();
        calls[g][family]++;
        vertices[g][family] += vertexCount;
        bytes[g][family] += byteCount;
        if (TIMING) {
            nanos[g][family] += System.nanoTime() - startedNanos;
        }
    }

    /** Closes a transformed-copy span, also splitting identity vs non-identity calls. */
    public static void endXform(long startedNanos, long vertexCount, long byteCount, boolean identity) {
        int g = group();
        calls[g][APP_COPY_XFORM]++;
        vertices[g][APP_COPY_XFORM] += vertexCount;
        bytes[g][APP_COPY_XFORM] += byteCount;
        if (identity) {
            xformIdentityCalls[g]++;
        } else {
            xformNonIdentityCalls[g]++;
        }
        if (TIMING) {
            nanos[g][APP_COPY_XFORM] += System.nanoTime() - startedNanos;
        }
    }

    static long calls(int group, int family) {
        return calls[group][family];
    }

    static long nanos(int group, int family) {
        return nanos[group][family];
    }

    /**
     * The FACET_APPEND_CENSUS readout for one report window of {@code frames} frames:
     * per family and group, nanosPerFrame plus calls/vertices/bytes per frame. Resets
     * the accumulators, like the other FrameStatsReport window censuses.
     */
    public static String summaryLineAndReset(long frames) {
        long divisor = Math.max(1L, frames);
        StringBuilder line = new StringBuilder("[Facet] FACET_APPEND_CENSUS frames=" + frames);
        String[] groupNames = { "gui", "nonGui" };
        for (int g = 0; g < 2; g++) {
            line.append(' ').append(groupNames[g]).append('[');
            for (int f = 0; f < FAMILIES; f++) {
                if (f > 0) {
                    line.append(' ');
                }
                line.append(FAMILY_NAMES.get(f)).append('=')
                        .append(String.format(Locale.ROOT, "%.1f", nanos[g][f] / (double) divisor))
                        .append("ns/f(c=").append(String.format(Locale.ROOT, "%.2f", calls[g][f] / (double) divisor))
                        .append(",v=").append(String.format(Locale.ROOT, "%.1f", vertices[g][f] / (double) divisor))
                        .append(",b=").append(String.format(Locale.ROOT, "%.1f", bytes[g][f] / (double) divisor))
                        .append(')');
                if (f == APP_COPY_XFORM) {
                    line.append("(id=").append(xformIdentityCalls[g])
                            .append(",nonId=").append(xformNonIdentityCalls[g]).append(')');
                }
                calls[g][f] = 0L;
                vertices[g][f] = 0L;
                bytes[g][f] = 0L;
                nanos[g][f] = 0L;
            }
            xformIdentityCalls[g] = 0L;
            xformNonIdentityCalls[g] = 0L;
            line.append(']');
        }
        return line.toString();
    }
}
