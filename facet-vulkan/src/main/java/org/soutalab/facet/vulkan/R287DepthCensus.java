package org.soutalab.facet.vulkan;

/**
 * R-287 (Reversed-Z contract) effective-value census: what the depth state
 * actually did while the clip-control ledger was in {@code GL_ZERO_TO_ONE}
 * mode, as opposed to what the ledger accepted.
 * <p>
 * Three readings ride here:
 * <ol>
 *   <li>The effective {@code compareOp} of every Lane 3 draw that resolved a
 *   pipeline while {@code GL_ZERO_TO_ONE} was in force (F2' instrument: it says
 *   whether FP2's own Mixin {@code depthFunc} inversion reaches the tracker - a
 *   GEQUAL-family reading on depth-tested draws means it does, a LEQUAL reading
 *   means it does not).</li>
 *   <li>The frame-head main depth clear (F3'): the latched value that would
 *   have been used against the live guest {@code clearDepth} that was used, so
 *   an acceptance leg can confirm {@code 0.0} took effect from the
 *   {@code FACET_VERIFY} line.</li>
 *   <li>How many translator lowerings skipped vs kept the {@code [-1, 1] -> [0, 1]}
 *   clip-depth remap (F1' positive control).</li>
 * </ol>
 */
public final class R287DepthCensus {

    private static long drawsZeroToOne;
    private static long depthTestDrawsZeroToOne;
    private static int lastCompareOpVk = -1;
    private static long gequalFamily;
    private static long lequalFamily;
    private static long otherCompare;
    private static long mainClearsZeroToOne;
    private static double lastLatchedDepth = Double.NaN;
    private static double lastEffectiveDepth = Double.NaN;
    private static long translatorRemapSkipped;
    private static long translatorRemapKept;

    private R287DepthCensus() {
    }

    /** Records one draw's effective Vulkan compareOp (called from the sink's pipeline seat). */
    public static synchronized void noteEffectiveCompareOp(boolean depthTestEnabled, int vkCompareOp) {
        if (ClipControlState.current().depthMode() != ClipControlState.ZERO_TO_ONE) {
            return;
        }
        drawsZeroToOne++;
        if (!depthTestEnabled) {
            if (lastCompareOpVk == -1) {
                lastCompareOpVk = vkCompareOp;
            }
            return;
        }
        depthTestDrawsZeroToOne++;
        lastCompareOpVk = vkCompareOp;
        // VK compare ops: LESS = 1, LESS_OR_EQUAL = 3, GREATER = 4, GREATER_OR_EQUAL = 6.
        if (vkCompareOp == 4 || vkCompareOp == 6) {
            gequalFamily++;
        } else if (vkCompareOp == 1 || vkCompareOp == 3) {
            lequalFamily++;
        } else {
            otherCompare++;
        }
    }

    /** Records one frame-head main depth clear under ZERO_TO_ONE: latched vs effective. */
    public static synchronized void noteMainClear(double latchedDepth, double effectiveDepth) {
        mainClearsZeroToOne++;
        lastLatchedDepth = latchedDepth;
        lastEffectiveDepth = effectiveDepth;
    }

    /** Records whether a translator lowering skipped the clip-depth remap (ZERO_TO_ONE). */
    public static synchronized void noteTranslatorRemap(boolean skipped) {
        if (skipped) {
            translatorRemapSkipped++;
        } else {
            translatorRemapKept++;
        }
    }

    public static synchronized long drawsZeroToOne() {
        return drawsZeroToOne;
    }

    public static synchronized long depthTestDrawsZeroToOne() {
        return depthTestDrawsZeroToOne;
    }

    public static synchronized int lastCompareOpVk() {
        return lastCompareOpVk;
    }

    public static synchronized String summary() {
        return "r287DrawsZeroToOne=" + drawsZeroToOne
                + " r287DepthTestDrawsZeroToOne=" + depthTestDrawsZeroToOne
                + " r287LastCompareOpVk=" + lastCompareOpVk
                + " r287CompareGequalFamily=" + gequalFamily
                + " r287CompareLequalFamily=" + lequalFamily
                + " r287CompareOther=" + otherCompare
                + " r287MainClearsZeroToOne=" + mainClearsZeroToOne
                + " r287LastLatchedDepth=" + lastLatchedDepth
                + " r287LastEffectiveClearDepth=" + lastEffectiveDepth
                + " r287TranslatorRemapSkipped=" + translatorRemapSkipped
                + " r287TranslatorRemapKept=" + translatorRemapKept;
    }

    /** For tests only. */
    public static synchronized void resetForTest() {
        drawsZeroToOne = 0;
        depthTestDrawsZeroToOne = 0;
        lastCompareOpVk = -1;
        gequalFamily = 0;
        lequalFamily = 0;
        otherCompare = 0;
        mainClearsZeroToOne = 0;
        lastLatchedDepth = Double.NaN;
        lastEffectiveDepth = Double.NaN;
        translatorRemapSkipped = 0;
        translatorRemapKept = 0;
    }
}
