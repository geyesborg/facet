package org.soutalab.celtium.core;

import org.soutalab.celtium.vulkan.CeltiumBackends;
import org.soutalab.celtium.vulkan.DirectGlFrameBridge;
import org.soutalab.celtium.vulkan.NativeDrawSkipCensus;
import org.soutalab.celtium.vulkan.NativeGeometryBuffer;
import org.soutalab.celtium.vulkan.VulkanBackendAdapter;

/** Native Minecraft/Forge draw entry. Raw GL calls made by mods have a separate compatibility adapter. */
public final class CeltiumNativeDraw {
    /** Bounded prints for refused skips: the census counts every one, the log names the first few reasons. */
    private static int refusalPrints;

    private CeltiumNativeDraw() {
    }

    /**
     * Offers one retained draw to the Vulkan backend and reports whether this entry handled it.
     * <p>
     * A native resource cannot fall back to GL: its opaque API identity is not a GL object or mirrored GL storage.
     * <p>
     * The interface contract's {@code false} ("the caller offers the same vertices through
     * {@code submitImmediateBatch} instead") is written for backends that do not accept retained geometry at
     * all; the Vulkan backend does, so a runtime refusal here is not that case - re-offering the retained bytes
     * enters the same submission and is refused for the same reason. What a refusal may not do is throw: the
     * one caller ({@code VertexBufferMixin}) sits inside {@code VertexBuffer.drawArrays}, whose vanilla and
     * Forge callers hold no catch, and the stall case's history (issue #425) is exactly that propagation
     * killing the client. Only the no-Vulkan-backend invariant still throws: there a loud failure beats a
     * silently black screen, because no draw of any kind is possible.
     * <p>
     * One refusal kind has a real second route (DP-02's exit, Fix B): the custom-program shutter. A batch
     * offered with a guest program bound is Lane 3's work, never Lane 2's, so when the shutter refuses the
     * retained geometry and a frame recording is open ({@link DirectGlFrameBridge#bound()} - the preceding
     * window the excursion borrows), this entry returns {@code false} and the caller lets the vanilla body
     * run: its {@code glDrawArrays} enters the converter route under the program actually bound, the
     * retained mirror of the immediate path's fallthrough. The shutter has
     * already flushed the pending Lane 2 work ahead of the refusal, so the excursion draw stays ordered
     * after it. The excursion is counted in {@link NativeDrawSkipCensus} apart from the skips.
     * <p>
     * Every other refusal degrades to a counted skip - the batch is missing from the picture, the degraded
     * state the stall latch already promises - split by cause (DP-02/DP-03) in {@link NativeDrawSkipCensus}.
     * That includes a shutter refusal with no frame open: making the frame owner open a recording for a
     * draw that arrives before any window is a separate design question (the Q5 seat), not this entry's
     * to answer by borrowing a frame that does not exist.
     *
     * @return {@code true} when the draw was consumed or deliberately skipped-and-counted;
     *         {@code false} only for the shutter-with-frame-open case, where the caller must let the
     *         vanilla body run as the Lane 3 excursion
     */
    public static boolean vertexBuffer(NativeGeometryBuffer geometry, int mode) {
        if (!(CeltiumBackends.current() instanceof VulkanBackendAdapter)) {
            throw new IllegalStateException("native VertexBuffer draw without an active Vulkan backend");
        }
        VulkanBackendAdapter backend = (VulkanBackendAdapter) CeltiumBackends.current();
        if (backend.submitRetainedGeometry(geometry, mode)) {
            return true;
        }
        if (backend.celtium$isGpuStalled()) {
            // The stall latch is up (issue #425, item 416): the device is gone or stopped, no draw can be
            // recorded, and the renderer is rebuilt by the reload path, not by this call. The reporter's
            // second report was this entry throwing the latch's refusal into RenderGlobal.renderSky, which
            // killed the client three seconds after the loss it was surviving. A stalled backend's draws
            // are skipped - the batch is missing from the picture, which is the degraded state the latch
            // already promises - until the rebuild replaces the backend. DP-03: the skip is counted now,
            // in its own population - stalledGeometryDrops counts accepted batches dropped at flush,
            // which a submission-side refusal never reaches. The excursion is not offered here either:
            // there is no live frame to borrow, whatever the bridge still shows.
            NativeDrawSkipCensus.noteStalledSkip();
            return true;
        }
        if (backend.lastRefusalWasCustomProgram() && DirectGlFrameBridge.bound()) {
            // DP-02's exit (Fix B): the shutter refused because a guest program is bound, and a frame
            // recording is open to borrow. Hand the draw to the caller uncancelled - the vanilla body's
            // glDrawArrays is the Lane 3 excursion, drawn with the bound program. Not a skip: counted
            // in its own population so the refusal tally keeps meaning "refused and dropped".
            NativeDrawSkipCensus.noteExcursion();
            return false;
        }
        // DP-02: a live backend's refusal degrades to the same counted skip instead of throwing into
        // an uncaught caller. A shutter refusal with no frame open lands here too (see the javadoc):
        // the counted skip is its defined fate until the frame-owner question is ruled on.
        NativeDrawSkipCensus.noteRefusedSkip();
        if (refusalPrints < 3) {
            refusalPrints++;
            System.out.println("[Celtium] CELTIUM_NATIVE_DRAW_REFUSED reason=" + backend.lastRefusal()
                    + " (the draw is skipped and counted in nativeDrawSkips; a refusal no longer throws)");
        }
        return true;
    }
}
