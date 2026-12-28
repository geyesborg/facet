package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.FloatBuffer;
import java.nio.IntBuffer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;

/**
 * Remaining GLSM query-answer contracts: the float spellings of
 * {@code GL_DEPTH_WRITEMASK} and {@code GL_STENCIL_CLEAR_VALUE} answer the same
 * tracked records as their integer/boolean forms, {@code GL_ALPHA_TEST_REF}
 * reports fixed-point in its integer spellings, and {@code GL_READ_BUFFER}
 * answers the read target's current selection with the default framebuffer's
 * {@code GL_BACK} fallback.
 */
final class GLSMQueryAnswerCompletenessContractTest {

    private static final int GL_FRONT = 0x0404;
    private static final int GL_BACK = 0x0405;
    private static final int GL_COLOR_ATTACHMENT0 = 0x8CE0;
    private static final int GL_DEPTH_WRITEMASK = 0x0B72;
    private static final int GL_STENCIL_CLEAR_VALUE = 0x0B91;
    private static final int GL_ALPHA_TEST_REF = 0x0BC2;
    private static final int GL_ALPHA_TEST_FUNC = 0x0BC1;
    private static final int GL_READ_BUFFER = 0x0C02;

    private Thread savedHolder;
    private boolean savedBypass;

    @BeforeEach
    void saveContext() {
        savedHolder = GLStateManager.getDrawableGLHolder();
        savedBypass = GLStateManager.BYPASS_CACHE;
        GLStateManager.setDrawableGLHolder(Thread.currentThread());
        GLStateManager.BYPASS_CACHE = false;
        DirectGlExecutor.EXECUTOR.getError();
    }

    @AfterEach
    void restoreContext() {
        GLStateManager.BYPASS_CACHE = savedBypass;
        GLStateManager.setDrawableGLHolder(savedHolder);
        DirectGlExecutor.EXECUTOR.getError();
    }

    @Test
    void depthMaskAndStencilClearFloatQueriesMatchTheirStateRecords() {
        boolean savedMask = GLSMQueries.glGetBoolean(GL_DEPTH_WRITEMASK);
        int savedStencil = GLSMQueries.glGetInteger(GL_STENCIL_CLEAR_VALUE);
        try {
            for (boolean bypass : new boolean[] {false, true}) {
                GLStateManager.BYPASS_CACHE = bypass;
                GLSMDepthStencilAlpha.glDepthMask(false);
                assertEquals(0.0f, GLSMQueries.glGetFloat(GL_DEPTH_WRITEMASK),
                        "disabled depth writes answer 0.0 through the float query (bypass=" + bypass + ")");
                GLSMDepthStencilAlpha.glDepthMask(true);
                assertEquals(1.0f, GLSMQueries.glGetFloat(GL_DEPTH_WRITEMASK),
                        "enabled depth writes answer 1.0 through the float query (bypass=" + bypass + ")");
                float[] maskArray = {-1.0f};
                GLSMQueries.glGetFloat(GL_DEPTH_WRITEMASK, maskArray);
                assertEquals(1.0f, maskArray[0], "the array float spelling agrees");
                assertEquals(1.0, GLSMQueries.glGetDouble(GL_DEPTH_WRITEMASK),
                        "the double spelling agrees");

                GLSMDepthStencilAlpha.glClearStencil(7);
                assertEquals(7.0f, GLSMQueries.glGetFloat(GL_STENCIL_CLEAR_VALUE),
                        "the stencil clear float query answers the recorded value (bypass=" + bypass + ")");
                FloatBuffer clearBuffer = BufferUtils.createFloatBuffer(1);
                GLSMQueries.glGetFloat(GL_STENCIL_CLEAR_VALUE, clearBuffer);
                assertEquals(7.0f, clearBuffer.get(0), "the buffer float spelling agrees");
                assertEquals(7.0, GLSMQueries.glGetDouble(GL_STENCIL_CLEAR_VALUE),
                        "the double spelling agrees");
            }
        } finally {
            GLSMDepthStencilAlpha.glDepthMask(savedMask);
            GLSMDepthStencilAlpha.glClearStencil(savedStencil);
        }
    }

