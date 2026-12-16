package org.soutalab.facet.vulkan;

import org.soutalab.facet.core.FacetDebugFlags;

/**
 * Diagnostic instruments for issue #1494 discrimination leg (q-facet-v040-1957,
 * spec: facet1954-seat-1216 RESULT 2026-12-16 section 4).
 * Default OFF. Enable with -Dfacet.debug.probes=discrim1957
 * (token inside the consolidated probes property; no new direct property).
 * All logs are bounded. Content probe is one-shot.
 */
public final class Discrim1957Probe {
    public static final String TOKEN = "discrim1957";
    private static final int WALK_LIMIT = 512;
    private static final int OWNER_LIMIT = 512;
    private static int walkLines;
    private static int ownerLines;
    private static boolean contentProbeDone;
    private static boolean enabledCache;
    private static boolean enabledChecked;

    private Discrim1957Probe() {}

    public static synchronized boolean enabled() {
        if (!enabledChecked) {
            enabledCache = FacetDebugFlags.probeBool(TOKEN);
            enabledChecked = true;
        }
        return enabledCache;
    }

    public static String layoutName(int layout) {
        return switch (layout) {
            case 0 -> "UNDEFINED";
            case 1 -> "GENERAL";
            case 2 -> "COLOR_ATTACHMENT";
            case 3 -> "DEPTH_STENCIL_ATTACHMENT";
            case 4 -> "DEPTH_STENCIL_READ_ONLY";
            case 5 -> "SHADER_READ";
            case 6 -> "TRANSFER_SRC";
            case 7 -> "TRANSFER_DST";
            case 8 -> "PREINITIALIZED";
            case 9 -> "DEPTH_READ_ONLY_STENCIL_ATTACHMENT";
            case 10 -> "DEPTH_ATTACHMENT_STENCIL_READ_ONLY";
            case 1000111000 -> "PRESENT_SRC";
            default -> "LAYOUT_" + layout;
        };
    }

    public static synchronized void logWalk(long frameId, long publishedImage, long frameColorImage,
            long ownedImage, boolean borrowLive, int ownedLayoutField, int ownedSavedLayout,
            int ledgerConfirmed, long cmd) {
        if (!enabled() || walkLines >= WALK_LIMIT) return;
        walkLines++;
        System.out.println("[Facet] FACET_WALK_FRAME_SAMPLE frame=" + frameId
                + " published=0x" + Long.toHexString(publishedImage)
                + " frameColor=0x" + Long.toHexString(frameColorImage)
                + " owned=0x" + Long.toHexString(ownedImage)
                + " borrowLive=" + borrowLive
                + " ownedLayoutField=" + layoutName(ownedLayoutField) + "(" + ownedLayoutField + ")"
                + " ownedSavedLayout=" + layoutName(ownedSavedLayout) + "(" + ownedSavedLayout + ")"
                + " ledgerConfirmed=" + layoutName(ledgerConfirmed) + "(" + ledgerConfirmed + ")"
                + " cmd=0x" + Long.toHexString(cmd));
    }

    public static synchronized void logOwner(String site, long image, int toLayout, boolean noted, long cmd) {
        if (!enabled() || ownerLines >= OWNER_LIMIT) return;
        ownerLines++;
        System.out.println("[Facet] FACET_OWNER_LAYOUT site=" + site
                + " image=0x" + Long.toHexString(image)
                + " to=" + layoutName(toLayout) + "(" + toLayout + ")"
                + " noted=" + noted
                + " cmd=0x" + Long.toHexString(cmd));
    }

    private static int divergenceLines;

    /**
     * The 01197 discriminating instrument (#1494): one line per published-name walk visit where the
     * foreign ledger's confirmed layout for the frame target's owned colour image disagrees with the
     * owner's own layout record. The first divergence in a run names the state the stale
     * {@code oldLayout} barrier (VUID-VkImageMemoryBarrier-oldLayout-01197) would have declared;
     * after the walk-side owner sync, a run with no such line and no 01197 has no divergence left.
     */
    public static synchronized void logOwnedDivergence(long frameId, long ownedImage,
            int ledgerConfirmed, int ownerLayout, long cmd) {
        if (!enabled() || divergenceLines >= WALK_LIMIT || ledgerConfirmed == ownerLayout) return;
        divergenceLines++;
        System.out.println("[Facet] FACET_OWNED_LAYOUT_DIVERGENCE frame=" + frameId
                + " owned=0x" + Long.toHexString(ownedImage)
                + " ledgerConfirmed=" + layoutName(ledgerConfirmed) + "(" + ledgerConfirmed + ")"
                + " ownerLayout=" + layoutName(ownerLayout) + "(" + ownerLayout + ")"
                + " cmd=0x" + Long.toHexString(cmd));
    }

    /** Returns true exactly once, for the caller that should take the owned-content readback. */
    public static synchronized boolean claimContentProbe() {
        if (!enabled() || contentProbeDone) return false;
        contentProbeDone = true;
        return true;
    }

    public static synchronized void logContentProbe(long image, float mean) {
        System.out.println("[Facet] FACET_OWNED_CONTENT_PROBE image=0x" + Long.toHexString(image)
                + " meanRGB=" + mean + " black=" + (mean >= 0.0f && mean < 1.0f));
    }
}
