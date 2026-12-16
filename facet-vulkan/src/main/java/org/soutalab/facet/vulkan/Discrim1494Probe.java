package org.soutalab.facet.vulkan;

import org.soutalab.facet.core.FacetDebugFlags;

/**
 * Diagnostic instrument for issue #1494 seat separation (q-facet-v040-2035):
 * the pause-open black first frame that remains after the VUID-01197 fix
 * (acceptance leg q-facet-v040-2014: 01197 zero in both runs, one black frame
 * on pause-open in both runs).
 * Default OFF. Enable with -Dfacet.debug.probes=discrim1494
 * (token inside the consolidated probes property; no new direct property).
 * All logs are bounded.
 *
 * <p>The seat candidate is the owned-under-live-borrow branch of
 * {@code PresentSwapchain.facet$transitionPublishedFrameTextures}: when a
 * published name stands for the frame target's owned colour image while a
 * present borrow is live and the borrow cannot be materialized into the owned
 * image on this buffer, the walk skips the sampling transition and latches
 * {@code mainColorSampledBorrowClosedFrame}. One
 * {@code FACET_BORROW_BRANCH} line per visit of that branch records the
 * discrimination inputs (command-state presence, recording / in-render-pass
 * state, can-materialize verdict, materialize result, skip taken), so a leg
 * run can separate "materialize impossible on this buffer" from
 * "materialize attempted and failed" from "branch never visited".
 */
public final class Discrim1494Probe {
    public static final String TOKEN = "discrim1494";
    private static final int BRANCH_LIMIT = 512;
    private static int branchLines;
    private static boolean enabledCache;
    private static boolean enabledChecked;

    private Discrim1494Probe() {}

    public static synchronized boolean enabled() {
        if (!enabledChecked) {
            enabledCache = FacetDebugFlags.probeBool(TOKEN);
            enabledChecked = true;
        }
        return enabledCache;
    }

    public static synchronized void logBorrowBranch(long frameId, int entryKey,
            long publishedImage, long ownedImage, boolean hasCommandState,
            boolean recording, boolean inRenderPass, boolean canMaterialize,
            boolean materialized, boolean skipped, long cmd) {
        if (!enabled() || branchLines >= BRANCH_LIMIT) return;
        branchLines++;
        System.out.println("[Facet] FACET_BORROW_BRANCH frame=" + frameId
                + " name=" + entryKey
                + " published=0x" + Long.toHexString(publishedImage)
                + " owned=0x" + Long.toHexString(ownedImage)
                + " hasCommandState=" + hasCommandState
                + " recording=" + recording
                + " inRenderPass=" + inRenderPass
                + " canMaterialize=" + canMaterialize
                + " materialized=" + materialized
                + " skipped=" + skipped
                + " cmd=0x" + Long.toHexString(cmd));
    }
}
