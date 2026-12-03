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
    // Residual-seat instruments (DESIGN-R287-RESIDUAL-BY-NEON-2026-12-03 §3.3):
    // Lane 1 reversed pipeline binds, Lane 2 projection remap skips, the
    // projection matrix a guest reads back under ZERO_TO_ONE, and the sink's
    // effective depth-write / cull / front-face on ZERO_TO_ONE draws.
    private static long lane1ReversedBinds;
    private static long projectionRemapSkipped;
    private static long projReadZeroToOne;
    private static long projReadReversed;
    private static long projReadStandard;
    private static float projReadLastM10 = Float.NaN;
    private static float projReadLastM14 = Float.NaN;
    private static long depthWriteTrueDraws;
    private static long depthWriteFalseDraws;
    private static long cullBackDraws;
    private static long cullFrontDraws;
    private static long cullNoneDraws;
    private static int lastFrontFaceVk = -1;
    private static boolean lastBorrowedFlip;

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

    /** Records one bind of the Lane 1 reversed-depth pipeline variant. */
    public static synchronized void noteLane1ReversedBind() {
        lane1ReversedBinds++;
    }

    /** Records one Lane 2 projection remap skipped under ZERO_TO_ONE. */
    public static synchronized void noteProjectionRemapSkipped() {
        projectionRemapSkipped++;
    }

    /**
     * Records one guest read-back of the projection matrix under ZERO_TO_ONE
     * (bundle-3 discriminator): a reversed-Z infinite-far matrix has
     * {@code m[10] == 0} and {@code m[14] > 0}; the standard forward matrix
     * has {@code m[10] < -0.5} and {@code m[14] < 0}.
     */
    public static synchronized void noteProjRead(float[] matrix) {
        projReadZeroToOne++;
        projReadLastM10 = matrix[10];
        projReadLastM14 = matrix[14];
        if (matrix[10] >= -1.0e-4f && matrix[14] > 0.0f) {
            projReadReversed++;
        } else if (matrix[10] < -0.5f && matrix[14] < 0.0f) {
            projReadStandard++;
        }
    }

    /** Records the effective depth-write of one ZERO_TO_ONE depth-tested sink draw. */
    public static synchronized void noteDepthWriteDraw(boolean depthWriteEnabled) {
        if (depthWriteEnabled) {
            depthWriteTrueDraws++;
        } else {
            depthWriteFalseDraws++;
        }
    }

    /** Records the effective cull mode / front face of one ZERO_TO_ONE sink draw. */
    public static synchronized void noteCullDraw(int cullModeVk, int frontFaceVk, boolean borrowedFlip) {
        // VK cull modes: NONE = 0, FRONT = 1, BACK = 2.
        if (cullModeVk == 2) {
            cullBackDraws++;
        } else if (cullModeVk == 1) {
            cullFrontDraws++;
        } else if (cullModeVk == 0) {
            cullNoneDraws++;
        }
        lastFrontFaceVk = frontFaceVk;
        lastBorrowedFlip = borrowedFlip;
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
                + " r287TranslatorRemapKept=" + translatorRemapKept
                + " r287Lane1ReversedBinds=" + lane1ReversedBinds
                + " r287ProjRemapSkipped=" + projectionRemapSkipped
                + " r287ProjReadZeroToOne=" + projReadZeroToOne
                + " r287ProjReadReversed=" + projReadReversed
                + " r287ProjReadStandard=" + projReadStandard
                + " r287ProjReadLastM10=" + projReadLastM10
                + " r287ProjReadLastM14=" + projReadLastM14
                + " r287DepthWriteTrueDraws=" + depthWriteTrueDraws
                + " r287DepthWriteFalseDraws=" + depthWriteFalseDraws
                + " r287CullBackDraws=" + cullBackDraws
                + " r287CullFrontDraws=" + cullFrontDraws
                + " r287CullNoneDraws=" + cullNoneDraws
                + " r287LastFrontFaceVk=" + lastFrontFaceVk
                + " r287LastBorrowedFlip=" + lastBorrowedFlip;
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
        lane1ReversedBinds = 0;
        projectionRemapSkipped = 0;
        projReadZeroToOne = 0;
        projReadReversed = 0;
        projReadStandard = 0;
        projReadLastM10 = Float.NaN;
        projReadLastM14 = Float.NaN;
        depthWriteTrueDraws = 0;
        depthWriteFalseDraws = 0;
        cullBackDraws = 0;
        cullFrontDraws = 0;
        cullNoneDraws = 0;
        lastFrontFaceVk = -1;
        lastBorrowedFlip = false;
    }
}
