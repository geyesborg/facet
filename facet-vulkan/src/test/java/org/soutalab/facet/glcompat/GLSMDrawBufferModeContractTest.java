package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.soutalab.facet.glcompat.backend.DirectGlExecutor;
import org.soutalab.facet.glcompat.recording.CompiledDisplayList;
import org.soutalab.facet.glcompat.recording.GLCommand;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * glDrawBuffer/glReadBuffer mode contract: a mode that names no buffer
 * (not GL_NONE, a default-framebuffer buffer, an auxiliary buffer, or a
 * colour attachment in Facet's 32-slot framebuffer table) is
 * GL_INVALID_ENUM with state unchanged. Recording it installed a value
 * the GL_DRAW_BUFFER query answered back, routed the bound
 * framebuffer's draws to a buffer that does not exist, and replayed
 * from any display list that recorded it. The read seat's set is the
 * draw seat's minus GL_FRONT_AND_BACK only: GL_LEFT/GL_RIGHT are valid
 * read buffers (aliases of GL_FRONT_LEFT/GL_FRONT_RIGHT), while
 * GL_FRONT_AND_BACK names a pair and cannot be read from. A refused
 * call records GL_INVALID_ENUM instead of reporting GL_NO_ERROR. Both
 * calls have display-list commands, so compile-only records silently
 * and replay records the error, while compile-and-execute errors at
 * once and again on replay; dropping the refused call before recording
 * made replay silent.
 */
final class GLSMDrawBufferModeContractTest {

    private static final int GL_NONE = 0;
    private static final int GL_FRONT_LEFT = 0x0400;
    private static final int GL_BACK = 0x0405;
    private static final int GL_LEFT = 0x0406;
    private static final int GL_RIGHT = 0x0407;
    private static final int GL_FRONT_AND_BACK = 0x0408;
    private static final int GL_INVALID_ENUM = 0x0500;
    private static final int GL_NO_ERROR = 0;
    private static final int GL_COLOR_ATTACHMENT0 = 0x8CE0;
    private static final int GL_COMPILE = 0x1300;
    private static final int GL_COMPILE_AND_EXECUTE = 0x1301;
    private static final int GL_READ_BUFFER = 0x0C02;
    private static final int BAD = 0x1234;
    // Id no other test in this module compiles, so the shared static cache cannot collide.
    private static final int LIST_ID = 780216;

    @AfterEach
    void cleanup() {
        DisplayListManager.glDeleteLists(LIST_ID, 1);
        DisplayListManager.abortIfLeaked();
    }

    @Test
    void undefinedDrawBufferModeIsDroppedWithoutMutating() {
        int before = GLStateManager.ctx().drawBuffer.getValue();
        assertDoesNotThrow(() -> {
            GLSMFramebuffer.glDrawBuffer(BAD);
            GLSMFramebuffer.glDrawBuffer(-1);
            // One past the last colour attachment in the 32-slot table.
            GLSMFramebuffer.glDrawBuffer(GL_COLOR_ATTACHMENT0 + 32);
        });
        assertEquals(before, GLStateManager.ctx().drawBuffer.getValue(),
                "an undefined glDrawBuffer mode must not move the recorded buffer");
    }

    @Test
    void undefinedDrawBufferModeRecordsSilentlyAndErrorsOnReplay() {
        int before = GLStateManager.ctx().drawBuffer.getValue();
        DirectGlExecutor.EXECUTOR.getError();
        final int generation = GLStateManager.ctx().batchStateGeneration;
        DisplayListManager.glNewList(LIST_ID, GL_COMPILE);
        assertDoesNotThrow(() -> GLSMFramebuffer.glDrawBuffer(BAD));
        assertEquals(GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                "GL_COMPILE records no error at compile time");
        DisplayListManager.glEndList();
        assertEquals(before, GLStateManager.ctx().drawBuffer.getValue(),
                "compiling a refused call moves no recorded buffer");
        assertDoesNotThrow(() -> DisplayListManager.glCallList(LIST_ID));
        assertEquals(GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                "replay validates and records the refusal error");
        assertEquals(before, GLStateManager.ctx().drawBuffer.getValue(),
                "display-list replay must not install an undefined mode");
        assertEquals(generation, GLStateManager.ctx().batchStateGeneration,
                "a refused call moves no generation at compile or replay");
    }

    @Test
    void undefinedBufferModesErrorAtOnceAndAgainOnReplayInCompileAndExecute() {
        int beforeDraw = GLStateManager.ctx().drawBuffer.getValue();
        int beforeRead = GLSMQueries.glGetInteger(GL_READ_BUFFER);
        try {
            GLSMFramebuffer.glReadBuffer(GL_BACK);
            DirectGlExecutor.EXECUTOR.getError();
            final int generation = GLStateManager.ctx().batchStateGeneration;

            DisplayListManager.glNewList(LIST_ID, GL_COMPILE_AND_EXECUTE);
            GLSMFramebuffer.glDrawBuffer(BAD);
            assertEquals(GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "COMPILE_AND_EXECUTE records the draw refusal error at once");
            GLSMFramebuffer.glReadBuffer(GL_FRONT_AND_BACK);
            assertEquals(GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "COMPILE_AND_EXECUTE records the read refusal error at once");
            DisplayListManager.glEndList();
            assertEquals(beforeDraw, GLStateManager.ctx().drawBuffer.getValue(),
                    "compile-and-execute refusal moves no recorded draw buffer");
            assertEquals(GL_BACK, GLSMQueries.glGetInteger(GL_READ_BUFFER),
                    "compile-and-execute refusal moves no recorded read buffer");

            DisplayListManager.glCallList(LIST_ID);
            assertEquals(GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "replaying the list records a refusal error again");
            assertEquals(beforeDraw, GLStateManager.ctx().drawBuffer.getValue(),
                    "replayed refusal moves no recorded draw buffer");
            assertEquals(GL_BACK, GLSMQueries.glGetInteger(GL_READ_BUFFER),
                    "replayed refusal moves no recorded read buffer");
            assertEquals(generation, GLStateManager.ctx().batchStateGeneration,
                    "a refused call moves no generation in either record mode");
        } finally {
            GLSMFramebuffer.glDrawBuffer(beforeDraw);
            GLSMFramebuffer.glReadBuffer(beforeRead);
            DirectGlExecutor.EXECUTOR.getError();
        }
    }

    @Test
    void undefinedReadBufferModeRecordsSilentlyAndErrorsOnReplay() {
        int beforeRead = GLSMQueries.glGetInteger(GL_READ_BUFFER);
        try {
            GLSMFramebuffer.glReadBuffer(GL_BACK);
            DirectGlExecutor.EXECUTOR.getError();
            DisplayListManager.glNewList(LIST_ID, GL_COMPILE);
            GLSMFramebuffer.glReadBuffer(BAD);
            assertEquals(GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                    "GL_COMPILE records no error at compile time");
            DisplayListManager.glEndList();
            assertEquals(GL_BACK, GLSMQueries.glGetInteger(GL_READ_BUFFER),
                    "compiling a refused call moves no recorded read buffer");
            DisplayListManager.glCallList(LIST_ID);
            assertEquals(GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "replay validates and records the refusal error");
            assertEquals(GL_BACK, GLSMQueries.glGetInteger(GL_READ_BUFFER),
                    "replaying a refused call moves no recorded read buffer");
        } finally {
            GLSMFramebuffer.glReadBuffer(beforeRead);
            DirectGlExecutor.EXECUTOR.getError();
        }
    }

    @Test
    void definedDrawBufferModesStillApply() {
        int before = GLStateManager.ctx().drawBuffer.getValue();
        try {
            for (int mode : new int[] {GL_NONE, GL_FRONT_LEFT, GL_BACK, GL_FRONT_AND_BACK,
                    GL_COLOR_ATTACHMENT0, GL_COLOR_ATTACHMENT0 + 31}) {
                GLSMFramebuffer.glDrawBuffer(mode);
                assertEquals(mode, GLStateManager.ctx().drawBuffer.getValue(),
                        "defined mode 0x" + Integer.toHexString(mode) + " still applies");
            }
        } finally {
            GLSMFramebuffer.glDrawBuffer(before);
        }
    }

    @Test
    void readBufferRefusesUndefinedAndFrontAndBackOnly() {
        // Drain any error an earlier test left on the shared executor.
        DirectGlExecutor.EXECUTOR.getError();
        assertDoesNotThrow(() -> {
            GLSMFramebuffer.glReadBuffer(BAD);
            assertEquals(GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "an undefined read mode records GL_INVALID_ENUM, not GL_NO_ERROR");
            GLSMFramebuffer.glReadBuffer(GL_FRONT_AND_BACK);
            assertEquals(GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "GL_FRONT_AND_BACK cannot be read from and records GL_INVALID_ENUM");
            GLSMFramebuffer.glReadBuffer(GL_BACK);
            GLSMFramebuffer.glReadBuffer(GL_COLOR_ATTACHMENT0);
            assertEquals(GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                    "defined read modes record no error");
        });
    }

    @Test
    void readBufferAcceptsLeftAndRight() {
        // GL_LEFT/GL_RIGHT are valid read buffers (front-left/front-right
        // aliases). The pin here is display-list recording: an accepted
        // call records a READ_BUFFER command and replays with no error.
        DirectGlExecutor.EXECUTOR.getError();
        for (int mode : new int[] {GL_LEFT, GL_RIGHT}) {
            DisplayListManager.glNewList(LIST_ID, GL_COMPILE);
            GLSMFramebuffer.glReadBuffer(mode);
            DisplayListManager.glEndList();
            CompiledDisplayList compiled = DisplayListManager.getDisplayList(LIST_ID);
            assertTrue(compiled != null
                            && compiled.getCommandOpcodes().contains(GLCommand.READ_BUFFER),
                    "glReadBuffer(0x" + Integer.toHexString(mode)
                            + ") is a defined mode and must be recorded, not dropped");
            DisplayListManager.glDeleteLists(LIST_ID, 1);
        }
        GLSMFramebuffer.glReadBuffer(GL_LEFT);
        GLSMFramebuffer.glReadBuffer(GL_RIGHT);
        assertEquals(GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                "GL_LEFT/GL_RIGHT read buffers record no error");
    }

    @Test
    void refusedDrawBufferModeRecordsInvalidEnum() {
        DirectGlExecutor.EXECUTOR.getError();
        int before = GLStateManager.ctx().drawBuffer.getValue();
        GLSMFramebuffer.glDrawBuffer(BAD);
        assertEquals(GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                "an undefined draw mode records GL_INVALID_ENUM, not GL_NO_ERROR");
        assertEquals(GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                "the recorded error is read-and-clear");
        assertEquals(before, GLStateManager.ctx().drawBuffer.getValue(),
                "recording the error must not move the recorded buffer");
    }
}
