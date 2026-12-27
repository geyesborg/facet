package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.FloatBuffer;

import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;

/**
 * {@code glRenderMode} accepts only {@code GL_RENDER}, {@code GL_SELECT} and
 * {@code GL_FEEDBACK}; any other mode is {@code GL_INVALID_ENUM} and leaves
 * the current mode unchanged. The setter recorded whatever it was handed, so
 * the {@code GL_RENDER_MODE} query answered a refused mode back and a refused
 * call inside feedback mode reset the collected feedback count.
 */
final class FeedbackManagerRenderModeContractTest {

    @Test
    void undefinedRenderModesAreRefusedAndFeedbackCountSurvives() {
        try {
            FeedbackManager.glRenderMode(GL11.GL_RENDER);
            FeedbackManager.glFeedbackBuffer(GL11.GL_2D, FloatBuffer.allocate(16));
            assertEquals(0, FeedbackManager.glRenderMode(GL11.GL_FEEDBACK));
            assertEquals(GL11.GL_FEEDBACK, FeedbackManager.getRenderMode());

            FeedbackManager.glPassThrough(1.0f);
            for (int bad : new int[] {0, GL11.GL_RENDER - 1, GL11.GL_SELECT + 1, GL11.GL_FRONT, -1}) {
                assertEquals(0, FeedbackManager.glRenderMode(bad),
                        "an undefined render mode is refused");
                assertEquals(GL11.GL_FEEDBACK, FeedbackManager.getRenderMode(),
                        "an undefined render mode must not replace the current one");
            }

            assertEquals(2, FeedbackManager.glRenderMode(GL11.GL_RENDER),
                    "the feedback collected before the refused calls is still reported");
            assertEquals(GL11.GL_RENDER, FeedbackManager.getRenderMode());

            assertEquals(0, FeedbackManager.glRenderMode(-1));
            assertEquals(GL11.GL_RENDER, FeedbackManager.getRenderMode(),
                    "an undefined render mode must not replace GL_RENDER either");

            FeedbackManager.glRenderMode(GL11.GL_SELECT);
            assertEquals(GL11.GL_SELECT, FeedbackManager.getRenderMode(),
                    "the defined render modes still land");
        } finally {
            FeedbackManager.glRenderMode(GL11.GL_RENDER);
        }
    }
}
