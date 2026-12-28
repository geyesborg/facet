package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.FloatBuffer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;

/**
 * {@code glFeedbackBuffer} accepts only {@code GL_2D}, {@code GL_3D},
 * {@code GL_3D_COLOR}, {@code GL_3D_COLOR_TEXTURE} and
 * {@code GL_4D_COLOR_TEXTURE}; any other type is {@code GL_INVALID_ENUM}
 * and leaves the installed buffer, its size and the vertex mask unchanged.
 * The setter recorded whatever it was handed, with an undefined type
 * falling through to the {@code GL_2D} mask, so feedback silently landed
 * in the refused buffer instead of the installed one.
 */
final class FeedbackManagerFeedbackBufferTypeContractTest {

    @AfterEach
    void drainRecordedRefusalErrors() {
        // Refused types record GL_INVALID_ENUM on the shared executor;
        // drain it so no pending error leaks into a later test class.
        DirectGlExecutor.EXECUTOR.getError();
    }

    @Test
    void undefinedFeedbackTypesAreRefusedAndInstalledBufferSurvives() {
        try {
            FeedbackManager.glRenderMode(GL11.GL_RENDER);
            FloatBuffer installed = FloatBuffer.allocate(16);
            FeedbackManager.glFeedbackBuffer(GL11.GL_3D, installed);

            FloatBuffer refused = FloatBuffer.allocate(1);
            refused.put(0, -99.0f);
            for (int bad : new int[] {0, GL11.GL_2D - 1, GL11.GL_4D_COLOR_TEXTURE + 1,
                    GL11.GL_FRONT, -1}) {
                FeedbackManager.glFeedbackBuffer(bad, refused);
            }

            assertEquals(0, FeedbackManager.glRenderMode(GL11.GL_FEEDBACK));
            FeedbackManager.glPassThrough(7.0f);
            assertEquals(2, FeedbackManager.glRenderMode(GL11.GL_RENDER),
                    "the installed buffer's size survives the refused calls");
            assertEquals((float) GL11.GL_PASS_THROUGH_TOKEN, installed.get(0),
                    "feedback still lands in the installed buffer");
            assertEquals(7.0f, installed.get(1));
            assertEquals(-99.0f, refused.get(0),
                    "the refused buffer is never written");
        } finally {
            FeedbackManager.glRenderMode(GL11.GL_RENDER);
        }
    }

    @Test
    void definedFeedbackTypesStillLand() {
        try {
            for (int type : new int[] {GL11.GL_2D, GL11.GL_3D, GL11.GL_3D_COLOR,
                    GL11.GL_3D_COLOR_TEXTURE, GL11.GL_4D_COLOR_TEXTURE}) {
                FeedbackManager.glRenderMode(GL11.GL_RENDER);
                FloatBuffer buffer = FloatBuffer.allocate(16);
                FeedbackManager.glFeedbackBuffer(type, buffer);
                assertEquals(0, FeedbackManager.glRenderMode(GL11.GL_FEEDBACK));
                FeedbackManager.glPassThrough(3.0f);
                assertEquals(2, FeedbackManager.glRenderMode(GL11.GL_RENDER),
                        "defined feedback type " + type + " still lands");
                assertEquals(3.0f, buffer.get(1));
            }
        } finally {
            FeedbackManager.glRenderMode(GL11.GL_RENDER);
        }
    }
}
