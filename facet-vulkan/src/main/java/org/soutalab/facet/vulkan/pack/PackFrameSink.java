/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.vulkan.pack;

/**
 * The vulkan side's receiving seat for a recorded pack frame (Q-B ruling,
 * OPUS-PACK-RUNTIME-RULING-2026-11-29): {@link ShaderPackRuntime} holds the sink in its
 * native frame seat and calls it only when a pack frame's recording succeeded with its
 * final stage not skipped. The frame coordinator implements it: a promotion opens the
 * pack window, inside which the frame side's own world writes to the frame target are
 * suppressed (and counted) so the pack's final output is what the frame presents.
 * The window closes at the world pass' return (through
 * {@link ShaderPackRuntime#endPackWindow()}) and on every native-frame exit path
 * (through {@link ShaderPackRuntime#endNativeFrame(ShaderPackRuntime.SeatCloseReason)}).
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

    /** Acquires the frame image for the seated pack recording. */
    default boolean beginPackRecording(long frameId) {
        return true;
    }

    /** Releases the frame image to the remaining frame work. */
    default void endPackRecording() {
    }

    /**
     * Why the most recent {@link #beginPackRecording(long)} call on this sink
     * refused, in the sink's own words, or null when it accepted - or when the
     * sink keeps no reason (this default). An observation read in the spirit of
     * {@link #seatBufferState(long, int)}: the runtime reads it only to name a
     * seated frame's failure in its warning, so a refusal settles into the
     * activation machine's backoff with its reason on the record instead of
     * silently.
     */
    default String lastPackRecordingRejection() {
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

    /**
     * The seat-state read the pack seat's closed-attempt census consumes at the
     * seated recording's point (R-111's fifth seat, diagnosis
     * PACK-ON-ABORT-DIAGNOSIS-2026-11-29 section 7.3): whether the command buffer
     * of the seat identified by {@code frameId} / {@code frameSlot} is recording
     * in the sink's canonical tracker - the same tracker {@link #promote(long)}'s
     * acceptance reads - and the sink's current frame id, the staleness
     * comparison's other side. The read is observation only: it neither stops
     * nor alters the recording it precedes. A sink that cannot read returns null
     * (this default), and the census then counts the consumption without a
     * closed-attempt judgement.
     */
    default SeatBufferRead seatBufferState(long frameId, int frameSlot) {
        return null;
    }

    /**
     * Splices an already-ended pre-recorded primary command buffer into the current frame's
     * deferred submission batch without issuing an extra {@code vkQueueSubmit}: ends the
     * currently recording frame command buffer, queues it followed by {@code cachedPrimary},
     * and opens and returns a fresh auxiliary primary command buffer for the remainder of
     * the frame. Returns {@code null} when splicing is unavailable.
     */
    default org.lwjgl.vulkan.VkCommandBuffer spliceExternalPrimary(
            org.lwjgl.vulkan.VkCommandBuffer cachedPrimary) {
        return null;
    }

    /**
     * Appends an ordered batch of already-ended worker-recorded primary command buffers into
     * the current frame's deferred submission batch on the main thread (P-1/P-2). Ends the
     * currently recording frame command buffer, queues it followed by every non-null buffer in
     * {@code primaryBuffers}, and opens a fresh auxiliary primary command buffer for the
     * remainder of the frame (including {@link #endPackRecording()} and Lane 3 overlays).
     *
     * @return {@code true} when the batch was accepted into the frame's deferred submission batch
     */
    default boolean submitExternalBatch(
            java.util.List<org.lwjgl.vulkan.VkCommandBuffer> primaryBuffers) {
        return false;
    }

    /**
     * Wave 11: whether this sink supports same-frame deferred primary-CB batch splicing where
     * {@link #submitDeferredPackBatch} hands a resolver to the async submitter thread so the
     * main thread never stalls waiting for {@link PackRenderWorker}.
     */
    default boolean supportsDeferredPackBatch() {
        return false;
    }

    /**
     * Wave 11: ends the main buffer, enqueues {@code batchResolver} in exact submission order
     * (awaited on the async submitter thread before {@code vkQueueSubmit}), and opens a fresh
     * auxiliary primary buffer for {@link #endPackRecording()} and Lane 3 overlays.
     */
    default boolean submitDeferredPackBatch(
            java.util.function.Supplier<java.util.List<org.lwjgl.vulkan.VkCommandBuffer>> batchResolver) {
        return false;
    }

    /** One seat-state reading: the raw recording truth and the reader's current frame id. */
    record SeatBufferRead(boolean recording, long currentFrameId) {
    }
}