    @Test
    void integerAlphaTestReferenceUsesFixedPointScale() {
        int savedFunc = GLSMQueries.glGetInteger(GL_ALPHA_TEST_FUNC);
        float savedRef = GLSMQueries.glGetFloat(GL_ALPHA_TEST_REF);
        try {
            float[] references = {0.25f, 0.75f};
            for (int i = 0; i < references.length; i++) {
                GLStateManager.BYPASS_CACHE = i == 1;
                GLSMDepthStencilAlpha.glAlphaFunc(i == 0 ? GL11.GL_GREATER : GL11.GL_LEQUAL, references[i]);
                int expected = (int) (references[i] * (double) Integer.MAX_VALUE);
                assertEquals(expected, GLSMQueries.glGetInteger(GL_ALPHA_TEST_REF),
                        "the scalar integer query reports fixed-point");
                IntBuffer buffer = BufferUtils.createIntBuffer(1);
                GLSMQueries.glGetInteger(GL_ALPHA_TEST_REF, buffer);
                assertEquals(expected, buffer.get(0), "the buffer integer spelling agrees");
                int[] array = {-1};
                GLSMQueries.glGetInteger(GL_ALPHA_TEST_REF, array);
                assertEquals(expected, array[0], "the array integer spelling agrees");
                assertEquals(references[i], GLSMQueries.glGetFloat(GL_ALPHA_TEST_REF),
                        "the float query still reports the unquantized reference");
            }
        } finally {
            GLSMDepthStencilAlpha.glAlphaFunc(savedFunc, savedRef);
        }
    }

    @Test
    void readBufferQueryAnswersCurrentSelectionAndDefaultFallback() {
        int savedReadFbo = GLSMFramebuffer.getReadFramebuffer();
        int savedBoundMode = GLSMQueries.glGetInteger(GL_READ_BUFFER);
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, 0);
        int savedDefaultMode = GLSMQueries.glGetInteger(GL_READ_BUFFER);
        int framebuffer = 0;
        try {
            GLSMFramebuffer.glReadBuffer(GL_BACK);
            assertEquals(GL_BACK, GLSMQueries.glGetInteger(GL_READ_BUFFER),
                    "the default framebuffer answers its selected GL_BACK read buffer");
            GLSMFramebuffer.glReadBuffer(GL_FRONT);
            assertEquals(GL_FRONT, GLSMQueries.glGetInteger(GL_READ_BUFFER),
                    "the integer query answers the selected default-framebuffer read buffer");
            int[] array = {-1};
            GLSMQueries.glGetInteger(GL_READ_BUFFER, array);
            assertEquals(GL_FRONT, array[0], "the array integer spelling agrees");
            IntBuffer buffer = BufferUtils.createIntBuffer(1);
            GLSMQueries.glGetInteger(GL_READ_BUFFER, buffer);
            assertEquals(GL_FRONT, buffer.get(0), "the buffer integer spelling agrees");

            framebuffer = GLSMFramebuffer.glGenFramebuffers();
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, framebuffer);
            assertEquals(GL_COLOR_ATTACHMENT0, GLSMQueries.glGetInteger(GL_READ_BUFFER),
                    "a newly bound framebuffer starts at GL_COLOR_ATTACHMENT0");
            int attachment2 = GL_COLOR_ATTACHMENT0 + 2;
            GLSMFramebuffer.glReadBuffer(attachment2);
            assertEquals(attachment2, GLSMQueries.glGetInteger(GL_READ_BUFFER),
                    "the framebuffer's selected attachment answers");

            GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, 0);
            assertEquals(GL_FRONT, GLSMQueries.glGetInteger(GL_READ_BUFFER),
                    "the default framebuffer keeps its own read selection");
        } finally {
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, 0);
            GLSMFramebuffer.glReadBuffer(savedDefaultMode);
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, savedReadFbo);
            if (savedReadFbo != 0) {
                GLSMFramebuffer.glReadBuffer(savedBoundMode);
            }
            if (framebuffer != 0) {
                GLSMFramebuffer.glDeleteFramebuffers(framebuffer);
            }
            DirectGlExecutor.EXECUTOR.getError();
        }
    }
}
