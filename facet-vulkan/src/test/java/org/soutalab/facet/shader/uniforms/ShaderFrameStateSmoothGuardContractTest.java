package org.soutalab.facet.shader.uniforms;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ShaderFrameStateSmoothGuardContractTest {

    @Test
    void nanDtAndNonFiniteCurrentSnapInsteadOfNaN() {
        assertEquals(7000.0f, ShaderFrameState.smoothDayTimeTicks(6000.0f, 7000.0, Float.NaN), 0.0f);
        assertEquals(7000.0f, ShaderFrameState.smoothAgeTicks(6000.0f, 7000.0, Float.NaN), 0.0f);
        assertEquals(7000.0f,
                ShaderFrameState.smoothDayTimeTicks(Float.POSITIVE_INFINITY, 7000.0, 0.016f), 0.0f);
        assertEquals(7000.0f,
                ShaderFrameState.smoothAgeTicks(Float.NEGATIVE_INFINITY, 7000.0, 0.016f), 0.0f);
        assertEquals(6000.0f, ShaderFrameState.smoothDayTimeTicks(6000.0f, Double.NaN, 0.016f), 0.0f);
    }

    @Test
    void ordinarySmoothingUnchanged() {
        float next = ShaderFrameState.smoothDayTimeTicks(6000.0f, 7000.0, 1.0f / 60.0f);
        assertTrue(next > 6000.0f && next < 7000.0f, "next " + next);
        assertEquals(23900.0f, ShaderFrameState.smoothDayTimeTicks(Float.NaN, -100.0, 0.016f), 0.0f);
    }
}
