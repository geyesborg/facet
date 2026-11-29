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
}
