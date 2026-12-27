package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.reflect.Field;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;
import org.lwjgl.opengl.GL14;

/**
 * The glFog buffer forms refuse an undefined pname, an invalid scalar
 * value, a colour buffer short of four components and an empty scalar
 * buffer before recording. The FloatBuffer form recorded first and let
 * glFogf refuse afterwards, so a compiling display list replayed the
 * refused call; the short/empty forms threw IndexOutOfBoundsException
 * from the executing read (on replay for a compiled short colour)
 * instead of being the GL_INVALID_ENUM / GL_INVALID_VALUE no-op GL
 * makes them.
 */
final class FogBufferRefusalContractTest {

    private static final int GL_COMPILE = 0x1300;
    // Id no other test in this module compiles, so the shared static cache cannot collide.
    private static final int LIST_ID = 780219;

    @AfterEach
    void cleanup() {
        DisplayListManager.glDeleteLists(LIST_ID, 1);
        DisplayListManager.abortIfLeaked();
    }

    @Test
    void shortAndEmptyBuffersLeaveStateStanding() throws Exception {
        withFogSeat(() -> {
            GLSMFog.glFog(GL11.GL_FOG_COLOR,
                    FloatBuffer.wrap(new float[] {0.25f, 0.5f, 0.75f, 1.0f}));
            GLSMFog.glFog(GL11.GL_FOG_COLOR, FloatBuffer.wrap(new float[] {0.9f, 0.9f}));
            assertEquals(0.25f, GLSMFog.getFogColor().x, 1e-6f,
                    "short colour buffer is refused, not read past its limit");
            GLSMFog.glFog(GL11.GL_FOG_COLOR, IntBuffer.wrap(new int[] {Integer.MAX_VALUE}));
            assertEquals(0.25f, GLSMFog.getFogColor().x, 1e-6f);

            GLSMFog.glFogf(GL11.GL_FOG_DENSITY, 0.125f);
            GLSMFog.glFog(GL11.GL_FOG_DENSITY, FloatBuffer.wrap(new float[0]));
            GLSMFog.glFog(GL11.GL_FOG_DENSITY, IntBuffer.wrap(new int[0]));
            assertEquals(0.125f, GLSMFog.getFogState().getDensity(), 1e-6f,
                    "empty scalar buffers are refused, not read past their limit");
        });
    }

    @Test
    void undefinedPnameAndInvalidScalarLeaveStateStanding() throws Exception {
        withFogSeat(() -> {
            GLSMFog.glFogf(GL11.GL_FOG_DENSITY, 0.125f);
            GLSMFog.glFog(GL11.GL_FOG_DENSITY, FloatBuffer.wrap(new float[] {-1.0f}));
            GLSMFog.glFog(0x1234, FloatBuffer.wrap(new float[] {0.5f}));
            GLSMFog.glFog(GL14.GL_BLEND_COLOR, FloatBuffer.wrap(new float[] {0.5f, 0.5f, 0.5f, 1.0f}));
            assertEquals(0.125f, GLSMFog.getFogState().getDensity(), 1e-6f);
            // A valid scalar buffer form still lands.
            GLSMFog.glFog(GL11.GL_FOG_DENSITY, FloatBuffer.wrap(new float[] {0.25f}));
            assertEquals(0.25f, GLSMFog.getFogState().getDensity(), 1e-6f);
        });
    }

    @Test
    void refusedBufferFormsAreNotRecordedForReplay() throws Exception {
        withFogSeat(() -> {
            GLSMFog.glFog(GL11.GL_FOG_COLOR,
                    FloatBuffer.wrap(new float[] {0.25f, 0.5f, 0.75f, 1.0f}));
            GLSMFog.glFogf(GL11.GL_FOG_DENSITY, 0.125f);
            DisplayListManager.glNewList(LIST_ID, GL_COMPILE);
            GLSMFog.glFog(GL11.GL_FOG_COLOR, FloatBuffer.wrap(new float[] {0.9f, 0.9f}));
            GLSMFog.glFog(GL11.GL_FOG_DENSITY, FloatBuffer.wrap(new float[] {-1.0f}));
            GLSMFog.glFog(0x1234, FloatBuffer.wrap(new float[] {0.5f}));
            GLSMFog.glFog(GL11.GL_FOG_START, FloatBuffer.wrap(new float[] {32.0f}));
            DisplayListManager.glEndList();
            DisplayListManager.glCallList(LIST_ID);
            assertEquals(0.25f, GLSMFog.getFogColor().x, 1e-6f,
                    "compiled short colour must not replay");
            assertEquals(0.125f, GLSMFog.getFogState().getDensity(), 1e-6f,
                    "compiled invalid scalar must not replay");
            assertEquals(32.0f, GLSMFog.getFogState().getStart(), 1e-6f,
                    "compiled valid scalar still replays");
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
        float density = fog.getDensity(), start = fog.getStart();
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
            fog.setDensity(density);
            fog.setStart(start);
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
