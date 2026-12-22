package org.soutalab.facet.shader.parsing;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.uniforms.SystemTimeUniforms;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SmoothFloatTinyHalfLifeContractTest {

    @AfterEach
    void resetTimer() {
        SystemTimeUniforms.TIMER.reset();
    }

    @Test
    void tinyHalfLifeAtZeroFrameTimeDoesNotPoisonAccumulator() {
        SystemTimeUniforms.TIMER.reset();
        SystemTimeUniforms.TIMER.beginFrame(1_000L);
        SystemTimeUniforms.TIMER.beginFrame(1_000L);
        assertEquals(0.0f, SystemTimeUniforms.TIMER.getLastFrameTime(), 0.0f);
        SmoothFloat smooth = new SmoothFloat();
        assertEquals(0.0f, smooth.updateAndGet(0.0f, 1e-40f, 1e-40f), 0.0f);
        assertEquals(0.0f, smooth.updateAndGet(1.0f, 1e-40f, 1e-40f), 0.0f,
                "no time passed, so the value holds instead of turning NaN");
        SystemTimeUniforms.TIMER.beginFrame(1_000L + 16_000_000L);
        float next = smooth.updateAndGet(1.0f, 600.0f, 200.0f);
        assertTrue(Float.isFinite(next) && next >= 0.0f && next <= 1.0f,
                "later frames smooth normally, got " + next);
    }

    @Test
    void ordinaryHalfLifeStillSnapsAndSmooths() {
        SystemTimeUniforms.TIMER.reset();
        SystemTimeUniforms.TIMER.beginFrame(1_000L);
        SystemTimeUniforms.TIMER.beginFrame(1_000L + 16_000_000L);
        SmoothFloat smooth = new SmoothFloat();
        assertEquals(0.0f, smooth.updateAndGet(0.0f, 0.0f, 0.0f), 0.0f);
        assertEquals(1.0f, smooth.updateAndGet(1.0f, 0.0f, 0.0f), 0.0f);
    }
}
