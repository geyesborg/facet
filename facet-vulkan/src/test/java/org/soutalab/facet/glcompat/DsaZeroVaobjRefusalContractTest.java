package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.IntBuffer;
import java.nio.LongBuffer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.system.MemoryUtil;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;

/**
 * A DSA vertex-array call naming vaobj 0 records
 * {@code GL_INVALID_OPERATION} and moves nothing. Zero is the default VAO
 * for binding, but ARB_direct_state_access requires a generated VAO name
 * for every named-object spelling; the seat used to warn and return with
 * {@code glGetError} reporting {@code GL_NO_ERROR}, the int getters still
 * wrote 0 into the caller's buffer, and the exit capture was rejected
 * first. The guard now runs before all of that, on every spelling
 * (including the LFormat / binding-divisor / indexed-64 seats that bypass
 * {@code withVertexArray}). An out-of-range attrib index still records
 * {@code GL_INVALID_VALUE} first, as the sibling index test pins. DSA
 * state is not compiled into a display list here (a valid call executes
 * at once), so a refusal inside {@code GL_COMPILE} errors at once and
 * replay records nothing; a valid call on the bound VAO still lands.
 */
final class DsaZeroVaobjRefusalContractTest {

    private static final int GL_COMPILE = 0x1300;
    private static final int GL_COMPILE_AND_EXECUTE = 0x1301;
    private static final int GL_ELEMENT_ARRAY_BUFFER_BINDING = 0x8895;
    private static final int GL_VERTEX_ATTRIB_ARRAY_ENABLED = 0x8622;
    private static final int SENTINEL = 780262;
    // Id no other test in this module compiles, so the shared static cache cannot collide.
    private static final int LIST_ID = 780262;

    private final boolean savedBypassCache = GLStateManager.BYPASS_CACHE;
    private final boolean savedEnabled15 = GLStateManager.ctx().vaos.isAttribEnabled(15);

    /**
     * The enable seat writes through {@code ctx().vaos}, whose current
     * attrib array is null until {@code init} runs, so on a fresh JVM
     * cleanup and the valid-call test NPE. Same guard the sibling
     * vertex-attrib index test uses.
     */
    @BeforeEach
    void ensureVaoManagerInitialized() {
        final GLContextState ctx = GLStateManager.ctx();
        if (ctx.defaultVAO == 0) {
            ctx.defaultVAO = DirectGlExecutor.EXECUTOR.genVertexArrays();
        }
        if (!ctx.vaos.isInitialized()) {
            ctx.boundVAO = ctx.defaultVAO;
            ctx.vaos.init(ctx.defaultVAO);
        }
    }

    @AfterEach
    void cleanup() {
        DisplayListManager.glDeleteLists(LIST_ID, 1);
        DisplayListManager.abortIfLeaked();
        GLStateManager.BYPASS_CACHE = savedBypassCache;
        if (savedEnabled15) GLSMVertexInput.glEnableVertexAttribArray(15);
        else GLSMVertexInput.glDisableVertexAttribArray(15);
        DirectGlExecutor.EXECUTOR.getError();
    }

    private void assertRefused(String spelling) {
        assertEquals(GL11.GL_INVALID_OPERATION, DirectGlExecutor.EXECUTOR.getError(),
                spelling + " on vaobj 0 records GL_INVALID_OPERATION");
    }

