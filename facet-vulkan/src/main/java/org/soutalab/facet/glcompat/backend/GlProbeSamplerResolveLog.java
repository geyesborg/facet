package org.soutalab.facet.glcompat.backend;

import org.soutalab.facet.core.DebugProps;

/**
 * Per-draw sampler-resolution evidence for the direct-GL assembler, built for the
 * recorded-model whitening split (q-facet-v040-1084): the white Colt separates
 * into two seats on one bit - whether the unit-0 sampler resolved to a DirectGl
 * sink texture (backend-made, zero-filled, filled only through backend writes,
 * so structurally never the model's upload) or to the guest name itself, whose
 * capture mirror carries the model's pixels. No instrument read that bit at draw
 * time, and the acceptance leg's log could not separate the seats. This log is
 * that missing readout: one line per submitted draw with samplers, carrying per
 * sampler the guest name bound, the sink id the resolution found (0 for none),
 * the resolved value handed to the sink, the guest record's width/sinkCreated
 * state, and the registry's mirror source for the guest name - the whole branch
 * readable from one line, with the fill-time {@code FACET_MIRROR_SOURCE} rows
 * supplying the pixel content the draw-time query cannot keep.
 *
 * <p>Armed by {@code -Dfacet.debug.samplerResolve=true}, default off, and
 * bounded to {@link #MAX_LINES} lines per process so a leg can leave it on for
 * a whole run. The bound is the probe token
 * {@code -Dfacet.debug.probes=facet.debug.samplerResolveLimit=<n>} when set (values below 1
 * fall back to the default of {@value #DEFAULT_MAX_LINES}), and the first line
 * the bound suppresses prints one {@code FACET_SAMPLER_RESOLVE_CAP} marker, so
 * a readout whose total equals the bound can be told apart as "capped" from
 * "exactly that many draws". The lines pass through {@code FacetLogLimiter}'s
 * per-tag bound (16 by default), so an armed leg must also raise
 * {@code -Dfacet.debug.logLinesPerTag} for the full budget to reach the log.
 */
public final class GlProbeSamplerResolveLog {

    /** The line bound a run with the limit token unset is capped by. */
    static final int DEFAULT_MAX_LINES = 512;

    static final int MAX_LINES = boundedLimit(
            org.soutalab.facet.core.FacetDebugFlags.probeInt("facet.debug.samplerResolveLimit", DEFAULT_MAX_LINES), DEFAULT_MAX_LINES);

    private static volatile boolean enabled = DebugProps.bool("facet.debug.samplerResolve");
    private static int lines;
    private static int suppressed;
    private static boolean capMarked;

    private GlProbeSamplerResolveLog() {}

    private static int boundedLimit(int value, int defaultValue) {
        return value >= 1 ? value : defaultValue;
    }

    public static boolean enabled() {
        return enabled;
    }

    /** Emits one sampler-resolution line; the caller builds the field string. */
    public static synchronized void drawLine(String fields) {
        if (!enabled) {
            return;
        }
        if (lines >= MAX_LINES) {
            suppressed++;
            if (!capMarked) {
                capMarked = true;
                System.out.println("[Facet] FACET_SAMPLER_RESOLVE_CAP limit=" + MAX_LINES);
            }
            return;
        }
        lines++;
        System.out.println("[Facet] FACET_SAMPLER_RESOLVE " + fields);
    }

    // -- test seams (the flags are process properties; tests drive the state directly) --

    static synchronized void setEnabledForTest(boolean value) {
        enabled = value;
    }

    static synchronized void resetForTest() {
        lines = 0;
        suppressed = 0;
        capMarked = false;
    }

    static synchronized int linesForTest() {
        return lines;
    }

    static synchronized int suppressedForTest() {
        return suppressed;
    }

    static synchronized boolean capMarkedForTest() {
        return capMarked;
    }
}
