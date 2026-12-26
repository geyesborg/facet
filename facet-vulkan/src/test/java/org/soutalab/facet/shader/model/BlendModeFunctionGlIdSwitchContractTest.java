package org.soutalab.facet.shader.model;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.shader.BlendFactor;

/**
 * {@code toBlendFactor(int)} resolves a GL blend-factor id by switch
 * instead of scanning {@code values()}, whose array clone every call
 * used to pay (four times per blend state converted). Every known id
 * still resolves to its own factor, and an unknown id still falls
 * back to {@code ONE}.
 */
class BlendModeFunctionGlIdSwitchContractTest {

    /** The pre-seat scan, kept as the oracle. */
    private static BlendFactor scanMirror(int glId) {
        for (BlendModeFunction fn : BlendModeFunction.values()) {
            if (fn.getGlId() == glId) {
                return fn.toBlendFactor();
            }
        }
        return BlendFactor.ONE;
    }

    @Test
    void everyKnownGlIdResolvesToItsOwnFactor() {
        for (BlendModeFunction fn : BlendModeFunction.values()) {
            assertEquals(fn.toBlendFactor(),
                    BlendModeFunction.toBlendFactor(fn.getGlId()),
                    fn.name());
        }
    }

    @Test
    void unknownGlIdsFallBackToOne() {
        assertEquals(BlendFactor.ONE, BlendModeFunction.toBlendFactor(-1));
        assertEquals(BlendFactor.ONE, BlendModeFunction.toBlendFactor(2));
        assertEquals(BlendFactor.ONE,
                BlendModeFunction.toBlendFactor(Integer.MIN_VALUE));
        assertEquals(BlendFactor.ONE,
                BlendModeFunction.toBlendFactor(Integer.MAX_VALUE));
    }

    @Test
    void matchesScanMirrorAcrossTheGlIdRange() {
        // The known ids are 0, 1 and 0x0300..0x0308; sweep well past
        // both ends so a transposed or off-by-one case cannot hide.
        for (int glId = -16; glId <= 0x0400; glId++) {
            assertEquals(scanMirror(glId),
                    BlendModeFunction.toBlendFactor(glId),
                    "glId " + glId);
        }
    }
}
