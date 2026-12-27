package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;

/**
 * GL clamps the clear depth, the alpha reference and both depth-range ends
 * to [0, 1] before recording them. The GLSM setters recorded the raw value
 * (only the FramebufferClearState ledger clamped the clear depth), so
 * {@code GL_DEPTH_CLEAR_VALUE} / {@code GL_ALPHA_TEST_REF} /
 * {@code GL_DEPTH_RANGE} answered a value no clear or test ever used, and
 * NaN poisoned the recorded state outright.
 */
final class GLSMDepthAlphaClampContractTest {

    @Test
    void outOfRangeScalarsClampAndNaNLeavesTheRecordedStateStanding() {
        try {
            GLSMDepthStencilAlpha.glClearDepth(0.25);
            GLSMDepthStencilAlpha.glClearDepth(Double.NaN);
            assertEquals(0.25, GLSMQueries.glGetDouble(GL11.GL_DEPTH_CLEAR_VALUE),
                    "a NaN clear depth must not replace the recorded one");
            GLSMDepthStencilAlpha.glClearDepth(-2.0);
            assertEquals(0.0, GLSMQueries.glGetDouble(GL11.GL_DEPTH_CLEAR_VALUE),
                    "a clear depth below 0 clamps to 0, as the clear ledger already did");
            GLSMDepthStencilAlpha.glClearDepth(3.0);
            assertEquals(1.0, GLSMQueries.glGetDouble(GL11.GL_DEPTH_CLEAR_VALUE),
                    "a clear depth above 1 clamps to 1, as the clear ledger already did");
            GLSMDepthStencilAlpha.glClearDepth(Double.POSITIVE_INFINITY);
            assertEquals(1.0, GLSMQueries.glGetDouble(GL11.GL_DEPTH_CLEAR_VALUE));

            GLSMDepthStencilAlpha.glAlphaFunc(GL11.GL_GREATER, 0.25f);
            GLSMDepthStencilAlpha.glAlphaFunc(GL11.GL_LESS, Float.NaN);
            assertEquals(GL11.GL_GREATER, GLSMQueries.glGetInteger(GL11.GL_ALPHA_TEST_FUNC),
                    "a NaN alpha reference must not move the recorded function either");
            assertEquals(0.25f, GLSMQueries.glGetFloat(GL11.GL_ALPHA_TEST_REF),
                    "a NaN alpha reference must not replace the recorded one");
            GLSMDepthStencilAlpha.glAlphaFunc(GL11.GL_GREATER, 2.5f);
            assertEquals(1.0f, GLSMQueries.glGetFloat(GL11.GL_ALPHA_TEST_REF),
                    "an alpha reference above 1 clamps to 1");
            GLSMDepthStencilAlpha.glAlphaFunc(GL11.GL_GREATER, -0.5f);
            assertEquals(0.0f, GLSMQueries.glGetFloat(GL11.GL_ALPHA_TEST_REF),
                    "an alpha reference below 0 clamps to 0");

            double[] range = new double[2];
            GLSMDepthStencilAlpha.glDepthRange(0.2, 0.8);
            GLSMDepthStencilAlpha.glDepthRange(Double.NaN, 0.5);
            GLSMQueries.glGetDouble(GL11.GL_DEPTH_RANGE, range);
            assertEquals(0.2, range[0], "a NaN near end must not move the recorded range");
            assertEquals(0.8, range[1], "a NaN near end must not move the far end either");
            GLSMDepthStencilAlpha.glDepthRange(0.5, Double.NaN);
            GLSMQueries.glGetDouble(GL11.GL_DEPTH_RANGE, range);
            assertEquals(0.2, range[0], "a NaN far end must not move the near end either");
            assertEquals(0.8, range[1], "a NaN far end must not move the recorded range");
            GLSMDepthStencilAlpha.glDepthRange(-1.0, 2.0);
            GLSMQueries.glGetDouble(GL11.GL_DEPTH_RANGE, range);
            assertEquals(0.0, range[0], "a near end below 0 clamps to 0");
            assertEquals(1.0, range[1], "a far end above 1 clamps to 1");
        } finally {
            GLSMDepthStencilAlpha.glClearDepth(1.0);
            GLSMDepthStencilAlpha.glAlphaFunc(GL11.GL_ALWAYS, 0.0f);
            GLSMDepthStencilAlpha.glDepthRange(0.0, 1.0);
        }
    }
}
