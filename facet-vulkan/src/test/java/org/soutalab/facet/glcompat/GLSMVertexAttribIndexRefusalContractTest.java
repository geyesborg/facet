package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;

/**
 * A scalar {@code glVertexAttrib*} call whose index names no tracked generic
 * attribute location records {@code GL_INVALID_VALUE} and moves nothing.
 * Every tracked table is 16 wide, and the unguarded setters indexed the
 * executor's generic-value table directly, so an out-of-range index threw
 * {@code ArrayIndexOutOfBoundsException} — the 4-component form after it had
 * already bumped the batch generation. The boundary locations 0 and 15 stay
 * valid, every scalar spelling funnels through the same guard, and a generic
 * attribute value has no display-list command here (a valid call executes at
 * once), so a refusal inside {@code GL_COMPILE} errors at once too.
 */
final class GLSMVertexAttribIndexRefusalContractTest {

    private static final int GL_COMPILE = 0x1300;
    private static final int GL_COMPILE_AND_EXECUTE = 0x1301;
    // Id no other test in this module compiles, so the shared static cache cannot collide.
    private static final int LIST_ID = 780252;

    private final boolean savedBypassCache = GLStateManager.BYPASS_CACHE;
    private final int savedGeneration = GLStateManager.ctx().batchStateGeneration;

    @AfterEach
    void cleanup() {
        DisplayListManager.glDeleteLists(LIST_ID, 1);
        DisplayListManager.abortIfLeaked();
        GLStateManager.BYPASS_CACHE = savedBypassCache;
        // The boundary writes landed in the shared executor table; put the two
        // locations this test touched back to the GL initial generic value.
        GLSMCurrentAttribs.glVertexAttrib4f(0, 0.0f, 0.0f, 0.0f, 1.0f);
        GLSMCurrentAttribs.glVertexAttrib4f(15, 0.0f, 0.0f, 0.0f, 1.0f);
        GLStateManager.ctx().batchStateGeneration = savedGeneration;
        DirectGlExecutor.EXECUTOR.getError();
    }

    private void assertRefused(String spelling) {
        assertEquals(GL11.GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                spelling + " with an out-of-range index records GL_INVALID_VALUE");
    }

    @Test
    void outOfRangeIndicesRecordInvalidValueInBothCacheModes() {
        for (boolean bypass : new boolean[] {false, true}) {
            GLStateManager.BYPASS_CACHE = bypass;
            DirectGlExecutor.EXECUTOR.getError();
            final int generation = GLStateManager.ctx().batchStateGeneration;

            for (int index : new int[] {-1, 16, 17, Integer.MIN_VALUE, Integer.MAX_VALUE}) {
                GLSMCurrentAttribs.glVertexAttrib2f(index, 9.0f, 9.0f);
                assertRefused("glVertexAttrib2f index " + index
                        + " (BYPASS_CACHE=" + bypass + ")");
                GLSMCurrentAttribs.glVertexAttrib3f(index, 9.0f, 9.0f, 9.0f);
                assertRefused("glVertexAttrib3f index " + index);
                GLSMCurrentAttribs.glVertexAttrib4f(index, 9.0f, 9.0f, 9.0f, 9.0f);
                assertRefused("glVertexAttrib4f index " + index);
            }
            // The remaining scalar spellings converge on the same three seats.
            GLSMCurrentAttribs.glVertexAttrib1f(16, 9.0f);
            assertRefused("glVertexAttrib1f");
            GLSMCurrentAttribs.glVertexAttrib1s(-1, (short) 9);
            assertRefused("glVertexAttrib1s");
            GLSMCurrentAttribs.glVertexAttrib1d(16, 9.0);
            assertRefused("glVertexAttrib1d");
            GLSMCurrentAttribs.glVertexAttrib2s(-1, (short) 9, (short) 9);
            assertRefused("glVertexAttrib2s");
            GLSMCurrentAttribs.glVertexAttrib2d(16, 9.0, 9.0);
            assertRefused("glVertexAttrib2d");
            GLSMCurrentAttribs.glVertexAttrib3s(-1, (short) 9, (short) 9, (short) 9);
            assertRefused("glVertexAttrib3s");
            GLSMCurrentAttribs.glVertexAttrib3d(16, 9.0, 9.0, 9.0);
            assertRefused("glVertexAttrib3d");
            GLSMCurrentAttribs.glVertexAttrib4s(-1, (short) 9, (short) 9, (short) 9, (short) 9);
            assertRefused("glVertexAttrib4s");
            GLSMCurrentAttribs.glVertexAttrib4d(16, 9.0, 9.0, 9.0, 9.0);
            assertRefused("glVertexAttrib4d");
            GLSMCurrentAttribs.glVertexAttrib4Nub(-1, (byte) 9, (byte) 9, (byte) 9, (byte) 9);
            assertRefused("glVertexAttrib4Nub");
            RenderSystem.vertexAttrib4f(16, 9.0f, 9.0f, 9.0f, 9.0f);
            assertRefused("RenderSystem.vertexAttrib4f");

            assertEquals(generation, GLStateManager.ctx().batchStateGeneration,
                    "a refused index must not bump the batch generation"
                            + " (BYPASS_CACHE=" + bypass + ")");
            assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                    "the recorded error is read-and-clear");
        }
    }

    @Test
    void boundaryLocationsStayValid() {
        DirectGlExecutor.EXECUTOR.getError();
        final int generation = GLStateManager.ctx().batchStateGeneration;

        GLSMCurrentAttribs.glVertexAttrib1f(0, 0.25f);
        GLSMCurrentAttribs.glVertexAttrib2f(15, 0.25f, 0.5f);
        GLSMCurrentAttribs.glVertexAttrib3f(0, 0.25f, 0.5f, 0.75f);
        GLSMCurrentAttribs.glVertexAttrib4f(15, 0.25f, 0.5f, 0.75f, 1.0f);
        RenderSystem.vertexAttrib4f(0, 0.25f, 0.5f, 0.75f, 1.0f);
        assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                "locations 0 and 15 are valid and record no error");
        assertTrue(GLStateManager.ctx().batchStateGeneration > generation,
                "a valid 4-component write still takes the uncaptured-state path");
    }

    @Test
    void refusalInsideDisplayListCompileErrorsAtOnce() {
        DirectGlExecutor.EXECUTOR.getError();
        final int generation = GLStateManager.ctx().batchStateGeneration;

        DisplayListManager.glNewList(LIST_ID, GL_COMPILE);
        GLSMCurrentAttribs.glVertexAttrib4f(16, 9.0f, 9.0f, 9.0f, 9.0f);
        assertRefused("glVertexAttrib4f inside GL_COMPILE");
        DisplayListManager.glEndList();
        DisplayListManager.glCallList(LIST_ID);
        assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                "no generic-attribute command is compiled, so replay records nothing");

        DisplayListManager.glNewList(LIST_ID, GL_COMPILE_AND_EXECUTE);
        GLSMCurrentAttribs.glVertexAttrib2f(-1, 9.0f, 9.0f);
        assertRefused("glVertexAttrib2f inside GL_COMPILE_AND_EXECUTE");
        DisplayListManager.glEndList();
        DisplayListManager.glCallList(LIST_ID);
        assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                "replaying the list does not record the refusal again");
        assertEquals(generation, GLStateManager.ctx().batchStateGeneration,
                "a refused index inside a list must not bump the batch generation");
    }
}
