package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.FloatBuffer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;

/**
 * A refused {@code glFeedbackBuffer} type or {@code glRenderMode} mode
 * records {@code GL_INVALID_ENUM}. Both guards already refused the call and
 * left the installed buffer, its size and mask, the current mode and the
 * collected feedback count standing, but neither recorded the error, so
 * {@code glGetError} answered {@code GL_NO_ERROR} for a call GL defines as
 * an error. The feedback-buffer guard also sat behind the feedback-mode
 * check, so an undefined type inside feedback mode was refused silently;
 * the enum is validated first now. Neither call is a display-list command
 * here (a valid call executes at once), so a refusal inside
 * {@code GL_COMPILE} errors at once and replay records nothing. The defined
 * types and modes still land with no error.
 */
final class FeedbackRefusalErrorContractTest {

    private static final int GL_COMPILE = 0x1300;
    private static final int GL_COMPILE_AND_EXECUTE = 0x1301;
    // Id no other test in this module compiles, so the shared static cache cannot collide.
    private static final int LIST_ID = 780253;

    private final boolean savedBypassCache = GLStateManager.BYPASS_CACHE;

    @AfterEach
    void cleanup() {
        DisplayListManager.glDeleteLists(LIST_ID, 1);
        DisplayListManager.abortIfLeaked();
        FeedbackManager.glRenderMode(GL11.GL_RENDER);
        GLStateManager.BYPASS_CACHE = savedBypassCache;
        DirectGlExecutor.EXECUTOR.getError();
    }

    private void assertRefused(String spelling) {
        assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                spelling + " records GL_INVALID_ENUM");
    }

    @Test
    void undefinedTypesAndModesRecordInvalidEnumInBothCacheModes() {
        for (boolean bypass : new boolean[] {false, true}) {
            GLStateManager.BYPASS_CACHE = bypass;
            FeedbackManager.glRenderMode(GL11.GL_RENDER);
            FloatBuffer installed = FloatBuffer.allocate(16);
            FeedbackManager.glFeedbackBuffer(GL11.GL_3D, installed);
            DirectGlExecutor.EXECUTOR.getError();

            FloatBuffer refused = FloatBuffer.allocate(1);
            refused.put(0, -99.0f);
            for (int bad : new int[] {0, GL11.GL_2D - 1, GL11.GL_4D_COLOR_TEXTURE + 1,
                    GL11.GL_FRONT, -1}) {
                FeedbackManager.glFeedbackBuffer(bad, refused);
                assertRefused("glFeedbackBuffer type " + bad
                        + " (BYPASS_CACHE=" + bypass + ")");
            }
            // The enum guard runs before the buffer is touched.
            FeedbackManager.glFeedbackBuffer(0, null);
            assertRefused("glFeedbackBuffer undefined type with no buffer");

            assertEquals(0, FeedbackManager.glRenderMode(GL11.GL_FEEDBACK));
            FeedbackManager.glPassThrough(7.0f);
            // Inside feedback mode the undefined type still records its error
            // instead of hitting the mode check first.
            FeedbackManager.glFeedbackBuffer(0, refused);
            assertRefused("glFeedbackBuffer undefined type inside feedback mode");
            for (int bad : new int[] {0, GL11.GL_RENDER - 1, GL11.GL_SELECT + 1,
                    GL11.GL_FRONT, -1}) {
                assertEquals(0, FeedbackManager.glRenderMode(bad),
                        "an undefined render mode is refused");
                assertRefused("glRenderMode mode " + bad
                        + " (BYPASS_CACHE=" + bypass + ")");
                assertEquals(GL11.GL_FEEDBACK, FeedbackManager.getRenderMode(),
                        "an undefined render mode must not replace the current one");
            }

            assertEquals(2, FeedbackManager.glRenderMode(GL11.GL_RENDER),
                    "the feedback collected before the refused calls is still reported");
            assertEquals((float) GL11.GL_PASS_THROUGH_TOKEN, installed.get(0),
                    "feedback still lands in the installed buffer");
            assertEquals(7.0f, installed.get(1));
            assertEquals(-99.0f, refused.get(0),
                    "the refused buffer is never written");
            assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                    "the recorded error is read-and-clear");
        }
    }

    @Test
    void definedTypesAndModesStillLandWithNoError() {
        DirectGlExecutor.EXECUTOR.getError();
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
        FeedbackManager.glRenderMode(GL11.GL_SELECT);
        assertEquals(GL11.GL_SELECT, FeedbackManager.getRenderMode(),
                "the defined render modes still land");
        FeedbackManager.glRenderMode(GL11.GL_RENDER);
        assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                "defined types and modes record no error");
    }

    @Test
    void refusalInsideDisplayListCompileErrorsAtOnce() {
        FeedbackManager.glRenderMode(GL11.GL_RENDER);
        DirectGlExecutor.EXECUTOR.getError();

        DisplayListManager.glNewList(LIST_ID, GL_COMPILE);
        FeedbackManager.glFeedbackBuffer(0, FloatBuffer.allocate(4));
        assertRefused("glFeedbackBuffer undefined type inside GL_COMPILE");
        assertEquals(0, FeedbackManager.glRenderMode(0));
        assertRefused("glRenderMode undefined mode inside GL_COMPILE");
        DisplayListManager.glEndList();
        DisplayListManager.glCallList(LIST_ID);
        assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                "neither call is compiled, so replay records nothing");
        assertEquals(GL11.GL_RENDER, FeedbackManager.getRenderMode(),
                "a refused mode inside a list must not replace the current one");

        DisplayListManager.glNewList(LIST_ID, GL_COMPILE_AND_EXECUTE);
        FeedbackManager.glRenderMode(-1);
        assertRefused("glRenderMode undefined mode inside GL_COMPILE_AND_EXECUTE");
        DisplayListManager.glEndList();
        DisplayListManager.glCallList(LIST_ID);
        assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                "replaying the list does not record the refusal again");
    }
}
