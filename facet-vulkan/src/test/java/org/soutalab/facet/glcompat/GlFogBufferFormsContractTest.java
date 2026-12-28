package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.reflect.Field;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;

import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;

/**
 * glFog buffer-form contract: the FloatBuffer form reads from the buffer's
 * position (the LWJGL pointer) without mutating the caller's position, and
 * the IntBuffer colour form is normalized signed integers in [-1, 1],
 * matching the raw capture route (DirectGlCaptureEntry SEM_FOG_IV). The
 * GLSM seat used to read absolute indices 0..3, reset the caller position
 * to 0, and scale int colours to roughly [-2, 2].
 */
final class GlFogBufferFormsContractTest {

    @Test
    void floatBufferColourReadsFromPositionAndKeepsIt() throws Exception {
        withFogSeat(() -> {
            FloatBuffer param = FloatBuffer.wrap(new float[] {
                    9.0f, 9.0f, 9.0f, 9.0f, 0.25f, 0.5f, 0.75f, 1.0f});
            param.position(4);
            GLSMFog.glFog(GL11.GL_FOG_COLOR, param);
            assertEquals(4, param.position(), "caller position must not be mutated");
            assertEquals(0.25f, GLSMFog.getFogColor().x, 1e-6f);
            assertEquals(0.5f, GLSMFog.getFogColor().y, 1e-6f);
            assertEquals(0.75f, GLSMFog.getFogColor().z, 1e-6f);
            assertEquals(1.0f, GLSMFog.getFogAlpha(), 1e-6f);
        });
    }

    @Test
    void intBufferColourIsNormalizedSigned() throws Exception {
        withFogSeat(() -> {
            IntBuffer param = IntBuffer.wrap(new int[] {
                    Integer.MAX_VALUE, 0, Integer.MIN_VALUE, Integer.MAX_VALUE});
            GLSMFog.glFog(GL11.GL_FOG_COLOR, param);
            assertEquals(1.0f, GLSMFog.getFogColor().x, 1e-6f);
            assertEquals(0.0f, GLSMFog.getFogColor().y, 1e-6f);
            assertEquals(-1.0f, GLSMFog.getFogColor().z, 1e-6f);
            assertEquals(1.0f, GLSMFog.getFogAlpha(), 1e-6f);
        });
    }

    @Test
    void scalarBufferFormsReadFromPosition() throws Exception {
        withFogSeat(() -> {
            FloatBuffer floats = FloatBuffer.wrap(new float[] {9.0f, 0.125f});
            floats.position(1);
            GLSMFog.glFog(GL11.GL_FOG_DENSITY, floats);
            assertEquals(1, floats.position());
            assertEquals(0.125f, GLSMFog.getFogState().getDensity(), 1e-6f);

            IntBuffer ints = IntBuffer.wrap(new int[] {9, GL11.GL_LINEAR});
            ints.position(1);
            GLSMFog.glFog(GL11.GL_FOG_MODE, ints);
            assertEquals(1, ints.position());
            assertEquals(GL11.GL_LINEAR, GLSMFog.getFogState().getFogMode());
        });
    }

    private interface Body {
        void run() throws Exception;
    }

    private static void withFogSeat(Body body) throws Exception {
        Field splash = GLStateManager.class.getDeclaredField("splashComplete");
        splash.setAccessible(true);
        boolean previousSplash = splash.getBoolean(null);
        boolean hadFeature = GLStateManager.HAS_MULTIPLE_SET.contains(GL11.GL_FOG_COLOR);
        var fog = GLSMFog.getFogState();
        double r = fog.getFogColor().x, g = fog.getFogColor().y, b = fog.getFogColor().z;
        float alpha = fog.getFogAlpha();
        float density = fog.getDensity();
        int mode = fog.getFogMode();
        try {
            splash.setBoolean(null, true);
            GLStateManager.HAS_MULTIPLE_SET.addFeature(GL11.GL_FOG_COLOR);
            body.run();
        } finally {
            // Refused fog calls record a GL error; drain it so it cannot leak.
            DirectGlExecutor.EXECUTOR.getError();
            fog.getFogColor().set(r, g, b);
            fog.setFogAlpha(alpha);
            fog.setDensity(density);
            fog.setFogMode(mode);
            if (!hadFeature) {
                GLStateManager.HAS_MULTIPLE_SET.remove(GL11.GL_FOG_COLOR);
            }
            splash.setBoolean(null, previousSplash);
        }
    }
}
