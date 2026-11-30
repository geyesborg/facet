package org.soutalab.celtium.glcompat.backend;

import org.soutalab.celtium.core.DebugProps;

/**
 * Per-draw UV evidence for Lane 3 (the direct-GL assembler), built as the
 * checker-discrim leg's carry-over: that leg fixed the checker residue to seat
 * (A) - the sink FFP path's texcoord (location 2) not flowing, so the sampled
 * UV is the constant (0,0) - by elimination only, because no instrument read a
 * Lane 3 draw's texture bind or its UV data directly, and the mirror dump has
 * structural blind spots. This log is that missing readout: one line per
 * submitted draw carrying the draw's vertex array, its program, the GL texture
 * name bound to unit 0, and the range of the location-2 attribute's UV values
 * read from the very bytes the draw is about to consume (or {@code uv=absent}
 * when the span supplies no location 2, the constant-path form). With it, an
 * acceptance leg confirms UV flow as positive evidence instead of elimination.
 *
 * <p>Armed by {@code -Dceltium.debug.glprobeDrawUv=true}, default off, and
 * bounded to {@link #MAX_LINES} lines per process so a leg can leave it on for
 * a whole run. The lines pass through {@code CeltiumLogLimiter}'s per-tag
 * bound (16 by default), so an armed leg must also raise
 * {@code -Dceltium.debug.logLinesPerTag} for the full budget to reach the log.
 */
public final class GlProbeDrawUvLog {

    static final int MAX_LINES = 512;

    private static volatile boolean enabled = DebugProps.bool("celtium.debug.glprobeDrawUv");
    private static int lines;

    private GlProbeDrawUvLog() {}

    public static boolean enabled() {
        return enabled;
    }

    /** Emits one assembled draw line; the caller builds the field string. */
    public static synchronized void drawLine(String fields) {
        if (!enabled || lines >= MAX_LINES) {
            return;
        }
        lines++;
        System.out.println("[Celtium] CELTIUM_GLPROBE_DRAW_UV " + fields);
    }
}
