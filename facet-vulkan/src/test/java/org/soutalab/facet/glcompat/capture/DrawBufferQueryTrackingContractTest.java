package org.soutalab.facet.glcompat.capture;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.reflect.Field;
import java.nio.IntBuffer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL30;
import org.soutalab.facet.glcompat.GLSMFramebuffer;
import org.soutalab.facet.glcompat.GLSMQueries;
import org.soutalab.facet.glcompat.GLStateManager;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;

/**
 * Contract for GL_DRAW_BUFFER (0x0C01) per-target tracking: the default framebuffer starts
 * at GL_BACK, an FBO starts at GL_COLOR_ATTACHMENT0, glDrawBuffer/glDrawBuffers and the
 * named framebuffer forms update the bound/named target, external framebuffer names are
 * tracked, deletion clears the record, and the GLSM, direct-GL and capture query entrances
 * all answer the current selection (the first buffer for a multi-buffer glDrawBuffers call).
 */
final class DrawBufferQueryTrackingContractTest {

    private static final int GL_DRAW_BUFFER = 0x0C01;
    private static final int GL_FRONT = 0x0404;
    private static final int GL_BACK = 0x0405;
    private static final int GL_NONE = 0;
    private static final int GL_COLOR_ATTACHMENT0 = 0x8CE0;
    private static final int GL_DRAW_FRAMEBUFFER = 0x8CA9;
    private static final int EXTERNAL_FRAMEBUFFER = 0x50001;

    private DirectGlCaptureEntry previousEntry;
    private DirectGlCaptureEntry stub;
    private Field installedField;
    private Thread savedHolder;
    private boolean savedBypass;
    private int savedDrawFramebuffer;
    private int savedBoundDrawBuffer;
    private int savedDefaultDrawBuffer;

    @BeforeEach
    void saveAndInstall() throws Exception {
        savedHolder = GLStateManager.getDrawableGLHolder();
        savedBypass = GLStateManager.BYPASS_CACHE;
        GLStateManager.setDrawableGLHolder(Thread.currentThread());
        GLStateManager.BYPASS_CACHE = false;
        savedDrawFramebuffer = GLSMFramebuffer.getDrawFramebuffer();
        savedBoundDrawBuffer = DirectGlExecutor.EXECUTOR.getInteger(GL_DRAW_BUFFER);
        GLSMFramebuffer.glBindFramebuffer(GL_DRAW_FRAMEBUFFER, 0);
        savedDefaultDrawBuffer = DirectGlExecutor.EXECUTOR.getInteger(GL_DRAW_BUFFER);
        DirectGlExecutor.EXECUTOR.getError();

        var ctor = DirectGlCaptureEntry.class.getDeclaredConstructor();
        ctor.setAccessible(true);
        installedField = DirectGlCaptureEntry.class.getDeclaredField("installed");
        installedField.setAccessible(true);
        previousEntry = (DirectGlCaptureEntry) installedField.get(null);
        stub = ctor.newInstance();
        installedField.set(null, stub);
    }

    @AfterEach
    void restore() throws Exception {
        try {
            GLSMFramebuffer.glBindFramebuffer(GL_DRAW_FRAMEBUFFER, 0);
            GLSMFramebuffer.glDrawBuffer(savedDefaultDrawBuffer);
            if (savedDrawFramebuffer != 0) {
                GLSMFramebuffer.glBindFramebuffer(GL_DRAW_FRAMEBUFFER, savedDrawFramebuffer);
                GLSMFramebuffer.glDrawBuffer(savedBoundDrawBuffer);
            }
            DirectGlExecutor.EXECUTOR.getError();
        } finally {
            installedField.set(null, previousEntry);
            GLStateManager.BYPASS_CACHE = savedBypass;
            GLStateManager.setDrawableGLHolder(savedHolder);
        }
    }