    private void assertNoError(String spelling) {
        assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                spelling + " records no error");
    }

    @Test
    void zeroVaobjRecordsInvalidOperationAndMovesNothingInBothCacheModes() {
        for (boolean bypass : new boolean[] {false, true}) {
            GLStateManager.BYPASS_CACHE = bypass;
            DirectGlExecutor.EXECUTOR.getError();
            final int generation = GLStateManager.ctx().batchStateGeneration;
            final int bound = GLStateManager.ctx().boundVAO;
            final int boundEbo = GLStateManager.ctx().vaos.boundEBO;
            final boolean enabled15 = GLStateManager.ctx().vaos.isAttribEnabled(15);
            final String mode = " (BYPASS_CACHE=" + bypass + ")";

            GLSMVertexInput.glEnableVertexArrayAttrib(0, 15);
            assertRefused("glEnableVertexArrayAttrib" + mode);
            GLSMVertexInput.glDisableVertexArrayAttrib(0, 15);
            assertRefused("glDisableVertexArrayAttrib" + mode);
            GLSMVertexInput.glVertexArrayElementBuffer(0, SENTINEL);
            assertRefused("glVertexArrayElementBuffer" + mode);
            GLSMVertexInput.glVertexArrayAttribFormat(0, 15, 3, GL11.GL_FLOAT, false, 0);
            assertRefused("glVertexArrayAttribFormat" + mode);
            GLSMVertexInput.glVertexArrayAttribIFormat(0, 15, 3, GL11.GL_INT, 0);
            assertRefused("glVertexArrayAttribIFormat" + mode);
            GLSMVertexInput.glVertexArrayAttribLFormat(0, 15, 3, GL11.GL_DOUBLE, 0);
            assertRefused("glVertexArrayAttribLFormat" + mode);
            GLSMVertexInput.glVertexArrayAttribBinding(0, 15, 0);
            assertRefused("glVertexArrayAttribBinding" + mode);
            GLSMVertexInput.glVertexArrayBindingDivisor(0, 0, 1);
            assertRefused("glVertexArrayBindingDivisor" + mode);
            GLSMVertexInput.glVertexArrayVertexBuffer(0, 0, SENTINEL, 0L, 16);
            assertRefused("glVertexArrayVertexBuffer" + mode);

            final IntBuffer params = IntBuffer.allocate(1);
            params.put(0, SENTINEL);
            GLSMVertexInput.glGetVertexArrayiv(0, GL_ELEMENT_ARRAY_BUFFER_BINDING,
                    MemoryUtil.memAddress(params));
            assertRefused("glGetVertexArrayiv" + mode);
            assertEquals(SENTINEL, params.get(0),
                    "a refused glGetVertexArrayiv writes nothing" + mode);
            GLSMVertexInput.glGetVertexArrayIndexediv(0, 15, GL_VERTEX_ATTRIB_ARRAY_ENABLED,
                    MemoryUtil.memAddress(params));
            assertRefused("glGetVertexArrayIndexediv" + mode);
            assertEquals(SENTINEL, params.get(0),
                    "a refused glGetVertexArrayIndexediv writes nothing" + mode);
            GLSMVertexInput.glGetVertexArrayiv(0, GL_ELEMENT_ARRAY_BUFFER_BINDING, 0L);
            assertRefused("glGetVertexArrayiv with no buffer" + mode);

            final LongBuffer params64 = LongBuffer.allocate(1);
            params64.put(0, SENTINEL);
            GLSMVertexInput.glGetVertexArrayIndexed64iv(0, 15, GL_VERTEX_ATTRIB_ARRAY_ENABLED,
                    MemoryUtil.memAddress(params64));
            assertRefused("glGetVertexArrayIndexed64iv" + mode);
            assertEquals(SENTINEL, params64.get(0),
                    "a refused glGetVertexArrayIndexed64iv writes nothing" + mode);

            // The index guard still answers first for a doubly-invalid call.
            GLSMVertexInput.glEnableVertexArrayAttrib(0, 16);
            assertEquals(GL11.GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                    "an out-of-range index on vaobj 0 still records GL_INVALID_VALUE" + mode);

            assertEquals(bound, GLStateManager.ctx().boundVAO,
                    "a refused DSA call must not move the VAO binding" + mode);
            assertEquals(boundEbo, GLStateManager.ctx().vaos.boundEBO,
                    "a refused DSA call must not move the element buffer" + mode);
            assertEquals(enabled15, GLStateManager.ctx().vaos.isAttribEnabled(15),
                    "a refused DSA call must not move location 15's enable" + mode);
            assertEquals(generation, GLStateManager.ctx().batchStateGeneration,
                    "a refused DSA call must not bump the batch generation" + mode);
            assertNoError("the recorded error is read-and-clear" + mode);
        }
    }

    @Test
    void refusalInsideDisplayListCompileErrorsAtOnce() {
        DirectGlExecutor.EXECUTOR.getError();
        final int generation = GLStateManager.ctx().batchStateGeneration;

        DisplayListManager.glNewList(LIST_ID, GL_COMPILE);
        GLSMVertexInput.glEnableVertexArrayAttrib(0, 15);
        assertRefused("glEnableVertexArrayAttrib inside GL_COMPILE");
        final IntBuffer params = IntBuffer.allocate(1);
        params.put(0, SENTINEL);
        GLSMVertexInput.glGetVertexArrayiv(0, GL_ELEMENT_ARRAY_BUFFER_BINDING,
                MemoryUtil.memAddress(params));
        assertRefused("glGetVertexArrayiv inside GL_COMPILE");
        assertEquals(SENTINEL, params.get(0),
                "a refused getter inside GL_COMPILE writes nothing");
        DisplayListManager.glEndList();
        DisplayListManager.glCallList(LIST_ID);
        assertNoError("replaying the list");

        DisplayListManager.glNewList(LIST_ID, GL_COMPILE_AND_EXECUTE);
        GLSMVertexInput.glVertexArrayElementBuffer(0, SENTINEL);
        assertRefused("glVertexArrayElementBuffer inside GL_COMPILE_AND_EXECUTE");
        DisplayListManager.glEndList();
        DisplayListManager.glCallList(LIST_ID);
        assertNoError("replaying the compile-and-execute list");
        assertEquals(generation, GLStateManager.ctx().batchStateGeneration,
                "a refused DSA call inside a list must not bump the batch generation");
    }

    @Test
    void validBoundVaobjStillLands() {
        DirectGlExecutor.EXECUTOR.getError();
        final int bound = GLStateManager.ctx().boundVAO;
        assertTrue(bound != 0, "the bound VAO is a generated name");

        GLSMVertexInput.glEnableVertexArrayAttrib(bound, 15);
        assertNoError("glEnableVertexArrayAttrib on the bound VAO");
        assertTrue(GLStateManager.ctx().vaos.isAttribEnabled(15),
                "enabling location 15 through the DSA spelling lands");

        final IntBuffer params = IntBuffer.allocate(1);
        params.put(0, SENTINEL);
        GLSMVertexInput.glGetVertexArrayIndexediv(bound, 15, GL_VERTEX_ATTRIB_ARRAY_ENABLED,
                MemoryUtil.memAddress(params));
        assertNoError("glGetVertexArrayIndexediv on the bound VAO");
        assertEquals(1, params.get(0),
                "the indexed getter answers the enabled location");

        GLSMVertexInput.glDisableVertexArrayAttrib(bound, 15);
        assertNoError("glDisableVertexArrayAttrib on the bound VAO");
        assertFalse(GLStateManager.ctx().vaos.isAttribEnabled(15),
                "disabling location 15 through the DSA spelling lands");
    }
}
