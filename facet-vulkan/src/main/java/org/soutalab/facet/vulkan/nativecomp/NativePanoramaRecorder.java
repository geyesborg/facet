package org.soutalab.facet.vulkan.nativecomp;

import org.soutalab.facet.core.nativecomp.NativePanoramaPlan;
import org.soutalab.facet.core.nativecomp.NativePanoramaPlan.Step;

import java.util.Objects;

/**
 * Executes a {@link NativePanoramaPlan} against a {@link PanoramaCommandSink}
 * (#1609 step 2).
 *
 * <p>The recorder is the plan's ordering contract made executable: it walks the
 * plan's steps in order, dispatches each to the matching sink method, and
 * submits exactly once, after the composite step. The invariants the step-1
 * contract tests pinned on the plan as data are enforced here at execution
 * time, independent of the sink:
 *
 * <ul>
 *   <li>exactly one {@link PanoramaCommandSink#submitFrame()} per execution;</li>
 *   <li>the composite step is recorded last, and no step is recorded after it;</li>
 *   <li>blur iterations run in plan order, copy before draw, inside the one
 *       submission — never a submit boundary between iterations (the shape
 *       whose absence cost the capture path ~8–15 submits per frame, #1561);</li>
 *   <li>if any sink step throws, the frame is <b>not</b> submitted: a partial
 *       native frame must never reach the queue, and the caller falls back to
 *       capture for that frame instead.</li>
 * </ul>
 *
 * <p>The recorder holds no device state; the sink owns the Vulkan objects.
 * Until a production sink is bound at the call site, the gate's frame-reader
 * guard keeps production on capture, so landing this recorder changes no
 * rendered frame by itself.
 */
public final class NativePanoramaRecorder {

    /** Outcome of one {@link #execute(NativePanoramaPlan, PanoramaCommandSink)} call. */
    public static final class RecordResult {
        private final int stepsExecuted;
        private final int submits;

        private RecordResult(int stepsExecuted, int submits) {
            this.stepsExecuted = stepsExecuted;
            this.submits = submits;
        }

        public int stepsExecuted() {
            return stepsExecuted;
        }

        /** Queue submissions performed: exactly 1 for a completed execution. */
        public int submits() {
            return submits;
        }
    }

    /**
     * Records {@code plan} into {@code sink} and submits once.
     *
     * @throws NullPointerException  if {@code plan} or {@code sink} is null
     * @throws IllegalStateException if the plan's shape violates the ordering
     *                               contract (composite not last, or a step
     *                               after the composite)
     * @throws RuntimeException      whatever a sink step throws; in that case
     *                               nothing is submitted
     */
    public RecordResult execute(NativePanoramaPlan plan, PanoramaCommandSink sink) {
        Objects.requireNonNull(plan, "plan");
        Objects.requireNonNull(sink, "sink");
        int executed = 0;
        boolean composited = false;
        sink.beginFrame();
        for (Step step : plan.steps()) {
            if (composited) {
                throw new IllegalStateException(
                        "plan step after COMPOSITE: the composite must be the last recorded step");
            }
            switch (step.kind()) {
                case RENDER_FACES:
                    sink.renderFaces();
                    break;
                case BLUR_COPY:
                    sink.copyBlurInput(step.iteration());
                    break;
                case BLUR_DRAW:
                    sink.drawBlur(step.iteration());
                    break;
                case COMPOSITE:
                    sink.composite();
                    composited = true;
                    break;
                default:
                    throw new IllegalStateException("unknown plan step kind: " + step.kind());
            }
            executed++;
        }
        if (!composited) {
            throw new IllegalStateException("plan has no COMPOSITE step: refusing to submit");
        }
        sink.submitFrame();
        return new RecordResult(executed, plan.submitsPerFrame());
    }
}
