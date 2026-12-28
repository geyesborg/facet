package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.IntBuffer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;

/**
 * A {@code glEnableVertexAttribArray} / {@code glDisableVertexAttribArray} /
 * {@code glVertexAttribDivisor} call whose index names no tracked generic
 * attribute location records {@code GL_INVALID_VALUE} and moves nothing. The
 * VAO table is 16 wide and already refused the index, but the executor seats
 * behind it create a backend attribute record for any index (and
 * {@code setDivisor} reported an out-of-range index as effective), so the
 * unguarded calls left a phantom enabled/divisor attribute in the backend VAO
 * with {@code glGetError} reporting {@code GL_NO_ERROR}. The boundary
 * locations 0 and 15 stay valid, the ARB divisor spelling converges on the
 * same seat, and client-array state has no display-list command here (a valid
 * call executes at once), so a refusal inside {@code GL_COMPILE} errors at
 * once too and replay records nothing.
 */
final class VertexAttribArrayIndexRefusalContractTest {

    private static final int GL_COMPILE = 0x1300;
    private static final int GL_COMPILE_AND_EXECUTE = 0x1301;
    private static final int GL_VERTEX_ATTRIB_ARRAY_ENABLED = 0x8622;
    private static final int GL_VERTEX_ATTRIB_ARRAY_DIVISOR = 0x88FE;
    // Id no other test in this module compiles, so the shared static cache cannot collide.
    private static final int LIST_ID = 780253;

    private final boolean savedBypassCache = GLStateManager.BYPASS_CACHE;
    private final boolean savedEnabled0 = GLStateManager.ctx().vaos.isAttribEnabled(0);
    private final boolean savedEnabled15 = GLStateManager.ctx().vaos.isAttribEnabled(15);
    private final int savedDivisor15 = attribIv(15, GL_VERTEX_ATTRIB_ARRAY_DIVISOR);

    private static int attribIv(int index, int pname) {
        final IntBuffer params = IntBuffer.allocate(1);
        DirectGlExecutor.EXECUTOR.getVertexAttribi(index, pname, params);
        return params.get(0);
    }

    @AfterEach
    void cleanup() {
        DisplayListManager.glDeleteLists(LIST_ID, 1);
        DisplayListManager.abortIfLeaked();
        GLStateManager.BYPASS_CACHE = savedBypassCache;
        // Put the two boundary locations this test touched back as found.
        if (savedEnabled0) GLSMVertexInput.glEnableVertexAttribArray(0);
        else GLSMVertexInput.glDisableVertexAttribArray(0);
        if (savedEnabled15) GLSMVertexInput.glEnableVertexAttribArray(15);
        else GLSMVertexInput.glDisableVertexAttribArray(15);
        GLSMVertexInput.glVertexAttribDivisor(15, savedDivisor15);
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
            final boolean enabled0 = GLStateManager.ctx().vaos.isAttribEnabled(0);
            final boolean enabled15 = GLStateManager.ctx().vaos.isAttribEnabled(15);
            final int divisor15 = attribIv(15, GL_VERTEX_ATTRIB_ARRAY_DIVISOR);

            for (int index : new int[] {-1, 16, 17, Integer.MIN_VALUE, Integer.MAX_VALUE}) {
                GLSMVertexInput.glEnableVertexAttribArray(index);
                assertRefused("glEnableVertexAttribArray index " + index
                        + " (BYPASS_CACHE=" + bypass + ")");
                GLSMVertexInput.glDisableVertexAttribArray(index);
                assertRefused("glDisableVertexAttribArray index " + index);
                GLSMVertexInput.glVertexAttribDivisor(index, 1);
                assertRefused("glVertexAttribDivisor index " + index);
            }
            GLSMVertexInput.glVertexAttribDivisorARB(16, 1);
            assertRefused("glVertexAttribDivisorARB");
            GLStateManager.glEnableVertexAttribArray(-1);
            assertRefused("GLStateManager.glEnableVertexAttribArray");
            GLStateManager.glDisableVertexAttribArray(16);
            assertRefused("GLStateManager.glDisableVertexAttribArray");
            GLStateManager.glVertexAttribDivisor(-1, 1);
            assertRefused("GLStateManager.glVertexAttribDivisor");

            assertEquals(enabled0, GLStateManager.ctx().vaos.isAttribEnabled(0),
                    "a refused index must not move location 0's enable");
            assertEquals(enabled15, GLStateManager.ctx().vaos.isAttribEnabled(15),
                    "a refused index must not move location 15's enable");
            assertEquals(divisor15, attribIv(15, GL_VERTEX_ATTRIB_ARRAY_DIVISOR),
                    "a refused index must not move location 15's divisor");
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

        GLSMVertexInput.glEnableVertexAttribArray(0);
        GLSMVertexInput.glEnableVertexAttribArray(15);
        GLSMVertexInput.glVertexAttribDivisor(15, 1);
        assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                "locations 0 and 15 are valid and record no error");
        assertTrue(GLStateManager.ctx().vaos.isAttribEnabled(0),
                "enabling location 0 lands");
        assertTrue(GLStateManager.ctx().vaos.isAttribEnabled(15),
                "enabling location 15 lands");
        assertEquals(1, attribIv(15, GL_VERTEX_ATTRIB_ARRAY_ENABLED),
                "the backend record for location 15 is enabled");
        assertEquals(1, attribIv(15, GL_VERTEX_ATTRIB_ARRAY_DIVISOR),
                "the divisor for location 15 lands");

        GLSMVertexInput.glDisableVertexAttribArray(15);
        assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                "disabling location 15 is valid and records no error");
        assertFalse(GLStateManager.ctx().vaos.isAttribEnabled(15),
                "disabling location 15 lands");
    }

    @Test
    void refusalInsideDisplayListCompileErrorsAtOnce() {
        DirectGlExecutor.EXECUTOR.getError();
        final int generation = GLStateManager.ctx().batchStateGeneration;

        DisplayListManager.glNewList(LIST_ID, GL_COMPILE);
        GLSMVertexInput.glEnableVertexAttribArray(16);
        assertRefused("glEnableVertexAttribArray inside GL_COMPILE");
        DisplayListManager.glEndList();
        DisplayListManager.glCallList(LIST_ID);
        assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                "no client-array command is compiled, so replay records nothing");

        DisplayListManager.glNewList(LIST_ID, GL_COMPILE_AND_EXECUTE);
        GLSMVertexInput.glVertexAttribDivisor(-1, 1);
        assertRefused("glVertexAttribDivisor inside GL_COMPILE_AND_EXECUTE");
        DisplayListManager.glEndList();
        DisplayListManager.glCallList(LIST_ID);
        assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                "replaying the list does not record the refusal again");
        assertEquals(generation, GLStateManager.ctx().batchStateGeneration,
                "a refused index inside a list must not bump the batch generation");
    }
}
