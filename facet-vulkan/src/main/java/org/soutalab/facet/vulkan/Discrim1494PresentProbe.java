package org.soutalab.facet.vulkan;

import org.soutalab.facet.core.FacetDebugFlags;

/**
 * Diagnostic instrument for issue #1494's remaining question: the pause-open pure-black frame.
 * <p>
 * The walk2046 leg (2026-12-17) reproduced the black frame at frame 99 with every sampling-walk
 * visit on a pair image taking the by-design PAIR_SKIP route (dest GENERAL) and no published name
 * standing for the owned frame image, so neither the walk's transitions nor its borrow-live owned
 * rescue can be the seat, and the existing content probe - which only fires when a walk visit
 * names the owned image - structurally cannot fire on that frame. What no instrument recorded
 * is the present side: which image the black frame's present actually served, and whether that
 * image is the one the frame drew into.
 * <p>
 * This probe closes that blind spot at the two present seats in {@link PresentSwapchain}: one
 * bounded line per present naming the presented candidate, how it classifies against the
 * borrowed / frame-colour / owned images, and whether a present borrow was live. A leg that
 * reproduces the black frame can then read the flicker frame's own line and separate
 * "the present served an image the frame never drew" (present-side seat) from "the present
 * served the drawn image and it was still black" (draw-side seat).
 * <p>
 * Default OFF. Enable with -Dfacet.debug.probes=discrim1494present
 * (token inside the consolidated probes property; no new direct property).
 * All logs are bounded.
 */
public final class Discrim1494PresentProbe {
    public static final String TOKEN = "discrim1494present";
    private static final int PRESENT_LIMIT = 4096;
    private static int presentLines;
    private static boolean enabledCache;
    private static boolean enabledChecked;

    private Discrim1494PresentProbe() {}

    public static synchronized boolean enabled() {
        if (!enabledChecked) {
            enabledCache = FacetDebugFlags.probeBool(TOKEN);
            enabledChecked = true;
        }
        return enabledCache;
    }

    /**
     * Classifies the image a present serves against the images the frame could have drawn into.
     * Pure and device-free so the decision table is contract-testable.
     *
     * @param presented the image the present serves
     * @param borrowed  the live borrowed swapchain image, or 0 when no borrow is live
     * @param frameColor the frame target's current colour image
     * @param owned     the frame target's owned colour image, or 0 when unknown
     * @return one of {@code NONE}, {@code BORROWED}, {@code OWNED}, {@code FRAME_COLOR},
     *         {@code OTHER}
     */
    static String classify(long presented, long borrowed, long frameColor, long owned) {
        if (presented == 0L) {
            return "NONE";
        }
        if (borrowed != 0L && presented == borrowed) {
            return "BORROWED";
        }
        if (owned != 0L && presented == owned) {
            return "OWNED";
        }
        if (frameColor != 0L && presented == frameColor) {
            return "FRAME_COLOR";
        }
        return "OTHER";
    }

    public static synchronized void logPresent(long frameId, long presented, boolean borrowedFlag,
            long borrowedImage, long frameColor, long owned, boolean borrowLive) {
        if (!enabled() || presentLines >= PRESENT_LIMIT) return;
        presentLines++;
        System.out.println("[Facet] FACET_PRESENT_IDENTITY frame=" + frameId
                + " presented=0x" + Long.toHexString(presented)
                + " class=" + classify(presented, borrowedImage, frameColor, owned)
                + " borrowedFlag=" + borrowedFlag
                + " borrowed=0x" + Long.toHexString(borrowedImage)
                + " frameColor=0x" + Long.toHexString(frameColor)
                + " owned=0x" + Long.toHexString(owned)
                + " borrowLive=" + borrowLive);
    }
}
