package org.soutalab.facet.forge;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.uniforms.ShaderFrameState;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Sky colour supply: the feeder stored the world's sky colour raw, so a
 * modded provider or biome returning a non-finite component fed the packs
 * a NaN {@code skyColor} and poisoned every sky/fog blend derived from it
 * for that frame. A non-finite tuple now leaves the previous colour
 * standing; finite components land as given.
 */
class ShaderFrameStateFeederSkyColorContractTest {

    @Test
    void nonFiniteSkyColourLeavesThePreviousColourStanding() {
        ShaderFrameState state = new ShaderFrameState();
        state.skyColor.set(0.1f, 0.2f, 0.3f);
        ShaderFrameStateFeeder.applySkyColor(state, Float.NaN, 0.5f, 0.5f);
        ShaderFrameStateFeeder.applySkyColor(state, 0.5f, Float.POSITIVE_INFINITY, 0.5f);
        ShaderFrameStateFeeder.applySkyColor(state, 0.5f, 0.5f, Float.NEGATIVE_INFINITY);
        assertEquals(0.1f, state.skyColor.x, 1e-6f);
        assertEquals(0.2f, state.skyColor.y, 1e-6f);
        assertEquals(0.3f, state.skyColor.z, 1e-6f);
    }

    @Test
    void finiteSkyColourLandsAsGiven() {
        ShaderFrameState state = new ShaderFrameState();
        ShaderFrameStateFeeder.applySkyColor(state, 0.4f, 0.5f, 0.6f);
        assertEquals(0.4f, state.skyColor.x, 1e-6f);
        assertEquals(0.5f, state.skyColor.y, 1e-6f);
        assertEquals(0.6f, state.skyColor.z, 1e-6f);
        // Past 1 is finite and lands: the guard is not a clamp.
        ShaderFrameStateFeeder.applySkyColor(state, 1.5f, 0.5f, 0.6f);
        assertEquals(1.5f, state.skyColor.x, 1e-6f);
    }
}
