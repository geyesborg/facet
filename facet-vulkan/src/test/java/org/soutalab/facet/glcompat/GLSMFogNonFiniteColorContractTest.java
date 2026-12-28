package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.reflect.Field;
import java.nio.FloatBuffer;

import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;

/**
 * The GLSM fog cache store refuses a non-finite fog colour, the shared
 * ImmediateFogState.validColor rule the other two fog stores apply
 * (#3491 left this store as a separate seat). Storing NaN/Infinity here
 * answered the poisoned tuple back to GL_FOG_COLOR readers and bumped the
 * fragment generation while those stores kept the previous colour.
 */
final class GLSMFogNonFiniteColorContractTest {

    @Test
    void nonFiniteBufferColourLeavesPreviousColourStanding() throws Exception {
        withFogSeat(() -> {
            GLSMFog.glFog(GL11.GL_FOG_COLOR,
                    FloatBuffer.wrap(new float[] {0.25f, 0.5f, 0.75f, 1.0f}));
            GLSMFog.glFog(GL11.GL_FOG_COLOR,
                    FloatBuffer.wrap(new float[] {Float.NaN, 0.5f, 0.75f, 1.0f}));
            assertEquals(0.25f, GLSMFog.getFogColor().x, 1e-6f);
            GLSMFog.glFog(GL11.GL_FOG_COLOR,
                    FloatBuffer.wrap(new float[] {0.25f, 0.5f, 0.75f, Float.POSITIVE_INFINITY}));
            assertEquals(1.0f, GLSMFog.getFogAlpha(), 1e-6f);
            assertEquals(0.75f, GLSMFog.getFogColor().z, 1e-6f);
        });
    }

    @Test
    void nonFiniteFogColorLeavesPreviousColourStanding() throws Exception {
        withFogSeat(() -> {
            GLSMFog.fogColor(0.25f, 0.5f, 0.75f, 1.0f);
            GLSMFog.fogColor(Float.NEGATIVE_INFINITY, 0.5f, 0.75f, 1.0f);
            assertEquals(0.25f, GLSMFog.getFogColor().x, 1e-6f);
            GLSMFog.fogColor(0.25f, Float.NaN, 0.75f, 1.0f);
            assertEquals(0.5f, GLSMFog.getFogColor().y, 1e-6f);
        });
    }

    @Test
    void finiteColourStillLands() throws Exception {
        withFogSeat(() -> {
            GLSMFog.glFog(GL11.GL_FOG_COLOR,
                    FloatBuffer.wrap(new float[] {0.1f, 0.2f, 0.3f, 0.4f}));
            assertEquals(0.1f, GLSMFog.getFogColor().x, 1e-6f);
            assertEquals(0.4f, GLSMFog.getFogAlpha(), 1e-6f);
            GLSMFog.fogColor(0.6f, 0.7f, 0.8f, 0.9f);
            assertEquals(0.8f, GLSMFog.getFogColor().z, 1e-6f);
            assertEquals(0.9f, GLSMFog.getFogAlpha(), 1e-6f);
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
        float[] buffer = new float[4];
        for (int i = 0; i < 4; i++) {
            buffer[i] = fog.getFogColorBuffer().get(i);
        }
        try {
            splash.setBoolean(null, true);
            GLStateManager.HAS_MULTIPLE_SET.addFeature(GL11.GL_FOG_COLOR);
            body.run();
        } finally {
            // Refused fog calls record a GL error; drain it so it cannot leak.
            DirectGlExecutor.EXECUTOR.getError();
            fog.getFogColor().set(r, g, b);
            fog.setFogAlpha(alpha);
            for (int i = 0; i < 4; i++) {
                fog.getFogColorBuffer().put(i, buffer[i]);
            }
            if (!hadFeature) {
                GLStateManager.HAS_MULTIPLE_SET.remove(GL11.GL_FOG_COLOR);
            }
            splash.setBoolean(null, previousSplash);
        }
    }
}
