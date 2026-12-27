package org.soutalab.facet.core.nativecomp;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The single-submission record plan for one native panorama frame (#1609 step 1).
 *
 * <p>Vanilla's panorama algorithm, as measured in #1561 and proven natively in
 * #1609's existence proof, is fully known: six 256x256 faces, 64 jittered cube
 * passes, then seven rotate-and-blur iterations, then the final composite quad.
 * Capture pays for that shape with seven serialized copy flushes and ~15 queue
 * submits per frame (reduced to ~8 by the #1570 submit coalescing); this plan is
 * the native shape of the same work:
 *
 * <ul>
 *   <li>all six faces live in one array texture;</li>
 *   <li>the 64 jittered passes collapse into one analytic cube-projection
 *       draw that averages four camera offsets per texel in place of
 *       vanilla's 64 (#1178 redesign, q-facet-v040-1682);</li>
 *   <li>each blur iteration is a copy plus blur draws inside the same command
 *       buffer, separated by barriers — never a submit boundary;</li>
 *   <li>the composite quad is recorded last, at exactly the frame point capture
 *       would have produced the panorama (before logo and buttons), into the same
 *       target the capture path produces, so frame readers see native pixels;</li>
 *   <li>the whole frame is exactly <b>one</b> queue submission.</li>
 * </ul>
 *
 * <p>The plan is pure data: the Vulkan recorder that executes it is a separate
 * step. Keeping the step list explicit (rather than implicit in recorder code)
 * makes the ordering contract — the load-bearing part, per the #955/#1178 grey /
 * dark menu failures — reviewable and contract-testable without a device.
 */
public final class NativePanoramaPlan {

    public enum StepKind {
        /** Render the six faces into the array texture (64 jittered passes, 2 draws). */
        RENDER_FACES,
        /** Copy the working image for one blur iteration (barrier-separated, same buffer). */
        BLUR_COPY,
        /** Draw the blur quads for one blur iteration. */
        BLUR_DRAW,
        /** Final composite quad into the frame target; must be the last step. */
        COMPOSITE
    }

    public static final class Step {
        private final StepKind kind;
        private final int iteration;

        private Step(StepKind kind, int iteration) {
            this.kind = kind;
            this.iteration = iteration;
        }

        public StepKind kind() { return kind; }
        /** Blur iteration index (0-based); -1 for non-blur steps. */
        public int iteration() { return iteration; }
    }

    /** Vanilla panorama face edge length in pixels. */
    public static final int FACE_SIZE = 256;
    /** Jittered cube passes vanilla performs per face render. */
    public static final int JITTER_PASSES = 64;
    /** Draws the jittered passes collapse into (one analytic projection draw). */
    public static final int FACE_DRAWS = 1;
    /**
     * Blur iterations that reach the screen. Vanilla calls {@code rotateAndBlurSkybox}
     * seven times, but each call copies the picture first and draws the blur after, and
     * the final quad samples that copy: the seventh call's own blur is never seen.
     */
    public static final int BLUR_ITERATIONS = 6;
    /** Width of the part of the blurred image shown along the screen's longer side, in texels. */
    private static final float SHOWN_TEXELS = 240.0f;
    /** The plan's defining invariant: one queue submission per panorama frame. */
    public static final int SUBMITS_PER_FRAME = 1;

    private final List<Step> steps;

    private NativePanoramaPlan(List<Step> steps) {
        this.steps = Collections.unmodifiableList(steps);
    }

    /** Builds the canonical plan: faces, then 6x (copy, blur), then composite. */
    public static NativePanoramaPlan canonical() {
        List<Step> steps = new ArrayList<>();
        steps.add(new Step(StepKind.RENDER_FACES, -1));
        for (int i = 0; i < BLUR_ITERATIONS; i++) {
            steps.add(new Step(StepKind.BLUR_COPY, i));
            steps.add(new Step(StepKind.BLUR_DRAW, i));
        }
        steps.add(new Step(StepKind.COMPOSITE, -1));
        return new NativePanoramaPlan(steps);
    }

    /**
     * Half extents of the part of the blurred image the final quad shows, as vanilla's
     * {@code renderSkybox} computes them: {@code [0]} (its {@code f1}) runs up the screen,
     * {@code [1]} (its {@code f2}) across it.
     */
    public static float[] screenCrop(int width, int height) {
        return screenCropInto(width, height, new float[2]);
    }

    /**
     * The {@link #screenCrop} pair written into a caller-owned {@code float[2]}
     * without allocating (#1822). Both slots are rewritten on each call, so a
     * reused destination never carries stale values; the allocating form above
     * stays for callers that retain the pair.
     */
    public static float[] screenCropInto(int width, int height, float[] out) {
        if (width < 0 || height < 0) {
            throw new IllegalArgumentException(
                    "screenCropInto: negative screen size " + width + "x" + height);
        }
        if (out == null || out.length < 2) {
            throw new IllegalArgumentException(
                    "screenCropInto: destination must hold both crop components, got "
                            + (out == null ? "null" : "length " + out.length));
        }
        float scale = SHOWN_TEXELS / 2.0f / Math.max(1, Math.max(width, height)) / FACE_SIZE;
        out[0] = height * scale;
        out[1] = width * scale;
        return out;
    }

    public List<Step> steps() {
        return steps;
    }

    public int submitsPerFrame() {
        return SUBMITS_PER_FRAME;
    }
}
