package org.soutalab.celtium.harness;

/**
 * The validation capture body's decision about the live entities in the frame it is about to record,
 * as a pure function of the scene's three flags.
 * <p>
 * The capture normally removes every non-player entity before it records, so the terrain comparison
 * measures terrain and the sky only. Three scene flags exempt the live set from that removal, and the
 * exemption set is the whole contract: a scene kept alive by any one of them must be photographed
 * alive. The set used to be read at two seats that disagreed - the per-tick sweep exempted
 * {@code keepEntities} and the capture body did not - so a scene that set only {@code keepEntities}
 * (the entity scene) had its cast removed by the capture itself and then reported
 * {@code nonPlayerEntitiesAtCapture=0} as if the world had been empty. Keeping the decision in one
 * pure place, with the reason named from the same inputs, is what stops the two seats drifting apart
 * again.
 */
public final class CaptureEntityPolicy {

    private CaptureEntityPolicy() {
    }

    /** Whether the capture keeps the live entities instead of removing them before it records. */
    public static boolean keepsEntities(boolean captureEntities, boolean entityEffectPair, boolean keepEntities) {
        return captureEntities || entityEffectPair || keepEntities;
    }

    /**
     * The flags that kept the entities, joined with {@code +} in the order the capture has always
     * named them ({@code captureEntities}, {@code entityEffectPair}, {@code keepEntities}); the empty
     * string when no flag did, which is exactly when {@link #keepsEntities} is false.
     */
    public static String keepReason(boolean captureEntities, boolean entityEffectPair, boolean keepEntities) {
        StringBuilder reason = new StringBuilder();
        if (captureEntities) {
            reason.append("captureEntities");
        }
        if (entityEffectPair) {
            if (reason.length() > 0) {
                reason.append('+');
            }
            reason.append("entityEffectPair");
        }
        if (keepEntities) {
            if (reason.length() > 0) {
                reason.append('+');
            }
            reason.append("keepEntities");
        }
        return reason.toString();
    }
}
