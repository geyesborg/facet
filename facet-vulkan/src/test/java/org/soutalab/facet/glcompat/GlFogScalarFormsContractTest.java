package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.reflect.Field;
import java.nio.IntBuffer;

import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;

/**
 * Scalar glFog form contract: glFogi accepts the same scalar pnames as
 * glFogf (GL_FOG_MODE, GL_FOG_DENSITY, GL_FOG_START, GL_FOG_END), with the
 * integer converted to float, and the GLSM seat refuses the values GL
 * refuses - a negative or non-finite density and an unknown mode are
 * GL_INVALID_VALUE / GL_INVALID_ENUM with state unchanged, the rule
 * ImmediateFogState.validParameter already applies on the native owner.
 * The seat used to ignore every glFogi pname but the mode, and store
 * negative/NaN density and garbage modes that glGetFloat then reported.
 */
final class GlFogScalarFormsContractTest {

    @Test
    void intScalarFormsApplyLikeFloatForms() throws Exception {
        withFogSeat(() -> {
            GLSMFog.glFogi(GL11.GL_FOG_DENSITY, 2);
            assertEquals(2.0f, GLSMFog.getFogState().getDensity(), 1e-6f);
            GLSMFog.glFogi(GL11.GL_FOG_START, 16);
            assertEquals(16.0f, GLSMFog.getFogState().getStart(), 1e-6f);
            GLSMFog.glFogi(GL11.GL_FOG_END, 128);
            assertEquals(128.0f, GLSMFog.getFogState().getEnd(), 1e-6f);
            GLSMFog.glFog(GL11.GL_FOG_DENSITY, IntBuffer.wrap(new int[] {3}));
            assertEquals(3.0f, GLSMFog.getFogState().getDensity(), 1e-6f,
                    "IntBuffer scalar form routes through glFogi");
        });
    }

    @Test
    void invalidDensityAndModeLeaveStateUnchanged() throws Exception {
        withFogSeat(() -> {
            GLSMFog.glFogf(GL11.GL_FOG_DENSITY, 0.25f);
            GLSMFog.glFogi(GL11.GL_FOG_MODE, GL11.GL_LINEAR);
            GLSMFog.glFogf(GL11.GL_FOG_DENSITY, -1.0f);
            assertEquals(0.25f, GLSMFog.getFogState().getDensity(), 1e-6f,
                    "negative density is GL_INVALID_VALUE");
            GLSMFog.glFogf(GL11.GL_FOG_DENSITY, Float.NaN);
            assertEquals(0.25f, GLSMFog.getFogState().getDensity(), 1e-6f,
                    "NaN density must not be stored");
            GLSMFog.glFogf(GL11.GL_FOG_DENSITY, Float.POSITIVE_INFINITY);
            assertEquals(0.25f, GLSMFog.getFogState().getDensity(), 1e-6f);
            GLSMFog.glFogi(GL11.GL_FOG_DENSITY, -2);
            assertEquals(0.25f, GLSMFog.getFogState().getDensity(), 1e-6f);
            GLSMFog.glFogi(GL11.GL_FOG_MODE, 0x1234);
            assertEquals(GL11.GL_LINEAR, GLSMFog.getFogState().getFogMode(),
                    "unknown fog mode is GL_INVALID_ENUM");
            GLSMFog.glFogf(GL11.GL_FOG_MODE, 0x1234);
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
        var fog = GLSMFog.getFogState();
        float density = fog.getDensity(), start = fog.getStart(), end = fog.getEnd();
        int mode = fog.getFogMode();
        try {
            splash.setBoolean(null, true);
            body.run();
        } finally {
            // Refused fog calls record a GL error; drain it so it cannot leak.
            DirectGlExecutor.EXECUTOR.getError();
            fog.setDensity(density);
            fog.setStart(start);
            fog.setEnd(end);
            fog.setFogMode(mode);
            splash.setBoolean(null, previousSplash);
        }
    }
}
