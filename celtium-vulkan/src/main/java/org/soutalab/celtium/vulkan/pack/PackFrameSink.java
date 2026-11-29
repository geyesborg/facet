/*
 * Built-in shader pack engine for Celtium (LGPL-3.0).
 */
package org.soutalab.celtium.vulkan.pack;

/**
 * The vulkan side's receiving seat for a recorded pack frame (Q-B ruling,
 * OPUS-PACK-RUNTIME-RULING-2026-11-29): {@link ShaderPackRuntime} holds the sink in its
 * native frame seat and calls it only when a pack frame's recording succeeded with its
 * final stage not skipped. The frame coordinator implements it: a promotion opens the
 * pack window, inside which the frame side's own world writes to the frame target are
 * suppressed (and counted) so the pack's final output is what the frame presents.
 * The window closes at the world pass' return (through
 * {@link ShaderPackRuntime#endPackWindow()}) and on every native-frame exit path
 * (through {@link ShaderPackRuntime#endNativeFrame()}).
 */
public interface PackFrameSink {

    /**
     * Promotes the frame identified by {@code frameId} to the pack template and opens
     * the pack window.
     *
     * @return true when the promotion was accepted (the id names the sink's current
     *         frame and its frame buffer is recording); a refusal is counted by the
     *         sink as a promotion mismatch
     */
    boolean promote(long frameId);

    /** Closes the pack window if one is open; a no-op otherwise. */
    void closePackWindow();

    /**
     * Opens the Lane 2 capture of the frame identified by {@code frameId} (Sol ruling,
     * SOL-LANE2WINDOWS-RULING-2026-11-29): the world pass that follows registers its
     * main-target draw inputs into the returned session instead of drawing them, and
     * the frame's clears, Lane 1 layers and Lane 3 main-target draws are held in the
     * sink's ordered hold queue. Called at the pass' head, after the selection sync
     * and the executability check - the HEAD of the ruling does nothing else.
     *
     * @return the open capture session, or null when the sink refuses (a stale frame
     *         id, or a previous session still unsettled - the refusal is counted, and
     *         an unsettled predecessor is settled as failed first, never carried over)
     */
    default Lane2CaptureSession beginCapture(long frameId) {
        return null;
    }

    /**
     * Settles the capture of the frame identified by {@code frameId} at the world
     * pass' return, after the pack recording's outcome is known. On success the held
     * entries and the captured inputs' queued draws are discarded and counted (the
     * pack's picture replaces them; Lane 3's held draws are the exception - they are
     * emitted once, as overlays over the final). On failure every held entry is
     * consumed once through the fixed path, in the order it was held, and nothing is
     * promoted. Idempotent per frame: a second settle of the same frame is a counted
     * no-op.
     */
    default void settleCapture(long frameId, boolean packSucceeded) {
    }
}
