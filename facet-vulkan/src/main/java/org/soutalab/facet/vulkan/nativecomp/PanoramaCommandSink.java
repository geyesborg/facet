package org.soutalab.facet.vulkan.nativecomp;

/**
 * The recording surface {@link NativePanoramaRecorder} executes a
 * {@code NativePanoramaPlan} against (#1609 step 2).
 *
 * <p>One method per plan step kind, plus the frame brackets. Implementations
 * record into a single Vulkan command buffer: {@link #beginFrame()} opens it,
 * the step methods append to it (image copies and barriers included — a blur
 * iteration never crosses a submit boundary), and {@link #submitFrame()} ends
 * and submits it exactly once. The composite step renders into the same frame
 * target the capture path produces, at the same frame point (panorama before
 * logo and buttons), which is what keeps frame readers honest under the
 * hybrid guarantee the gate requires.
 */
public interface PanoramaCommandSink {

    /** Opens the frame's single command buffer. Called once, before any step. */
    void beginFrame();

    /** Renders the six faces into the array texture (the plan's single cube-projection draw). */
    void renderFaces();

    /**
     * The frame's {@code panoramaTimer} value, handed over before the plan
     * executes so the faces pass can reproduce vanilla's timer-driven
     * rotation (pitch = sin(timer/400)*25+20 deg, yaw = -timer*0.1 deg).
     * Default no-op: sinks that do not rotate ignore it.
     */
    default void panoramaTimer(float timer) {
    }

    /**
     * The menu's size, handed over before the plan executes: the composite shows
     * a part of the blurred image that depends on the screen's shape. Default
     * no-op, as for {@link #panoramaTimer}.
     */
    default void screenSize(int width, int height) {
    }

    /** Copies the working image for blur iteration {@code iteration} (barrier-separated, same buffer). */
    void copyBlurInput(int iteration);

    /** Records the blur draws for blur iteration {@code iteration}. */
    void drawBlur(int iteration);

    /** Records the final composite quad into the frame target. Must be the last step recorded. */
    void composite();

    /** Ends the command buffer and submits it. Called exactly once per executed plan. */
    void submitFrame();

    /**
     * Whether this sink's composite lands in a target frame readers can read
     * back at a known layout (the gate's frame-reader guard). Default false:
     * a sink that cannot promise this keeps every frame on capture.
     */
    default boolean frameReaderGuaranteed() {
        return false;
    }
}
