package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.FloatBuffer;
import java.nio.IntBuffer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;

/**
 * glLight index guard contract: the light seats index the 8-entry
 * lightDataStates/lightStates arrays (GL_LIGHT0..GL_LIGHT7) unchecked, so a
 * direct GLSM/GLStateManager caller - or display-list replay of a recorded
 * bad light, recorded before the index was taken - crashed with
 * ArrayIndexOutOfBoundsException instead of the GL_INVALID_ENUM /
 * state-unchanged answer GL gives. The raw-GL router already guards
 * 0x4000..0x4007; the seats themselves must drop an invalid light the same
 * way, before recording it.
 */
final class GlLightIndexGuardContractTest {

    @AfterEach
    void cleanup() {
        // Refused lighting calls now record GL_INVALID_ENUM; drain it so
        // it cannot leak into another test's glGetError.
        DirectGlExecutor.EXECUTOR.getError();
    }

    @Test
    void invalidLightSeatsAreDroppedWithoutThrowingOrMutating() {
        int generation = GLSMLighting.getLightingGeneration();
        float exponent = GLStateManager.ctx().lightDataStates[0].spotExponent;
        GLSMLighting.glLightf(GL11.GL_LIGHT0 + 8, GL11.GL_SPOT_EXPONENT, 10.0f);
        GLSMLighting.glLightf(GL11.GL_LIGHT0 - 1, GL11.GL_SPOT_EXPONENT, 10.0f);
        GLSMLighting.glLighti(GL11.GL_LIGHT0 + 8, GL11.GL_SPOT_EXPONENT, 10);
        GLSMLighting.glLight(GL11.GL_LIGHT0 + 8, GL11.GL_SPOT_EXPONENT, FloatBuffer.wrap(new float[] {10.0f}));
        GLSMLighting.glLight(GL11.GL_LIGHT0 - 1, GL11.GL_SPOT_EXPONENT, IntBuffer.wrap(new int[] {10}));
        assertEquals(generation, GLSMLighting.getLightingGeneration(), "invalid light must not move generation");
        assertEquals(exponent, GLStateManager.ctx().lightDataStates[0].spotExponent, 1e-6f);
    }

    @Test
    void invalidGlGetLightLeavesTheBufferUntouched() {
        FloatBuffer floats = FloatBuffer.wrap(new float[] {7.0f});
        GLSMLighting.glGetLight(GL11.GL_LIGHT0 + 8, GL11.GL_SPOT_EXPONENT, floats);
        assertEquals(7.0f, floats.get(0), 1e-6f);
        IntBuffer ints = IntBuffer.wrap(new int[] {7});
        GLSMLighting.glGetLight(GL11.GL_LIGHT0 - 1, GL11.GL_SPOT_EXPONENT, ints);
        assertEquals(7, ints.get(0));
    }

    @Test
    void invalidEnableDisableLightIndexIsDropped() {
        boolean wasEnabled = GLStateManager.ctx().lightStates[0].isEnabled();
        try {
            GLSMLighting.enableLight(8);
            GLSMLighting.enableLight(-1);
            GLSMLighting.disableLight(8);
            GLSMLighting.disableLight(-1);
            GLSMLighting.enableLight(0);
            assertTrue(GLStateManager.ctx().lightStates[0].isEnabled(), "valid index still enables");
            GLSMLighting.disableLight(0);
            assertFalse(GLStateManager.ctx().lightStates[0].isEnabled(), "valid index still disables");
        } finally {
            GLStateManager.ctx().lightStates[0].setEnabled(wasEnabled);
        }
    }

    @Test
    void validLightSeatStillApplies() {
        var light = GLStateManager.ctx().lightDataStates[7];
        float exponent = light.spotExponent;
        int generation = GLSMLighting.getLightingGeneration();
        try {
            GLSMLighting.glLightf(GL11.GL_LIGHT7, GL11.GL_SPOT_EXPONENT, 12.0f);
            assertEquals(12.0f, light.spotExponent, 1e-6f);
            assertEquals(generation + 1, GLSMLighting.getLightingGeneration());
            FloatBuffer out = FloatBuffer.wrap(new float[] {0.0f});
            GLSMLighting.glGetLight(GL11.GL_LIGHT7, GL11.GL_SPOT_EXPONENT, out);
            assertEquals(12.0f, out.get(0), 1e-6f);
        } finally {
            light.spotExponent = exponent;
        }
    }
}
