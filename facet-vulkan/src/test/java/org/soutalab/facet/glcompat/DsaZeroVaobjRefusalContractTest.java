package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;
import java.nio.LongBuffer;
import java.util.Map;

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

    private final ExecutorAttribs savedExecutorAttribs = ExecutorAttribs.snapshot();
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
        // After the GLSM restore above, whose seat (and the valid-bound-VAO
        // test) also writes executor records: put the executor's attrib
        // record at location 15 back exactly as captured (removing any this
        // test created), so cleanup does not leave a phantom disabled
        // attrib behind on the bound VAO.
        try {
            savedExecutorAttribs.restore();
        } finally {
            DirectGlExecutor.EXECUTOR.getError();
        }
    }


    // Direct native-order buffers: a heap buffer has no native address, so
    // memAddress(heap) is a bogus small offset and a valid getter writing
    // through it segfaults the JVM instead of answering.
    private static IntBuffer directInt() {
        return ByteBuffer.allocateDirect(Integer.BYTES)
                .order(ByteOrder.nativeOrder()).asIntBuffer();
    }

    private static LongBuffer directLong() {
        return ByteBuffer.allocateDirect(Long.BYTES)
                .order(ByteOrder.nativeOrder()).asLongBuffer();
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

            final IntBuffer params = directInt();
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

            final LongBuffer params64 = directLong();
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
        final IntBuffer params = directInt();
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

        final IntBuffer params = directInt();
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

    /**
     * Snapshot of the executor's bound-VAO attrib record at location 15,
     * taken by reflection because the records are package-private to the
     * backend. The valid-bound-VAO test and cleanup write this record (the
     * enable seat re-points, then enables/disables through the executor),
     * so cleanup restores every field exactly and removes a record this
     * test created where none stood before. Mirrors the sibling
     * VertexAttribArrayIndexRefusalContractTest snapshot, scoped to the
     * location touched. The assembler's attribsVersion is left bumped: it
     * only keys a resolved-layout cache, and a bump invalidates rather
     * than stale-serves.
     */
    private static final class ExecutorAttribs {
        private static final String[] FIELDS = {
            "enabled", "integer", "buffer", "size", "type", "normalized",
            "stride", "offset", "divisor", "bindingIndex"
        };
        private static final int[] LOCATIONS = {15};

        private final Map<Integer, Object> vertexArrays;
        private final int boundVertexArray;
        private final Object[][] values;

        private ExecutorAttribs(Map<Integer, Object> vertexArrays, int boundVertexArray,
                                Object[][] values) {
            this.vertexArrays = vertexArrays;
            this.boundVertexArray = boundVertexArray;
            this.values = values;
        }

        @SuppressWarnings("unchecked")
        static ExecutorAttribs snapshot() {
            try {
                final Object runtime = field(DirectGlExecutor.EXECUTOR, "runtime");
                final Object assembler = field(runtime, "drawAssembler");
                final int bound = (Integer) field(assembler, "boundVertexArray");
                final Map<Integer, Object> vertexArrays =
                        (Map<Integer, Object>) field(assembler, "vertexArrays");
                final Object vao = vertexArrays.get(bound);
                final Map<Integer, Object> attribs = vao == null ? null
                        : (Map<Integer, Object>) field(vao, "attribs");
                final Object[][] values = new Object[LOCATIONS.length][];
                for (int i = 0; i < LOCATIONS.length; i++) {
                    final Object attrib = attribs == null ? null : attribs.get(LOCATIONS[i]);
                    if (attrib != null) {
                        values[i] = new Object[FIELDS.length];
                        for (int f = 0; f < FIELDS.length; f++) {
                            values[i][f] = field(attrib, FIELDS[f]);
                        }
                    }
                }
                return new ExecutorAttribs(vertexArrays, bound, values);
            } catch (ReflectiveOperationException e) {
                throw new AssertionError("could not snapshot executor attrib records", e);
            }
        }

        @SuppressWarnings("unchecked")
        void restore() {
            try {
                // Re-resolve: the bound VAO's record may not have existed
                // at snapshot time and been created by the test's writes.
                final Object vao = vertexArrays.get(boundVertexArray);
                final Map<Integer, Object> attribs = vao == null ? null
                        : (Map<Integer, Object>) field(vao, "attribs");
                for (int i = 0; i < LOCATIONS.length; i++) {
                    if (values[i] == null) {
                        // No record stood here before; remove any the test made.
                        if (attribs != null) attribs.remove(LOCATIONS[i]);
                        continue;
                    }
                    final Object attrib = attribs.get(LOCATIONS[i]);
                    if (attrib == null) {
                        throw new AssertionError(
                                "executor attrib record at location " + LOCATIONS[i] + " vanished");
                    }
                    for (int f = 0; f < FIELDS.length; f++) {
                        setField(attrib, FIELDS[f], values[i][f]);
                    }
                }
            } catch (ReflectiveOperationException e) {
                throw new AssertionError("could not restore executor attrib records", e);
            }
        }

        private static Object field(Object target, String name) throws ReflectiveOperationException {
            final Field field = target.getClass().getDeclaredField(name);
            field.setAccessible(true);
            return field.get(target);
        }

        private static void setField(Object target, String name, Object value)
                throws ReflectiveOperationException {
            final Field field = target.getClass().getDeclaredField(name);
            field.setAccessible(true);
            field.set(target, value);
        }
    }
}
