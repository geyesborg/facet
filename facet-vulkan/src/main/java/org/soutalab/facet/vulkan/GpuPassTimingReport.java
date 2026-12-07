package org.soutalab.facet.vulkan;

import java.util.Map;


import org.soutalab.facet.core.DebugProps;
import org.soutalab.facet.harness.HarnessConfig;

/**
 * The one place that decides how GPU pass timings are reported.
 *
 * <p>The timings were collected from the timestamp pool and never printed, so the question they answer - whether a frame
 * is GPU-bound or waiting on the present - could not be asked; the present counter alone reads as GPU-bound without
 * being proof. This class owns the answer's shape: microseconds per pass, every {@value #EVERY_FRAME} frames, silent
 * unless {@code -Dfacet.gpuPassTimings=true} or the harness file sets {@code gpuPassTimings=true}. The harness route
 * exists because the Cleanroom relauncher does not forward {@code -D} flags to the game JVM (measured on
 * koenigsegg-agera, 2026-11-22: the flag was present in the launcher JVM's command line and absent from the game
 * JVM's), so a {@code -D}-only switch can never fire in a fixture leg - the same failure the pass split's harness
 * route fixed for {@code FramePassTimings}.
 *
 * <p>It lives outside the renderer because reporting is not rendering. The backend calls one method and keeps no format
 * knowledge of its own, which is the extraction rule the project set for that class: it may lose responsibilities, not
 * gain them.
 */
public final class GpuPassTimingReport {

    /** How often the line is printed, in frames. */
    private static final int EVERY_FRAME = 200;

    private static final boolean ENABLED =
            org.soutalab.facet.core.FacetDebugFlags.probeBool("facet.gpuPassTimings") || HarnessConfig.bool("gpuPassTimings", false);

    /** {@return whether the GPU pass report is collecting}, which is also when its extra timestamps are written. */
    public static boolean enabled() {
        return ENABLED;
    }

    private GpuPassTimingReport() {
    }

    /**
     * Prints the collected pass timings when due.
     *
     * @param frameId     the frame the timings were collected in
     * @param timings     nanoseconds per pass, as the timestamp pool recorded them
     * @param packTimings nanoseconds per pack stage name ({@code shadow} / {@code gbuffers}), for the
     *                    slots the pack route timed - its stages are the pack pipeline's, not
     *                    {@link TerrainRenderPass}es, so they travel under their own names
     */
    public static void printIfDue(long frameId, Map<String, Long> timings,
            Map<String, Long> packTimings, long immediatePassNanos,
            long frameNanos, long headNanos, long tailNanos, int windows, long windowMainNanos, long windowOffNanos,
            long windowMaxNanos, String markTimeline) {
        printIfDue(frameId, timings, packTimings, immediatePassNanos, frameNanos, headNanos, tailNanos,
                windows, windowMainNanos, windowOffNanos, windowMaxNanos, markTimeline, 0L, 0L, 0L);
    }

    /** Mean rendered-shadow cost in microseconds over a window; 0 when no frame in the window re-rendered. */
    public static long shadowRenderedAvgUs(long renderedNanos, long renderedCount) {
        return renderedCount > 0L ? renderedNanos / renderedCount / 1000L : 0L;
    }

    /**
     * Pack-route variant carrying the shadow window aggregate (SHADOW83 §4): {@code shadowRenderedNanos} /
     * {@code shadowRenderedCount} cover only frames whose harvest held a real shadow span, and
     * {@code shadowReuseCount} counts the frames the S-4 cache reused (the synthetic {@code shadow=0} frames).
     * When the window is non-empty the point-sample {@code shadow=} entry is replaced by
     * {@code shadowRenderedAvg=<us> shadowRendered=<n> shadowReuse=<m>}, so a median taken over the printed
     * shadow fields can never mix reuse zeroes into the rendered-frame distribution. The G4 harvest sample
     * definition follows from this: the shadow sample of a leg is the sequence of printed
     * {@code shadowRenderedAvg} values (each the rendered-only mean of its window), weighted by
     * {@code shadowRendered}; {@code shadowReuse} is reported for the reuse share and is never a sample.
     *
     * @return whether the line was printed (the caller resets its window only then)
     */
    public static boolean printIfDue(long frameId, Map<String, Long> timings,
            Map<String, Long> packTimings, long immediatePassNanos,
            long frameNanos, long headNanos, long tailNanos, int windows, long windowMainNanos, long windowOffNanos,
            long windowMaxNanos, String markTimeline,
            long shadowRenderedNanos, long shadowRenderedCount, long shadowReuseCount) {
        if (!ENABLED || frameId % EVERY_FRAME != 0 || (timings.isEmpty() && packTimings.isEmpty())) {
            return false;
        }
        boolean hasShadowWindow = shadowRenderedCount + shadowReuseCount > 0L;
        StringBuilder line = new StringBuilder(192);
        for (Map.Entry<String, Long> entry : timings.entrySet()) {
            if (line.length() > 0) {
                line.append(' ');
            }
            line.append(entry.getKey()).append('=').append(entry.getValue().longValue() / 1000L).append("us");
        }
        for (Map.Entry<String, Long> entry : packTimings.entrySet()) {
            if (hasShadowWindow && entry.getKey().equals("shadow")) {
                // Replaced by the window aggregate below: the point sample is a single slot-predecessor
                // frame and is 0 on reuse frames, so it must not stay available as a median input.
                continue;
            }
            if (line.length() > 0) {
                line.append(' ');
            }
            line.append(entry.getKey()).append('=').append(entry.getValue().longValue() / 1000L).append("us");
        }
        if (hasShadowWindow) {
            if (line.length() > 0) {
                line.append(' ');
            }
            line.append("shadowRenderedAvg=").append(shadowRenderedAvgUs(shadowRenderedNanos, shadowRenderedCount)).append("us")
                    .append(" shadowRendered=").append(shadowRenderedCount)
                    .append(" shadowReuse=").append(shadowReuseCount);
        }
        // The immediate window is not a TerrainRenderPass, so it is printed separately: it is the pass the terrain numbers
        // left unexplained, and it is the one this report exists to localise on the integrated GPU.
        if (immediatePassNanos > 0L) {
            line.append(' ').append("immediateWindows=").append(immediatePassNanos / 1000L).append("us")
                    .append(" windows=").append(windows)
                    .append(" windowMain=").append(windowMainNanos / 1000L).append("us")
                    .append(" windowOff=").append(windowOffNanos / 1000L).append("us")
                    .append(" windowMax=").append(windowMaxNanos / 1000L).append("us");
        }
        if (frameNanos > 0L) {
            line.append(' ').append("wholeFrameGpu=").append(frameNanos / 1000L).append("us")
                    .append(" headGpu=").append(headNanos / 1000L).append("us")
                    .append(" tailGpu=").append(tailNanos / 1000L).append("us");
        }
        System.out.println("[Facet] FACET_PASS_GPU frame=" + frameId + " " + line);
        if (markTimeline != null && !markTimeline.isEmpty()) {
            // Microseconds of GPU time since the previous mark, in recording order, for the frame's last command buffer.
            System.out.println("[Facet] FACET_PASS_GPU_MARKS frame=" + frameId + markTimeline);
        }
        return true;
    }
}
