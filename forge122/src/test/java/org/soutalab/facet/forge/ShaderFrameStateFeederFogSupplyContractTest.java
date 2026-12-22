package org.soutalab.facet.forge;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.uniforms.ShaderFrameState;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Fog supply: {@code fillFog} reads the live GL fog state directly,
 * bypassing the fog stores' refusals, and stored every field raw - a
 * non-finite colour, density or span, a negative density or an unknown
 * mode pushed through a raw route reached the packs' {@code fogColor} /
 * {@code fogDensity} / {@code fogStart} / {@code fogEnd} / {@code fogMode}
 * (and the iris_Fog struct built from them). Each field now keeps its
 * previous value when the readback is unusable; finite values land as
 * given. GL constants: GL_LINEAR 9729, GL_EXP 2048, GL_EXP2 2049.
 */
class ShaderFrameStateFeederFogSupplyContractTest {

    private static ShaderFrameState preset() {
        ShaderFrameState state = new ShaderFrameState();
        state.fogColor.set(0.1f, 0.2f, 0.3f);
        state.fogColorAlpha = 0.9f;
        state.fogDensity = 0.01f;
        state.fogStart = 10.0f;
        state.fogEnd = 100.0f;
        state.fogMode = 2048;
        return state;
    }

    @Test
    void unusableReadbackLeavesEveryFieldStanding() {
        ShaderFrameState state = preset();
        ShaderFrameStateFeeder.applyFogSupply(state,
                Float.NaN, 0.5f, 0.5f, 1.0f, -1.0f, Float.NaN, Float.POSITIVE_INFINITY, 1234);
        assertEquals(0.1f, state.fogColor.x, 1e-6f);
        assertEquals(0.2f, state.fogColor.y, 1e-6f);
        assertEquals(0.3f, state.fogColor.z, 1e-6f);
        assertEquals(0.9f, state.fogColorAlpha, 1e-6f);
        assertEquals(0.01f, state.fogDensity, 1e-6f);
        assertEquals(10.0f, state.fogStart, 1e-6f);
        assertEquals(100.0f, state.fogEnd, 1e-6f);
        assertEquals(2048, state.fogMode);
        // A non-finite density is refused the same way.
        ShaderFrameStateFeeder.applyFogSupply(state,
                0.4f, 0.5f, 0.6f, 1.0f, Float.NaN, 20.0f, 200.0f, 9729);
        assertEquals(0.01f, state.fogDensity, 1e-6f);
    }

    @Test
    void usableReadbackLandsAsGiven() {
        ShaderFrameState state = preset();
        // A negative start is finite and lands; density 0 and GL_LINEAR land.
        ShaderFrameStateFeeder.applyFogSupply(state,
                0.4f, 0.5f, 0.6f, 0.25f, 0.0f, -5.0f, 200.0f, 9729);
        assertEquals(0.4f, state.fogColor.x, 1e-6f);
        assertEquals(0.5f, state.fogColor.y, 1e-6f);
        assertEquals(0.6f, state.fogColor.z, 1e-6f);
        assertEquals(0.25f, state.fogColorAlpha, 1e-6f);
        assertEquals(0.0f, state.fogDensity, 1e-6f);
        assertEquals(-5.0f, state.fogStart, 1e-6f);
        assertEquals(200.0f, state.fogEnd, 1e-6f);
        assertEquals(9729, state.fogMode);
    }
}