    @Test
    void freshExecutorDefaultsAndPerTargetSelections() throws Exception {
        var ctor = DirectGlExecutor.class.getDeclaredConstructor();
        ctor.setAccessible(true);
        DirectGlExecutor executor = ctor.newInstance();
        assertEquals(GL_BACK, executor.getInteger(GL_DRAW_BUFFER),
                "a fresh default framebuffer draws to GL_BACK");

        int framebuffer = executor.genFramebuffers();
        executor.bindFramebuffer(GL_DRAW_FRAMEBUFFER, framebuffer);
        assertEquals(GL_COLOR_ATTACHMENT0, executor.getInteger(GL_DRAW_BUFFER),
                "a fresh FBO draws to GL_COLOR_ATTACHMENT0");

        executor.drawBuffer(GL_COLOR_ATTACHMENT0 + 2);
        assertEquals(GL_COLOR_ATTACHMENT0 + 2, executor.getInteger(GL_DRAW_BUFFER));
        executor.drawBuffers(IntBuffer.wrap(new int[] {
                GL_COLOR_ATTACHMENT0 + 1, GL_NONE, GL_COLOR_ATTACHMENT0}));
        assertEquals(GL_COLOR_ATTACHMENT0 + 1, executor.getInteger(GL_DRAW_BUFFER),
                "the scalar GL_DRAW_BUFFER query reports the first selected draw buffer");

        executor.bindFramebuffer(GL_DRAW_FRAMEBUFFER, 0);
        executor.drawBuffer(GL_FRONT);
        assertEquals(GL_FRONT, executor.getInteger(GL_DRAW_BUFFER),
                "the default framebuffer keeps its own selection");

        executor.namedFramebufferDrawBuffer(framebuffer, GL_COLOR_ATTACHMENT0 + 3);
        assertEquals(GL_FRONT, executor.getInteger(GL_DRAW_BUFFER),
                "a named FBO update does not move the bound default framebuffer");
        executor.bindFramebuffer(GL_DRAW_FRAMEBUFFER, framebuffer);
        assertEquals(GL_COLOR_ATTACHMENT0 + 3, executor.getInteger(GL_DRAW_BUFFER));
        executor.namedFramebufferDrawBuffers(framebuffer, IntBuffer.wrap(new int[] {
                GL_COLOR_ATTACHMENT0 + 2, GL_COLOR_ATTACHMENT0}));
        assertEquals(GL_COLOR_ATTACHMENT0 + 2, executor.getInteger(GL_DRAW_BUFFER));

        executor.bindFramebuffer(GL_DRAW_FRAMEBUFFER, EXTERNAL_FRAMEBUFFER);
        assertEquals(GL_COLOR_ATTACHMENT0, executor.getInteger(GL_DRAW_BUFFER),
                "an external framebuffer starts at GL_COLOR_ATTACHMENT0");
        executor.drawBuffer(GL_COLOR_ATTACHMENT0 + 4);
        assertEquals(GL_COLOR_ATTACHMENT0 + 4, executor.getInteger(GL_DRAW_BUFFER));
        executor.deleteFramebuffers(EXTERNAL_FRAMEBUFFER);
        assertEquals(GL_FRONT, executor.getInteger(GL_DRAW_BUFFER),
                "deleting the bound external framebuffer returns to the default framebuffer");
        executor.bindFramebuffer(GL_DRAW_FRAMEBUFFER, EXTERNAL_FRAMEBUFFER);
        assertEquals(GL_COLOR_ATTACHMENT0, executor.getInteger(GL_DRAW_BUFFER),
                "deletion clears the external framebuffer's recorded draw buffer");

        executor.bindFramebuffer(GL_DRAW_FRAMEBUFFER, framebuffer);
        executor.deleteFramebuffers(framebuffer);
        assertEquals(GL_FRONT, executor.getInteger(GL_DRAW_BUFFER),
                "deleting the bound FBO returns to the default framebuffer");
    }

