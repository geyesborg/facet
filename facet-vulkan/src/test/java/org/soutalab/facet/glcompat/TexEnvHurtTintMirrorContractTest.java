package org.soutalab.facet.glcompat;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.soutalab.facet.vulkan.NativeTextureEnvironment;

import java.nio.FloatBuffer;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Vanilla hurt tint reaches model replay (#3655).
 *
 * <p>{@code setBrightness} writes the combine texEnv through GlStateManager, which the
 * transformer routes into this stub's per-unit {@code TexEnvState}. Model replay instead
 * reads {@link NativeTextureEnvironment#combinedColor()}; the deobfuscated texEnv mixin
 * hooks that were meant to bridge the two stores never fire in production (empty refmap),
 * so the hurt colour never arrived and mobs showed no red tint. The stub seats now mirror
 * their writes into {@code NativeTextureEnvironment} on the stub's active unit.
 *
 * <p>State is the shared primary context's unit 1 (the lightmap unit vanilla uses), so it
 * is snapshotted before each test and restored afterwards through the same stub seats.
 */
class TexEnvHurtTintMirrorContractTest {

    private static final int ENV = GL11.GL_TEXTURE_ENV;
    private static final int UNIT = 1;

    private int savedUnit;
    private int savedTableUnit;
    private int savedMode;
    private int savedCombineRgb;
    private final float[] savedColour = new float[4];

    @BeforeEach
    void snapshot() {
        savedUnit = GLStateManager.ctx().activeTextureUnit.getValue();
        // Single-table mode derives the texenv unit from RenderStateTable,
        // so selecting unit 1 means moving the table as well as the
        // GLSM context; the context alone is the stale store.
        savedTableUnit = org.soutalab.facet.vulkan.lane2.RenderStateTable.current()
                .activeTextureUnit();
        org.soutalab.facet.vulkan.lane2.RenderStateTable.current().setActiveTextureUnit(UNIT);
        GLStateManager.ctx().activeTextureUnit.setValue(UNIT);
        savedMode = GLSMTexEnvGen.glGetTexEnvi(ENV, GL11.GL_TEXTURE_ENV_MODE);
        savedCombineRgb = GLSMTexEnvGen.glGetTexEnvi(ENV, GL13.GL_COMBINE_RGB);
        FloatBuffer colour = FloatBuffer.allocate(4);
        GLSMTexEnvGen.glGetTexEnv(ENV, GL11.GL_TEXTURE_ENV_COLOR, colour);
        for (int i = 0; i < 4; i++) savedColour[i] = colour.get(i);
    }

    @AfterEach
    void restore() {
        GLSMTexEnvGen.glTexEnvi(ENV, GL11.GL_TEXTURE_ENV_MODE, savedMode);
        GLSMTexEnvGen.glTexEnvi(ENV, GL13.GL_COMBINE_RGB, savedCombineRgb);
        GLSMTexEnvGen.glTexEnv(ENV, GL11.GL_TEXTURE_ENV_COLOR, FloatBuffer.wrap(savedColour));
        GLStateManager.ctx().activeTextureUnit.setValue(savedUnit);
        org.soutalab.facet.vulkan.lane2.RenderStateTable.current()
                .setActiveTextureUnit(savedTableUnit);
    }

    @Test
    void setBrightnessSequenceReachesCombinedColorAndUnsetClearsIt() {
        NativeTextureEnvironment env = NativeTextureEnvironment.current();

        // Unset first, so a stale combine from another test cannot mask the result.
        GLSMTexEnvGen.glTexEnvi(ENV, GL11.GL_TEXTURE_ENV_MODE, GL11.GL_MODULATE);
        GLSMTexEnvGen.glTexEnvi(ENV, GL13.GL_COMBINE_RGB, GL11.GL_MODULATE);
        assertNull(env.combinedColor(), "no combine set, no tint");

        // The vanilla setBrightness hurt sequence, through the stub seats.
        GLSMTexEnvGen.glTexEnvi(ENV, GL11.GL_TEXTURE_ENV_MODE, GL13.GL_COMBINE);
        GLSMTexEnvGen.glTexEnvi(ENV, GL13.GL_COMBINE_RGB, GL13.GL_INTERPOLATE);
        GLSMTexEnvGen.glTexEnv(ENV, GL11.GL_TEXTURE_ENV_COLOR,
                FloatBuffer.wrap(new float[]{1.0f, 0.0f, 0.0f, 0.3f}));

        assertArrayEquals(new float[]{1.0f, 0.0f, 0.0f, 0.3f}, env.combinedColor(),
                "model replay must see the hurt combine colour");
        assertEquals(GL13.GL_COMBINE, env.unitParameter(UNIT, NativeTextureEnvironment.MODE),
                "the mirror writes the stub's active unit, not the bindings unit");
        // The immediate path's stub state is unchanged by the mirror.
        assertEquals(GL13.GL_COMBINE, GLSMTexEnvGen.glGetTexEnvi(ENV, GL11.GL_TEXTURE_ENV_MODE));
        assertEquals(GL13.GL_INTERPOLATE, GLSMTexEnvGen.glGetTexEnvi(ENV, GL13.GL_COMBINE_RGB));

        // Unset: back to modulate, tint gone.
        GLSMTexEnvGen.glTexEnvi(ENV, GL11.GL_TEXTURE_ENV_MODE, GL11.GL_MODULATE);
        GLSMTexEnvGen.glTexEnvi(ENV, GL13.GL_COMBINE_RGB, GL11.GL_MODULATE);
        assertNull(env.combinedColor(), "unset clears the tint");
    }
}
