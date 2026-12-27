package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;

/**
 * The depth, alpha and stencil tests accept only the eight comparison
 * functions {@code GL_NEVER}..{@code GL_ALWAYS}; any other function is
 * {@code GL_INVALID_ENUM} and leaves the recorded state unchanged. The GLSM
 * setters recorded whatever they were handed (the DirectGl tracker already
 * refuses these, #2974), so the {@code GL_DEPTH_FUNC} /
 * {@code GL_ALPHA_TEST_FUNC} / {@code GL_STENCIL_FUNC} queries answered a
 * refused function back, with its ref/mask/reference moved too.
 */
final class GLSMComparisonFuncContractTest {

    private static final int GL_STENCIL_BACK_FUNC = 0x8800;
    private static final int GL_STENCIL_BACK_REF = 0x8CA3;

    @Test
    void undefinedComparisonFuncsAreRefusedAndQueriesKeepTheOldState() {
        try {
            GLSMDepthStencilAlpha.glDepthFunc(GL11.GL_EQUAL);
            GLSMDepthStencilAlpha.glAlphaFunc(GL11.GL_GREATER, 0.25f);
            GLSMDepthStencilAlpha.glStencilFunc(GL11.GL_LESS, 3, 0x7F);

            for (int bad : new int[] {0, GL11.GL_NEVER - 1, GL11.GL_ALWAYS + 1, GL11.GL_FRONT, -1}) {
                GLSMDepthStencilAlpha.glDepthFunc(bad);
                assertEquals(GL11.GL_EQUAL, GLSMQueries.glGetInteger(GL11.GL_DEPTH_FUNC),
                        "an undefined depth func must not replace the recorded one");

                GLSMDepthStencilAlpha.glAlphaFunc(bad, 0.75f);
                assertEquals(GL11.GL_GREATER, GLSMQueries.glGetInteger(GL11.GL_ALPHA_TEST_FUNC),
                        "an undefined alpha func must not replace the recorded one");
                assertEquals(0.25f, GLSMQueries.glGetFloat(GL11.GL_ALPHA_TEST_REF),
                        "a refused alpha func must not move the reference either");

                GLSMDepthStencilAlpha.glStencilFunc(bad, 9, 0x0F);
                assertEquals(GL11.GL_LESS, GLSMQueries.glGetInteger(GL11.GL_STENCIL_FUNC),
                        "an undefined stencil func must not replace the recorded one");
                assertEquals(GL11.GL_LESS, GLSMQueries.glGetInteger(GL_STENCIL_BACK_FUNC),
                        "an undefined stencil func must not replace the back func either");
                assertEquals(3, GLSMQueries.glGetInteger(GL11.GL_STENCIL_REF),
                        "a refused stencil func must not move the ref either");
                assertEquals(0x7F, GLSMQueries.glGetInteger(GL11.GL_STENCIL_VALUE_MASK),
                        "a refused stencil func must not move the value mask either");

                GLSMDepthStencilAlpha.glStencilFuncSeparate(GL11.GL_BACK, bad, 9, 0x0F);
                assertEquals(GL11.GL_LESS, GLSMQueries.glGetInteger(GL_STENCIL_BACK_FUNC),
                        "an undefined separate stencil func must not replace the back func");
                assertEquals(3, GLSMQueries.glGetInteger(GL_STENCIL_BACK_REF),
                        "a refused separate stencil func must not move the back ref either");
            }

            GLSMDepthStencilAlpha.glDepthFunc(GL11.GL_ALWAYS);
            assertEquals(GL11.GL_ALWAYS, GLSMQueries.glGetInteger(GL11.GL_DEPTH_FUNC),
                    "the defined functions still land");
            GLSMDepthStencilAlpha.glAlphaFunc(GL11.GL_NEVER, 0.5f);
            assertEquals(GL11.GL_NEVER, GLSMQueries.glGetInteger(GL11.GL_ALPHA_TEST_FUNC),
                    "the defined functions still land");
            GLSMDepthStencilAlpha.glStencilFuncSeparate(GL11.GL_BACK, GL11.GL_NOTEQUAL, 9, 0x0F);
            assertEquals(GL11.GL_NOTEQUAL, GLSMQueries.glGetInteger(GL_STENCIL_BACK_FUNC),
                    "the defined functions still land");
            assertEquals(9, GLSMQueries.glGetInteger(GL_STENCIL_BACK_REF));
        } finally {
            GLSMDepthStencilAlpha.glDepthFunc(GL11.GL_LESS);
            GLSMDepthStencilAlpha.glAlphaFunc(GL11.GL_ALWAYS, 0.0f);
            GLSMDepthStencilAlpha.glStencilFunc(GL11.GL_ALWAYS, 0, 0xFFFFFFFF);
            // The refused calls above record GL_INVALID_ENUM on the shared
            // executor; drain it so it cannot leak into another test.
            DirectGlExecutor.EXECUTOR.getError();
        }
    }

