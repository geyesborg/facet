package org.soutalab.facet.glcompat.backend;

import java.util.Locale;
import org.soutalab.facet.glcompat.GlCompatLog;

/**
 * Process-wide Lane 3 refusal accounting for FACET_VERIFY. The main-target remap count
 * rides in the same summary: it is the positive counterpart of the target_incompatible
 * refusals, and a leg reads both from the one line.
 */
public final class DirectGlRefusalCensus {
    public enum Reason {
        COMPILE_FAILED, COMPILE_TIMEOUT, UNSUPPORTED_STAGE, NO_FRAME, TARGET_INCOMPATIBLE,
        FEEDBACK, SAMPLER_UNBOUND, DESCRIPTOR_EXHAUSTED, PIPELINE_FAILED,
        // The frame's uniform snapshot ring could not fit a draw's snapshot. Kept apart
        // from DESCRIPTOR_EXHAUSTED, which is only for a Vulkan descriptor allocation
        // itself failing: the ring write involves no descriptor set (R-279).
        FRAME_RING_EXHAUSTED,
        // An advertised GL entry point whose execution the converter does not serve
        // (query objects, polygon offset clamp): the call is refused here instead of
        // being thrown at the mod that issued it (#439).
        UNSUPPORTED_FEATURE;


        public String key() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    private static final Reason[] REASONS = Reason.values();
    private static final long[] COUNTS = new long[REASONS.length];
    private static long mainTargetRemaps;
    private static long heldDeadBufferDrops;

    private DirectGlRefusalCensus() {}

    public static void note(Reason reason, String detail) {
        // A refusal while a mod GL profile is active is also a Breach of that profile's
        // contract (see ModProfileCensus); the refusal's own count here is unchanged.
        org.soutalab.facet.glcompat.capture.ModProfileCensus.noteBreach("refusal " + reason.key());
        long count;
        synchronized (COUNTS) {
            count = ++COUNTS[reason.ordinal()];
        }
        if (count <= 16) {
            GlCompatLog.LOGGER.warn("Direct GL refusal {}: {}", reason.key(), detail);
        }
    }

    public static long count(Reason reason) {
        synchronized (COUNTS) {
            return COUNTS[reason.ordinal()];
        }
    }

    /**
     * Notes one draw submitted against the sink's main target because the framebuffer bound
     * for drawing is the game's main one (the runtime maps that binding to target id 0
     * instead of realizing the framebuffer as a side target).
     */
    public static void noteMainTargetRemap() {
        synchronized (COUNTS) {
            mainTargetRemaps++;
        }
    }

    public static long mainTargetRemaps() {
        synchronized (COUNTS) {
            return mainTargetRemaps;
        }
    }

    /**
     * Notes one capture-held draw the settle dropped because a buffer it names was
     * already dead (handle zero) when the settle tried to emit it: the sink's safety
     * net turning a would-be null bind - a validation burst on Intel, a device loss
     * on RADV - into a counted, attributable loss. The detail line names the dead
     * side and each span's sink id and provenance (stream vs guest), which is what
     * separates the two killers that can produce this shape: the assembler's stream
     * replacement retiring a held stream buffer, and a guest deleting its own buffer
     * mid-hold. With the sink's hold pin in place this count is expected to stay
     * zero; a nonzero count is the regression signal, read from the same summary.
     *
     * @return the running total, so the caller can bound its own logging
     */
    public static long noteHeldDeadBufferDrop(String detail) {
        org.soutalab.facet.glcompat.capture.ModProfileCensus.noteBreach("held draw's buffer dead at settle");
        long count;
        synchronized (COUNTS) {
            count = ++heldDeadBufferDrops;
        }
        if (count <= 16) {
            GlCompatLog.LOGGER.warn("Direct GL held draw dropped, buffer dead at settle: {}", detail);
        }
        return count;
    }

    public static long heldDeadBufferDrops() {
        synchronized (COUNTS) {
            return heldDeadBufferDrops;
        }
    }

    public static String refusalSummary() {
        synchronized (COUNTS) {
            long total = 0;
            StringBuilder reasons = new StringBuilder();
            for (Reason reason : REASONS) {
                long count = COUNTS[reason.ordinal()];
                total += count;
                if (!reasons.isEmpty()) reasons.append(' ');
                reasons.append(reason.key()).append('=').append(count);
            }
            return "modRefusals=" + total + " modRefusalsByReason[" + reasons + ']'
                    + " mainTargetRemapped=" + mainTargetRemaps
                    + " heldDeadBufferDrops=" + heldDeadBufferDrops;
        }
    }
}
