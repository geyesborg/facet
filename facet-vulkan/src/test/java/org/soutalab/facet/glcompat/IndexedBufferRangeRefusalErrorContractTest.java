package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;
import org.soutalab.facet.vulkan.GlsmBufferState;

/**
 * {@code glBindBufferRange} with a negative offset or a non-positive
 * size still landed the generic target bind, stored the buffer in the
 * indexed slot and recorded the bad range in the executor's ledger,
 * with {@code glGetError} answering {@code GL_NO_ERROR}. GL records
 * {@code GL_INVALID_VALUE} for either and moves no state. A negative
 * offset refuses for buffer 0 too; only the non-positive-size rule
 * is limited to a nonzero buffer, so buffer 0 with a non-negative
 * offset stays the valid unbind form whatever its size. An indexed
 * buffer bind has no display-list command here (a valid call
 * executes at once, compile included), so the refusal errors at
 * once in every record mode.
 */
final class IndexedBufferRangeRefusalErrorContractTest {

    private static final int GL_COMPILE = 0x1300;
    private static final int GL_COMPILE_AND_EXECUTE = 0x1301;
    private static final int GL_UNIFORM_BUFFER = 0x8A11;
    private static final int GL_SHADER_STORAGE_BUFFER = 0x90D2;
    private static final int GL_UNIFORM_BUFFER_BINDING = 0x8A28;
    private static final int GL_SHADER_STORAGE_BUFFER_BINDING = 0x90D6;
    // Id no other test in this module compiles, so the shared static cache cannot collide.
    private static final int LIST_ID = 792114;

    private final boolean savedBypassCache = GLStateManager.BYPASS_CACHE;

    // Captured generic and indexed answers, restored exactly in cleanup.
    private int savedUniformGeneric;
    private int savedStorageGeneric;
    private int savedUniformIndexed3;
    private int savedStorageIndexed3;

    @BeforeEach
    void capture() {
        savedUniformGeneric = GlsmBufferState.current().bound(GL_UNIFORM_BUFFER);
        savedStorageGeneric = GlsmBufferState.current().bound(GL_SHADER_STORAGE_BUFFER);
        savedUniformIndexed3 = GLSMBuffers.getIndexedBufferBinding(GL_UNIFORM_BUFFER, 3);
        savedStorageIndexed3 = GLSMBuffers.getIndexedBufferBinding(GL_SHADER_STORAGE_BUFFER, 3);
        DirectGlExecutor.EXECUTOR.getError();
    }

