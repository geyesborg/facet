package org.soutalab.facet.glcompat;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

/**
 * #1822: CoverageDiscard.mode() must classify known blend state by the source term
 * that actually contributes. ONE/ZERO (replace) is not an alpha discard, ZERO/ONE
 * never contributes, and a non-FUNC_ADD equation (MIN/MAX ignore the factors) has
 * no safe coverage reading. The common shapes keep their existing modes.
 */
class CoverageDiscardKnownStateContractTest {

    private boolean blendWasEnabled;
    private int srcRgb;
    private int dstRgb;
    private int srcAlpha;
    private int dstAlpha;
    private int equationRgb;
    private int equationAlpha;

    @BeforeEach
    void captureState() {
        blendWasEnabled = GLSMBlend.getBlendMode().isEnabled();
        srcRgb = GLSMBlend.getBlendState().getSrcRgb();
        dstRgb = GLSMBlend.getBlendState().getDstRgb();
        srcAlpha = GLSMBlend.getBlendState().getSrcAlpha();
        dstAlpha = GLSMBlend.getBlendState().getDstAlpha();
        equationRgb = GLSMBlend.getBlendState().getEquationRgb();
        equationAlpha = GLSMBlend.getBlendState().getEquationAlpha();
        GLSMBlend.getBlendState().clearFuncUnknownState();
        GLSMBlend.getBlendState().clearEquationUnknownState();
        GLSMBlend.getBlendState().setEquationRgb(GL14.GL_FUNC_ADD);
        GLSMBlend.getBlendState().setEquationAlpha(GL14.GL_FUNC_ADD);
        GLSMBlend.getBlendMode().enable();
    }

    @AfterEach
    void restoreState() {
        GLSMBlend.getBlendState().clearFuncUnknownState();
        GLSMBlend.getBlendState().clearEquationUnknownState();
        GLSMBlend.getBlendState().setAll(srcRgb, dstRgb, srcAlpha, dstAlpha);
        GLSMBlend.getBlendState().setEquationRgb(equationRgb);
        GLSMBlend.getBlendState().setEquationAlpha(equationAlpha);
        if (blendWasEnabled) {
            GLSMBlend.getBlendMode().enable();
        } else {
            GLSMBlend.getBlendMode().disable();
        }
    }

    private int modeFor(int src, int dst) {
        GLSMBlend.getBlendState().setAll(src, dst, GL11.GL_ONE, GL11.GL_ZERO);
        return CoverageDiscard.mode();
    }

    @Test
    void replaceIsRgbNotAlpha() {
        int alphaMode = modeFor(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
        int rgbMode = modeFor(GL11.GL_ONE, GL11.GL_ONE);
        assertEquals(rgbMode, modeFor(GL11.GL_ONE, GL11.GL_ZERO),
                "ONE/ZERO replaces the destination regardless of alpha");
        assertNotEquals(alphaMode, modeFor(GL11.GL_ONE, GL11.GL_ZERO));
    }

    @Test
    void zeroOneAlwaysDiscards() {
        int alphaMode = modeFor(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
        int rgbMode = modeFor(GL11.GL_ONE, GL11.GL_ONE);
        int rgbAlphaMode = modeFor(GL11.GL_SRC_ALPHA, GL11.GL_ONE);
        int alwaysMode = modeFor(GL11.GL_ZERO, GL11.GL_ONE);
        assertNotEquals(CoverageDiscard.OFF, alwaysMode, "ZERO/ONE never contributes");
        assertNotEquals(alphaMode, alwaysMode);
        assertNotEquals(rgbMode, alwaysMode);
        assertNotEquals(rgbAlphaMode, alwaysMode);
    }

    @Test
    void nonAddEquationReturnsOff() {
        modeFor(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
        GLSMBlend.getBlendState().setEquationRgb(GL14.GL_MIN);
        assertEquals(CoverageDiscard.OFF, CoverageDiscard.mode(),
                "MIN ignores the blend factors");
        GLSMBlend.getBlendState().setEquationRgb(GL14.GL_MAX);
        assertEquals(CoverageDiscard.OFF, CoverageDiscard.mode(),
                "MAX ignores the blend factors");
    }

    @Test
    void srcNotVanishingWithAlphaReturnsOff() {
        assertEquals(CoverageDiscard.OFF, modeFor(GL11.GL_ONE, GL11.GL_ONE_MINUS_SRC_ALPHA),
                "a bright low-alpha fragment still contributes its full rgb");
    }

    @Test
    void commonShapesKeepModes() {
        int alphaMode = modeFor(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
        int rgbMode = modeFor(GL11.GL_ONE, GL11.GL_ONE);
        int rgbAlphaMode = modeFor(GL11.GL_SRC_ALPHA, GL11.GL_ONE);
        assertNotEquals(CoverageDiscard.OFF, alphaMode);
        assertNotEquals(CoverageDiscard.OFF, rgbMode);
        assertNotEquals(CoverageDiscard.OFF, rgbAlphaMode);
        assertNotEquals(alphaMode, rgbMode);
        assertNotEquals(alphaMode, rgbAlphaMode);
        assertNotEquals(rgbMode, rgbAlphaMode);
        assertEquals(rgbAlphaMode, modeFor(GL11.GL_SRC_ALPHA, GL11.GL_ZERO));
        GLSMBlend.getBlendMode().disable();
        assertEquals(CoverageDiscard.OFF, CoverageDiscard.mode());
    }
}
