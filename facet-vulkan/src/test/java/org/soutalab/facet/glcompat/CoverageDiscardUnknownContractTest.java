package org.soutalab.facet.glcompat;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

/**
 * #1822: CoverageDiscard.mode() classifies from the cached blend factors. After an
 * indexed blend-func/equation write the cache no longer describes every buffer
 * (buffer 0 included), so it must return OFF instead of discarding fragments based
 * on stale factors; known-uniform state keeps its existing classification.
 */
class CoverageDiscardUnknownContractTest {

    private boolean blendWasEnabled;
    private int srcRgb;
    private int dstRgb;
    private int srcAlpha;
    private int dstAlpha;

    @BeforeEach
    void captureState() {
        blendWasEnabled = GLSMBlend.getBlendMode().isEnabled();
        srcRgb = GLSMBlend.getBlendState().getSrcRgb();
        dstRgb = GLSMBlend.getBlendState().getDstRgb();
        srcAlpha = GLSMBlend.getBlendState().getSrcAlpha();
        dstAlpha = GLSMBlend.getBlendState().getDstAlpha();
        GLSMBlend.getBlendState().clearFuncUnknownState();
        GLSMBlend.getBlendState().clearEquationUnknownState();
        GLSMBlend.getBlendMode().enable();
    }

    @AfterEach
    void restoreState() {
        GLSMBlend.getBlendState().clearFuncUnknownState();
        GLSMBlend.getBlendState().clearEquationUnknownState();
        GLSMBlend.getBlendState().setAll(srcRgb, dstRgb, srcAlpha, dstAlpha);
        if (blendWasEnabled) {
            GLSMBlend.getBlendMode().enable();
        } else {
            GLSMBlend.getBlendMode().disable();
        }
    }

    @Test
    void funcUnknownReturnsOff() {
        GLSMBlend.getBlendState().setAll(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA,
                GL11.GL_ONE, GL11.GL_ZERO);
        assertNotEquals(CoverageDiscard.OFF, CoverageDiscard.mode());
        GLSMBlend.getBlendState().setFuncUnknownState(0);
        assertEquals(CoverageDiscard.OFF, CoverageDiscard.mode(),
                "stale cached factors must not classify the coverage discard");
    }

    @Test
    void equationUnknownReturnsOff() {
        GLSMBlend.getBlendState().setAll(GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ONE);
        assertNotEquals(CoverageDiscard.OFF, CoverageDiscard.mode());
        GLSMBlend.getBlendState().setEquationUnknownState(0);
        assertEquals(CoverageDiscard.OFF, CoverageDiscard.mode(),
                "an unknown blend equation must not classify the coverage discard");
    }

    @Test
    void knownStateStillClassifies() {
        GLSMBlend.getBlendState().setAll(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA,
                GL11.GL_ONE, GL11.GL_ZERO);
        int alphaMode = CoverageDiscard.mode();
        GLSMBlend.getBlendState().setAll(GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ONE);
        int rgbMode = CoverageDiscard.mode();
        assertNotEquals(CoverageDiscard.OFF, alphaMode);
        assertNotEquals(CoverageDiscard.OFF, rgbMode);
        assertNotEquals(alphaMode, rgbMode);
        GLSMBlend.getBlendMode().disable();
        assertEquals(CoverageDiscard.OFF, CoverageDiscard.mode());
    }
}