    @Test
    void undefinedDepthAlphaStencilEnumsRecordInvalidEnumInBothCacheModes() {
        boolean bypass = GLStateManager.BYPASS_CACHE;
        // Force the cache on for the setup calls: if another test in this
        // JVM left BYPASS_CACHE set, the setup would not populate the cache
        // the query assertions below read. Restored in finally.
        GLStateManager.BYPASS_CACHE = false;
        try {
            GLSMDepthStencilAlpha.glDepthFunc(GL11.GL_EQUAL);
            GLSMDepthStencilAlpha.glAlphaFunc(GL11.GL_GREATER, 0.25f);
            GLSMDepthStencilAlpha.glStencilFunc(GL11.GL_LESS, 3, 0x7F);
            GLSMDepthStencilAlpha.glStencilOp(GL11.GL_REPLACE, GL11.GL_INCR, GL11.GL_DECR);
            GLSMDepthStencilAlpha.glStencilMaskSeparate(GL11.GL_FRONT, 0x0F);
            // Drain any error an earlier test left on the shared executor;
            // the assertions below are about this test's refused calls.
            DirectGlExecutor.EXECUTOR.getError();

            for (boolean bypassCache : new boolean[] {false, true}) {
                GLStateManager.BYPASS_CACHE = bypassCache;
                // 0x0208 is one past GL_ALWAYS; 0x0406 sits between the face
                // tokens but is no GL face; 0x1E04 is no stencil action.
                GLSMDepthStencilAlpha.glDepthFunc(0x0208);
                assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                        "an undefined depth func records GL_INVALID_ENUM, not GL_NO_ERROR");
                GLSMDepthStencilAlpha.glAlphaFunc(0x0208, Float.NaN);
                assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                        "an undefined alpha func records GL_INVALID_ENUM, not GL_NO_ERROR");
                GLSMDepthStencilAlpha.glStencilFunc(0x0208, 9, 0x0F);
                assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                        "an undefined stencil func records GL_INVALID_ENUM, not GL_NO_ERROR");
                GLSMDepthStencilAlpha.glStencilFuncSeparate(GL11.GL_BACK, 0x0208, 9, 0x0F);
                assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                        "an undefined separate stencil func records GL_INVALID_ENUM");
                GLSMDepthStencilAlpha.glStencilFuncSeparate(0x0406, GL11.GL_NEVER, 9, 0x0F);
                assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                        "an undefined stencil face records GL_INVALID_ENUM, not GL_NO_ERROR");
                GLSMDepthStencilAlpha.glStencilMaskSeparate(0x0406, 0x00);
                assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                        "an undefined stencil mask face records GL_INVALID_ENUM");
                GLSMDepthStencilAlpha.glStencilOp(0x1E04, GL11.GL_KEEP, GL11.GL_KEEP);
                assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                        "an undefined stencil op records GL_INVALID_ENUM, not GL_NO_ERROR");
                GLSMDepthStencilAlpha.glStencilOpSeparate(
                        GL11.GL_BACK, GL11.GL_KEEP, 0x1E04, GL11.GL_KEEP);
                assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                        "an undefined separate stencil op records GL_INVALID_ENUM");
                GLSMDepthStencilAlpha.glStencilOpSeparate(
                        0x0406, GL11.GL_KEEP, GL11.GL_KEEP, GL11.GL_KEEP);
                assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                        "an undefined stencil op face records GL_INVALID_ENUM");
                assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                        "the recorded error is read-and-clear");

                assertEquals(GL11.GL_EQUAL, GLSMQueries.glGetInteger(GL11.GL_DEPTH_FUNC),
                        "recording the error must not move the recorded depth func");
                // Alpha state lives only in the GLSM seat: with
                // BYPASS_CACHE set the query route asks the executor,
                // which never receives alpha state and answers 0.
                assertEquals(GL11.GL_GREATER, GLStateManager.getAlphaState().getFunction(),
                        "recording the error must not move the recorded alpha func");
                assertEquals(0.25f, GLStateManager.getAlphaState().getReference(),
                        "recording the error must not move the recorded alpha reference");
                assertEquals(GL11.GL_LESS, GLSMQueries.glGetInteger(GL11.GL_STENCIL_FUNC),
                        "recording the error must not move the recorded stencil func");
                assertEquals(3, GLSMQueries.glGetInteger(GL11.GL_STENCIL_REF));
                assertEquals(GL11.GL_REPLACE, GLSMQueries.glGetInteger(GL11.GL_STENCIL_FAIL),
                        "recording the error must not move the recorded stencil actions");
                assertEquals(0x0F, GLSMQueries.glGetInteger(GL11.GL_STENCIL_WRITEMASK),
                        "recording the error must not move the recorded stencil write mask");
            }

            // The defined boundary values still land and record no error.
            GLStateManager.BYPASS_CACHE = bypass;
            GLSMDepthStencilAlpha.glDepthFunc(GL11.GL_NEVER);
            GLSMDepthStencilAlpha.glDepthFunc(GL11.GL_ALWAYS);
            GLSMDepthStencilAlpha.glAlphaFunc(GL11.GL_ALWAYS, 0.5f);
            GLSMDepthStencilAlpha.glStencilOpSeparate(
                    GL11.GL_FRONT_AND_BACK, GL14.GL_INCR_WRAP, GL14.GL_DECR_WRAP, GL11.GL_INVERT);
            assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                    "defined funcs, faces and actions record no error");
        } finally {
            GLStateManager.BYPASS_CACHE = bypass;
            GLSMDepthStencilAlpha.glDepthFunc(GL11.GL_LESS);
            GLSMDepthStencilAlpha.glAlphaFunc(GL11.GL_ALWAYS, 0.0f);
            GLSMDepthStencilAlpha.glStencilFunc(GL11.GL_ALWAYS, 0, 0xFFFFFFFF);
            GLSMDepthStencilAlpha.glStencilOp(GL11.GL_KEEP, GL11.GL_KEEP, GL11.GL_KEEP);
            GLSMDepthStencilAlpha.glStencilMask(0xFFFFFFFF);
            DirectGlExecutor.EXECUTOR.getError();
        }
    }

    @Test
    void undefinedDepthFuncInADisplayListErrorsOnReplayNotOnCompile() {
        // Id no other test in this module compiles, so the shared static
        // cache cannot collide.
        int listId = 780222;
        try {
            GLSMDepthStencilAlpha.glDepthFunc(GL11.GL_EQUAL);
            DirectGlExecutor.EXECUTOR.getError();
            DisplayListManager.glNewList(listId, GL11.GL_COMPILE);
            GLSMDepthStencilAlpha.glDepthFunc(0x0208);
            DisplayListManager.glEndList();
            assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                    "compiling a refused call records no error; it has not executed");
            DisplayListManager.glCallList(listId);
            assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "replaying a refused call records GL_INVALID_ENUM, not GL_NO_ERROR");
            assertEquals(GL11.GL_EQUAL, GLSMQueries.glGetInteger(GL11.GL_DEPTH_FUNC),
                    "the replayed refusal must not move the recorded depth func");
        } finally {
            DisplayListManager.glDeleteLists(listId, 1);
            DisplayListManager.abortIfLeaked();
            GLSMDepthStencilAlpha.glDepthFunc(GL11.GL_LESS);
            DirectGlExecutor.EXECUTOR.getError();
        }
    }
}
