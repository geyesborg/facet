package org.soutalab.facet.glcompat;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL13;
import org.soutalab.facet.glcompat.ffp.ShaderManager;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * {@code glTexCoord*} writes the current coordinate of the client active texture unit
 * ({@code glClientActiveTexture}), as {@code glMultiTexCoord*} does for its explicit target.
 * Before this pin, {@link GLSMCurrentAttribs#glTexCoord2f} ignored the client unit and always
 * wrote unit 0, so a mod that selected unit 1 and set its lightmap coordinate through the
 * plain spelling corrupted its primary UV and never moved the lightmap pair.
 */
class TexCoordClientActiveUnitContractTest {

    @AfterEach
    void restoreClientUnit() {
        GLSMTextures.glClientActiveTexture(GL13.GL_TEXTURE0);
    }

    @Test
    void unitOneSpellingLandsInTheLightmapPairNotThePrimaryPair() {
        final GLContextState ctx = GLStateManager.ctx();
        final float primaryS = ShaderManager.getCurrentTexCoord(0).x;
        final float primaryT = ShaderManager.getCurrentTexCoord(0).y;
        ctx.lastBrightnessX = -1.0f;
        ctx.lastBrightnessY = -2.0f;

        GLSMTextures.glClientActiveTexture(GL13.GL_TEXTURE1);
        GLSMCurrentAttribs.glTexCoord2f(123.0f, 234.0f);

        assertEquals(123.0f, ctx.lastBrightnessX, "unit 1 glTexCoord2f must write the lightmap x");
        assertEquals(234.0f, ctx.lastBrightnessY, "unit 1 glTexCoord2f must write the lightmap y");
        assertEquals(primaryS, ShaderManager.getCurrentTexCoord(0).x,
                "unit 1 glTexCoord2f must not touch the primary s");
        assertEquals(primaryT, ShaderManager.getCurrentTexCoord(0).y,
                "unit 1 glTexCoord2f must not touch the primary t");
    }

    @Test
    void unitZeroSpellingKeepsThePrimaryPair() {
        GLSMTextures.glClientActiveTexture(GL13.GL_TEXTURE0);
        GLSMCurrentAttribs.glTexCoord2f(0.25f, 0.75f);

        assertEquals(0.25f, ShaderManager.getCurrentTexCoord(0).x);
        assertEquals(0.75f, ShaderManager.getCurrentTexCoord(0).y);
    }

    @Test
    void unitTwoSpellingLandsInThatUnitsPair() {
        GLSMTextures.glClientActiveTexture(GL13.GL_TEXTURE2);
        GLSMCurrentAttribs.glTexCoord2f(0.5f, 0.125f);

        assertEquals(0.5f, ShaderManager.getCurrentTexCoord(2).x);
        assertEquals(0.125f, ShaderManager.getCurrentTexCoord(2).y);
    }
}
