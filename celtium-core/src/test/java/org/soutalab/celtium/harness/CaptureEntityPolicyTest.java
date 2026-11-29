package org.soutalab.celtium.harness;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The capture body's keep decision over every combination of the three scene flags. The regression
 * this pins is the entity scene's shape: {@code keepEntities} alone must keep the cast, because the
 * per-tick sweep already exempts it and a capture that removes what the sweep kept photographs an
 * empty scene and reports the emptiness as the world's own state.
 */
class CaptureEntityPolicyTest {

    @Test
    void noFlagRemoves() {
        assertFalse(CaptureEntityPolicy.keepsEntities(false, false, false));
        assertEquals("", CaptureEntityPolicy.keepReason(false, false, false));
    }

    @Test
    void keepEntitiesAloneKeeps() {
        assertTrue(CaptureEntityPolicy.keepsEntities(false, false, true));
        assertEquals("keepEntities", CaptureEntityPolicy.keepReason(false, false, true));
    }

    @Test
    void captureEntitiesAloneKeeps() {
        assertTrue(CaptureEntityPolicy.keepsEntities(true, false, false));
        assertEquals("captureEntities", CaptureEntityPolicy.keepReason(true, false, false));
    }

    @Test
    void entityEffectPairAloneKeeps() {
        assertTrue(CaptureEntityPolicy.keepsEntities(false, true, false));
        assertEquals("entityEffectPair", CaptureEntityPolicy.keepReason(false, true, false));
    }

    @Test
    void reasonNamesEveryKeepingFlagInOrder() {
        assertEquals("captureEntities+entityEffectPair",
                CaptureEntityPolicy.keepReason(true, true, false));
        assertEquals("captureEntities+keepEntities",
                CaptureEntityPolicy.keepReason(true, false, true));
        assertEquals("entityEffectPair+keepEntities",
                CaptureEntityPolicy.keepReason(false, true, true));
        assertEquals("captureEntities+entityEffectPair+keepEntities",
                CaptureEntityPolicy.keepReason(true, true, true));
    }

    @Test
    void reasonIsEmptyExactlyWhenNothingIsKept() {
        for (int mask = 0; mask < 8; mask++) {
            boolean capture = (mask & 1) != 0;
            boolean pair = (mask & 2) != 0;
            boolean keep = (mask & 4) != 0;
            assertEquals(CaptureEntityPolicy.keepsEntities(capture, pair, keep),
                    !CaptureEntityPolicy.keepReason(capture, pair, keep).isEmpty(),
                    "mask " + mask);
        }
    }
}