    @Test
    void glsmAndCaptureQueriesAnswerCurrentDrawBufferSelection() {
        GLSMFramebuffer.glBindFramebuffer(GL_DRAW_FRAMEBUFFER, 0);
        GLSMFramebuffer.glDrawBuffer(GL_FRONT);
        assertDrawBuffer(GL_FRONT, "default framebuffer selection");

        GLSMFramebuffer.glDrawBuffers(IntBuffer.wrap(new int[] {GL_BACK}));
        assertDrawBuffer(GL_BACK, "default framebuffer glDrawBuffers selection");
        GLSMFramebuffer.glDrawBuffer(GL_FRONT);

        int framebuffer = GLSMFramebuffer.glGenFramebuffers();
        try {
            GLSMFramebuffer.glBindFramebuffer(GL_DRAW_FRAMEBUFFER, framebuffer);
            assertDrawBuffer(GL_COLOR_ATTACHMENT0, "new FBO default");

            GLSMFramebuffer.glDrawBuffer(GL_COLOR_ATTACHMENT0 + 2);
            assertDrawBuffer(GL_COLOR_ATTACHMENT0 + 2, "FBO glDrawBuffer selection");

            GLSMFramebuffer.glDrawBuffers(new int[] {
                    GL_COLOR_ATTACHMENT0 + 1, GL_NONE, GL_COLOR_ATTACHMENT0});
            assertDrawBuffer(GL_COLOR_ATTACHMENT0 + 1, "FBO glDrawBuffers first selection");

            GLSMFramebuffer.glBindFramebuffer(GL_DRAW_FRAMEBUFFER, 0);
            assertDrawBuffer(GL_FRONT, "default selection preserved across FBO bind");

            GLSMFramebuffer.glNamedFramebufferDrawBuffer(framebuffer, GL_COLOR_ATTACHMENT0 + 3);
            assertDrawBuffer(GL_FRONT, "named FBO update leaves default selection");
            GLSMFramebuffer.glBindFramebuffer(GL_DRAW_FRAMEBUFFER, framebuffer);
            assertDrawBuffer(GL_COLOR_ATTACHMENT0 + 3, "named FBO draw buffer selection");

            GLSMFramebuffer.glBindFramebuffer(GL_DRAW_FRAMEBUFFER, EXTERNAL_FRAMEBUFFER);
            assertDrawBuffer(GL_COLOR_ATTACHMENT0, "external FBO default");
            GLSMFramebuffer.glDrawBuffer(GL_COLOR_ATTACHMENT0 + 4);
            assertDrawBuffer(GL_COLOR_ATTACHMENT0 + 4, "external FBO selection");
            GLSMFramebuffer.glDeleteFramebuffers(EXTERNAL_FRAMEBUFFER);
            assertDrawBuffer(GL_FRONT, "external FBO deletion returns to default");
            GLSMFramebuffer.glBindFramebuffer(GL_DRAW_FRAMEBUFFER, EXTERNAL_FRAMEBUFFER);
            assertDrawBuffer(GL_COLOR_ATTACHMENT0, "external FBO deletion clears selection");
            GLSMFramebuffer.glBindFramebuffer(GL_DRAW_FRAMEBUFFER, framebuffer);
            GLSMFramebuffer.glDeleteFramebuffers(framebuffer);
            assertDrawBuffer(GL_FRONT, "FBO deletion returns to default");
        } finally {
            GLSMFramebuffer.glBindFramebuffer(GL_DRAW_FRAMEBUFFER, 0);
            GLSMFramebuffer.glDeleteFramebuffers(framebuffer);
            GLSMFramebuffer.glDeleteFramebuffers(EXTERNAL_FRAMEBUFFER);
        }
    }

    private static void assertDrawBuffer(int expected, String message) {
        assertEquals(expected, GLSMQueries.glGetInteger(GL_DRAW_BUFFER), message + " (GLSM)");
        assertEquals(expected, DirectGlExecutor.EXECUTOR.getInteger(GL_DRAW_BUFFER), message + " (direct)");
        assertEquals(expected, DirectGlCaptureEntry.getInteger(GL_DRAW_BUFFER), message + " (capture)");
        int[] array = {-1};
        GLSMQueries.glGetInteger(GL_DRAW_BUFFER, array);
        assertEquals(expected, array[0], message + " (GLSM array)");
    }
}
