package org.soutalab.facet.core.state;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/**
 * A non-finite translate or scale must not poison the matrix stack top:
 * writing NaN or an infinity through would corrupt every later draw until
 * a pop or loadIdentity, the same hole the non-finite rotate guard closed
 * in the sibling entry. The refused call is a no-op; finite calls -
 * including zero and negative scale factors and a huge finite translate -
 * are unchanged.
 */
class LightStateRegisterTranslateScaleFiniteContractTest {

    private static float[] top(LightStateRegister register) {
        float[] out = new float[16];
        register.currentMatrix(out);
        return out;
    }

    @Test
    void nonFiniteTranslateLeavesTheTopUnchanged() {
        try (LightStateRegister register = new LightStateRegister()) {
            register.translateCurrentMatrix(1.0f, 2.0f, 3.0f);
            float[] before = top(register);
            register.translateCurrentMatrix(Float.NaN, 0.0f, 0.0f);
            assertArrayEquals(before, top(register), 0.0f);
            register.translateCurrentMatrix(0.0f, Float.POSITIVE_INFINITY, 0.0f);
            assertArrayEquals(before, top(register), 0.0f);
            register.translateCurrentMatrix(0.0f, 0.0f, Float.NEGATIVE_INFINITY);
            assertArrayEquals(before, top(register), 0.0f);
        }
    }

    @Test
    void nonFiniteScaleLeavesTheTopUnchanged() {
        try (LightStateRegister register = new LightStateRegister()) {
            register.scaleCurrentMatrix(2.0f, 3.0f, 4.0f);
            float[] before = top(register);
            register.scaleCurrentMatrix(Float.NaN, 1.0f, 1.0f);
            assertArrayEquals(before, top(register), 0.0f);
            register.scaleCurrentMatrix(1.0f, Float.NEGATIVE_INFINITY, 1.0f);
            assertArrayEquals(before, top(register), 0.0f);
            register.scaleCurrentMatrix(1.0f, 1.0f, Float.POSITIVE_INFINITY);
            assertArrayEquals(before, top(register), 0.0f);
        }
    }

    @Test
    void finiteTranslateAndScaleAreUnchanged() {
        try (LightStateRegister register = new LightStateRegister()) {
            // Zero and negative scale factors are valid and land.
            register.scaleCurrentMatrix(0.0f, -2.0f, 1.0f);
            float[] scaled = top(register);
            assertEquals(0.0f, scaled[0], 0.0f);
            assertEquals(-2.0f, scaled[5], 0.0f);
            assertEquals(1.0f, scaled[10], 0.0f);
            // A huge finite translate lands whole.
            register.loadIdentity();
            register.translateCurrentMatrix(1.0e30f, -1.0e30f, 0.0f);
            float[] moved = top(register);
            assertEquals(1.0e30f, moved[12], 0.0f);
            assertEquals(-1.0e30f, moved[13], 0.0f);
        }
    }
}
