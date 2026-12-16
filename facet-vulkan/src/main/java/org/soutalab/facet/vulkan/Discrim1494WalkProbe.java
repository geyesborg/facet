package org.soutalab.facet.vulkan;

import org.soutalab.facet.core.FacetDebugFlags;

/**
 * Diagnostic instrument for issue #1494 seat separation, second round
 * (q-facet-v040-2043): the pause-open black first frame still reproduces on
 * current main, while the owned-under-live-borrow branch instrumented by
 * {@link Discrim1494Probe} was never visited in either leg run
 * (q-facet-v040-2038), so that branch is excluded as the seat.
 * Default OFF. Enable with -Dfacet.debug.probes=discrim1494walk
 * (token inside the consolidated probes property; no new direct property).
 * All logs are bounded.
 *
 * <p>This probe covers the paths the borrow instrument does not: every
 * sampling-side ({@code general == false}) decision of
 * {@code PresentSwapchain.facet$transitionPublishedFrameTextures} other than
 * the borrow branch. One {@code FACET_WALK_PATH} line per published name
 * records which path the name took (attach-skip, pair-name skip, or the
 * normal sampling transition), the image it stands for, whether it is the
 * frame colour image or the frame target's owned colour image, whether a
 * present borrow was live, and the foreign ledger's confirmed layout before
 * the transition plus the transition's destination layout. A sampling walk
 * that returns early because the cached walk is still valid records one
 * {@code FACET_WALK_SKIPPED} line instead, so "the walk never ran on the
 * black frame" is itself a measured outcome rather than an absence.
 */
public final class Discrim1494WalkProbe {
    public static final String TOKEN = "discrim1494walk";
    public static final String PATH_ATTACH_SKIP = "ATTACH_SKIP";
    public static final String PATH_PAIR_SKIP = "PAIR_SKIP";
    public static final String PATH_NORMAL_SAMPLE = "NORMAL_SAMPLE";
    private static final int PATH_LIMIT = 2048;
    private static final int SKIP_LIMIT = 512;
    private static int pathLines;
    private static int skipLines;
    private static boolean enabledCache;
    private static boolean enabledChecked;

    private Discrim1494WalkProbe() {}

    public static synchronized boolean enabled() {
        if (!enabledChecked) {
            enabledCache = FacetDebugFlags.probeBool(TOKEN);
            enabledChecked = true;
        }
        return enabledCache;
    }

    /**
     * Pure classification of a sampling-side walk visit that is known not to
     * be the owned-under-live-borrow branch (that branch keeps its own
     * instrument, {@link Discrim1494Probe#logBorrowBranch}).
     */
    public static String classify(boolean attachSkip, boolean pairName) {
        if (attachSkip) {
            return PATH_ATTACH_SKIP;
        }
        if (pairName) {
            return PATH_PAIR_SKIP;
        }
        return PATH_NORMAL_SAMPLE;
    }

    public static synchronized void logWalkPath(long frameId, int entryKey, String path,
            long publishedImage, long frameColorImage, long ownedImage, boolean borrowLive,
            boolean depthName, int ledgerConfirmed, int destinationLayout, long cmd) {
        if (!enabled() || pathLines >= PATH_LIMIT) return;
        pathLines++;
        System.out.println("[Facet] FACET_WALK_PATH frame=" + frameId
                + " name=" + entryKey
                + " path=" + path
                + " published=0x" + Long.toHexString(publishedImage)
                + " frameColor=0x" + Long.toHexString(frameColorImage)
                + " owned=0x" + Long.toHexString(ownedImage)
                + " isFrameColor=" + (publishedImage != 0L && publishedImage == frameColorImage)
                + " isOwned=" + (publishedImage != 0L && publishedImage == ownedImage)
                + " borrowLive=" + borrowLive
                + " depth=" + depthName
                + " ledgerConfirmed=" + Discrim1957Probe.layoutName(ledgerConfirmed)
                + "(" + ledgerConfirmed + ")"
                + " dest=" + Discrim1957Probe.layoutName(destinationLayout)
                + "(" + destinationLayout + ")"
                + " cmd=0x" + Long.toHexString(cmd));
    }

    public static synchronized void logWalkSkipped(long frameId, long cmd) {
        if (!enabled() || skipLines >= SKIP_LIMIT) return;
        skipLines++;
        System.out.println("[Facet] FACET_WALK_SKIPPED frame=" + frameId
                + " reason=sampledWalkStillValid"
                + " cmd=0x" + Long.toHexString(cmd));
    }
}
