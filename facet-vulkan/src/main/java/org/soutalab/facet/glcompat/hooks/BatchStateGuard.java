package org.soutalab.facet.glcompat.hooks;
/*
 * Converted natively into facet from Angelica's GLSM (GTNewHorizons).
 * Original: com.gtnewhorizons.angelica.glsm (Angelica, LGPL-3.0).
 * License: LGPL-3.0 (with Mesa MIT pockets where the original file notes them).
 * See THIRD_PARTY_NOTICES.md. The supplier backend SPI (RenderBackend /
 * BackendManager) was NOT carried over; execution bottoms out on facet's
 * own DirectGlVulkanSink through DirectGlExecutor.
 */


import org.soutalab.facet.glcompat.DisplayListManager;
import org.soutalab.facet.glcompat.GLStateManager;
import org.soutalab.facet.glcompat.recording.CommandRecorder;

import java.util.function.BooleanSupplier;

/** Drains deferred geometry before changing state that is not stored with each batch. */
public final class BatchStateGuard {
    public static Runnable flush;
    /** Drains deferred geometry before the host submits a blended immediate draw. */
    public static Runnable drawFlush;
    /** Host predicate: whether the current draw may be batched, so a program change has to wait. */
    public static volatile BooleanSupplier batchingAllowed = () -> false;
    private static int suspended;

    private BatchStateGuard() {}

    public static void suspend() {
        // The counter is the whole suspension state: wrapping past
        // Integer.MAX_VALUE would leave it negative, which reads as
        // suspended forever and blocks every drain below. Refuse the
        // wrap instead of moving the counter, like the unmatched
        // resume below.
        if (suspended == Integer.MAX_VALUE) {
            throw new IllegalStateException("batch state guard suspension count overflow");
        }
        suspended++;
    }

    public static void resume() {
        // An unmatched resume drove the counter negative, and
        // isSuspended()/run() test it against zero, so the guard then
        // read as suspended for good: no drain ever ran again and each
        // later balanced suspend/resume pair only returned it to the
        // same negative value. Refuse the unmatched resume and move
        // no state, as StackIdAllocator.endContext refuses an end
        // without a begin. Paired and nested suspend/resume, the only
        // shapes the callers use, are unchanged.
        if (suspended <= 0) {
            throw new IllegalStateException("batch state guard resumed without suspend");
        }
        suspended--;
    }
    public static boolean isSuspended() { return suspended != 0; }

    /** Whether the renderer currently in control defers its draws into a batch. */
    public static boolean isBatching() { return batchingAllowed.getAsBoolean(); }

    /** Whether a deferred-geometry drain is installed at all (the common case is none). */
    public static boolean hasFlush() { return flush != null; }

    public static void beforeChange() {
        run(flush);
    }

    /** Lets the host submit deferred geometry before an immediate draw. */
    public static void beforeDraw() {
        run(drawFlush);
    }

    private static void run(Runnable action) {
        if (action == null || suspended != 0 || !GLStateManager.isMainThread()
            || DisplayListManager.getRecordMode() == DisplayListManager.RecordMode.COMPILE) return;
        final CommandRecorder recorder = DisplayListManager.isRecording() ? DisplayListManager.pauseRecording() : null;
        suspend();
        try {
            action.run();
        } finally {
            resume();
            if (recorder != null) DisplayListManager.resumeRecording(recorder);
        }
    }
}