    @AfterEach
    void cleanup() {
        DisplayListManager.glDeleteLists(LIST_ID, 1);
        DisplayListManager.abortIfLeaked();
        // Restore the indexed slots first (those writes also bind the
        // generic target), then the captured generic answers.
        GLSMBuffers.glBindBufferBase(GL_UNIFORM_BUFFER, 3, savedUniformIndexed3);
        GLSMBuffers.glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 3, savedStorageIndexed3);
        GLSMBuffers.glBindBuffer(GL_UNIFORM_BUFFER, savedUniformGeneric);
        GLSMBuffers.glBindBuffer(GL_SHADER_STORAGE_BUFFER, savedStorageGeneric);
        GLStateManager.BYPASS_CACHE = savedBypassCache;
        DirectGlExecutor.EXECUTOR.getError();
    }

    private void assertInvalidValue(String spelling) {
        assertEquals(GL11.GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                spelling + " records GL_INVALID_VALUE");
    }

    @Test
    void badRangeBindsRecordInvalidValueAndMoveNoStateInBothCacheModes() {
        int seeded = GLSMBuffers.glGenBuffers();
        int refused = GLSMBuffers.glGenBuffers();
        try {
            for (boolean bypass : new boolean[] {false, true}) {
                GLStateManager.BYPASS_CACHE = bypass;
                // Valid boundary ranges land with no error: offset 0 and
                // the smallest positive size included.
                GLSMBuffers.glBindBufferRange(GL_UNIFORM_BUFFER, 3, seeded, 0L, 1L);
                GLSMBuffers.glBindBufferRange(GL_SHADER_STORAGE_BUFFER, 3, seeded, 16L, 16L);
                assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                        "valid range binds record no error (BYPASS_CACHE=" + bypass + ")");
                assertEquals(seeded, GLSMBuffers.getIndexedBufferBinding(GL_UNIFORM_BUFFER, 3));
                assertEquals(seeded,
                        GLSMBuffers.getIndexedBufferBinding(GL_SHADER_STORAGE_BUFFER, 3));
                assertEquals(seeded, GlsmBufferState.current().bound(GL_UNIFORM_BUFFER));
                assertEquals(seeded, GlsmBufferState.current().bound(GL_SHADER_STORAGE_BUFFER));

                // Negative offset, zero size, negative size: each is
                // refused on both targets and moves nothing.
                long[][] badRanges = {{-1L, 16L}, {Long.MIN_VALUE, 16L}, {0L, 0L}, {16L, -1L}};
                for (long[] range : badRanges) {
                    GLSMBuffers.glBindBufferRange(GL_UNIFORM_BUFFER, 3, refused, range[0], range[1]);
                    assertInvalidValue("glBindBufferRange(GL_UNIFORM_BUFFER, 3, offset=" + range[0]
                            + ", size=" + range[1] + ")");
                    GLSMBuffers.glBindBufferRange(GL_SHADER_STORAGE_BUFFER, 3, refused,
                            range[0], range[1]);
                    assertInvalidValue("glBindBufferRange(GL_SHADER_STORAGE_BUFFER, 3, offset="
                            + range[0] + ", size=" + range[1] + ")");
                }

                assertEquals(seeded, GLSMBuffers.getIndexedBufferBinding(GL_UNIFORM_BUFFER, 3),
                        "the refused calls must not move the indexed uniform answer");
                assertEquals(seeded,
                        GLSMBuffers.getIndexedBufferBinding(GL_SHADER_STORAGE_BUFFER, 3),
                        "the refused calls must not move the indexed storage answer");
                assertEquals(seeded, GlsmBufferState.current().bound(GL_UNIFORM_BUFFER),
                        "a refused range bind must not move the generic uniform bind");
                assertEquals(seeded, GlsmBufferState.current().bound(GL_SHADER_STORAGE_BUFFER),
                        "a refused range bind must not move the generic storage bind");
                assertEquals(seeded, DirectGlExecutor.EXECUTOR.getInteger(GL_UNIFORM_BUFFER_BINDING));
                assertEquals(seeded,
                        DirectGlExecutor.EXECUTOR.getInteger(GL_SHADER_STORAGE_BUFFER_BINDING));
                assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                        "the recorded error is read-and-clear");

                // Buffer 0 with a negative offset still refuses, and
                // the refusal does not unbind the seeded buffer.
                GLSMBuffers.glBindBufferRange(GL_UNIFORM_BUFFER, 3, seeded, 0L, 16L);
                assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError());
                for (long size : new long[] {0L, 16L, -1L}) {
                    GLSMBuffers.glBindBufferRange(GL_UNIFORM_BUFFER, 3, 0, -1L, size);
                    assertInvalidValue("glBindBufferRange(GL_UNIFORM_BUFFER, 3, 0, -1, "
                            + size + ")");
                    assertEquals(seeded, GLSMBuffers.getIndexedBufferBinding(GL_UNIFORM_BUFFER, 3),
                            "a refused buffer-0 range must not unbind");
                    assertEquals(seeded, GlsmBufferState.current().bound(GL_UNIFORM_BUFFER),
                            "a refused buffer-0 range must not move the generic bind");
                }

                // Buffer 0 with a non-negative offset is the unbind
                // form and its size is ignored, so the common (0, 0, 0)
                // spelling and a negative size both stay valid.
                GLSMBuffers.glBindBufferRange(GL_UNIFORM_BUFFER, 3, 0, 0L, -1L);
                assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                        "unbinding with buffer 0 and an ignored size records no error");
                assertEquals(0, GLSMBuffers.getIndexedBufferBinding(GL_UNIFORM_BUFFER, 3));
                GLSMBuffers.glBindBufferRange(GL_UNIFORM_BUFFER, 3, seeded, 0L, 16L);
                GLSMBuffers.glBindBufferRange(GL_UNIFORM_BUFFER, 3, 0, 0L, 0L);
                assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                        "unbinding with buffer 0 records no error");
                assertEquals(0, GLSMBuffers.getIndexedBufferBinding(GL_UNIFORM_BUFFER, 3));
            }
        } finally {
            GLSMBuffers.glBindBufferBase(GL_UNIFORM_BUFFER, 3, savedUniformIndexed3);
            GLSMBuffers.glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 3, savedStorageIndexed3);
            GLSMBuffers.glBindBuffer(GL_UNIFORM_BUFFER, savedUniformGeneric);
            GLSMBuffers.glBindBuffer(GL_SHADER_STORAGE_BUFFER, savedStorageGeneric);
            GLSMBuffers.glDeleteBuffers(seeded);
            GLSMBuffers.glDeleteBuffers(refused);
            DirectGlExecutor.EXECUTOR.getError();
        }
    }

    @Test
    void displayListCompileAndCompileAndExecuteBothErrorAtOnce() {
        int seeded = GLSMBuffers.glGenBuffers();
        int refused = GLSMBuffers.glGenBuffers();
        try {
            GLSMBuffers.glBindBufferRange(GL_UNIFORM_BUFFER, 3, seeded, 0L, 16L);
            DirectGlExecutor.EXECUTOR.getError();

            // No display-list command exists for an indexed buffer bind, so
            // compile-only neither records nor silences the refusal.
            DisplayListManager.glNewList(LIST_ID, GL_COMPILE);
            GLSMBuffers.glBindBufferRange(GL_UNIFORM_BUFFER, 3, refused, -1L, 16L);
            assertInvalidValue("glBindBufferRange(GL_UNIFORM_BUFFER, 3, -1, 16) during GL_COMPILE");
            DisplayListManager.glEndList();
            assertEquals(seeded, GLSMBuffers.getIndexedBufferBinding(GL_UNIFORM_BUFFER, 3));
            assertEquals(seeded, GlsmBufferState.current().bound(GL_UNIFORM_BUFFER));

            DisplayListManager.glNewList(LIST_ID, GL_COMPILE_AND_EXECUTE);
            GLSMBuffers.glBindBufferRange(GL_UNIFORM_BUFFER, 3, refused, 0L, 0L);
            assertInvalidValue(
                    "glBindBufferRange(GL_UNIFORM_BUFFER, 3, refused, 0, 0) during GL_COMPILE_AND_EXECUTE");
            DisplayListManager.glEndList();
            assertEquals(seeded, GLSMBuffers.getIndexedBufferBinding(GL_UNIFORM_BUFFER, 3));
            assertEquals(seeded, GlsmBufferState.current().bound(GL_UNIFORM_BUFFER));

            // Buffer 0 with a negative offset errors at once in
            // compile mode too, and does not unbind.
            DisplayListManager.glNewList(LIST_ID, GL_COMPILE);
            GLSMBuffers.glBindBufferRange(GL_UNIFORM_BUFFER, 3, 0, -1L, 0L);
            assertInvalidValue(
                    "glBindBufferRange(GL_UNIFORM_BUFFER, 3, 0, -1, 0) during GL_COMPILE");
            DisplayListManager.glEndList();
            assertEquals(seeded, GLSMBuffers.getIndexedBufferBinding(GL_UNIFORM_BUFFER, 3));
            assertEquals(seeded, GlsmBufferState.current().bound(GL_UNIFORM_BUFFER));
            assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError());
        } finally {
            GLSMBuffers.glBindBufferBase(GL_UNIFORM_BUFFER, 3, savedUniformIndexed3);
            GLSMBuffers.glBindBuffer(GL_UNIFORM_BUFFER, savedUniformGeneric);
            GLSMBuffers.glDeleteBuffers(seeded);
            GLSMBuffers.glDeleteBuffers(refused);
            DirectGlExecutor.EXECUTOR.getError();
        }
    }
}
