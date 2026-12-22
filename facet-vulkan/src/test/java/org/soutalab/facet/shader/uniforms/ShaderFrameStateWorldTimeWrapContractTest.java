package org.soutalab.facet.shader.uniforms;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ShaderFrameStateWorldTimeWrapContractTest {

    @Test
    void negativeWorldTimeWrapsIntoTheDay() {
        ShaderFrameState state = new ShaderFrameState();
        state.worldTime = -100L;
        assertEquals(23900.0f, state.worldTimeSmoothOrRaw(), 0.0f);
        state.worldTime = -24000L;
        assertEquals(0.0f, state.worldTimeSmoothOrRaw(), 0.0f);
        state.worldTime = -24001L;
        assertEquals(23999.0f, state.worldTimeSmoothOrRaw(), 0.0f);
    }

    @Test
    void ordinaryWorldTimeUnchanged() {
        ShaderFrameState state = new ShaderFrameState();
        state.worldTime = 45678L;
        assertEquals(21678.0f, state.worldTimeSmoothOrRaw(), 0.0f);
        state.worldTimeSmooth = 42.0f;
        assertEquals(42.0f, state.worldTimeSmoothOrRaw(), 0.0f);
    }
}
