package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.nio.IntBuffer;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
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
 * same seat, the DSA spellings refuse before {@code withVertexArray} (whose
 * vaobj == 0 and recording-an-unbound-VAO early returns dropped the refusal
 * silently), and client-array state has no display-list command here (a valid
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

    private final ExecutorAttribs savedExecutorAttribs = ExecutorAttribs.snapshot();
    private final boolean savedBypassCache = GLStateManager.BYPASS_CACHE;
    private final boolean savedEnabled0 = GLStateManager.ctx().vaos.isAttribEnabled(0);
    private final boolean savedEnabled15 = GLStateManager.ctx().vaos.isAttribEnabled(15);
    private final int savedDivisor15 = attribIv(15, GL_VERTEX_ATTRIB_ARRAY_DIVISOR);

    private static int attribIv(int index, int pname) {
        final IntBuffer params = IntBuffer.allocate(1);
        DirectGlExecutor.EXECUTOR.getVertexAttribi(index, pname, params);
        return params.get(0);
    }

    /**
     * The enable/disable/divisor seats write through {@code ctx().vaos},
     * whose current attrib array is null until {@code init} runs, so on a
     * fresh JVM (or after a deleted bound VAO cleared it) cleanup and the
     * boundary test NPE. Same guard the sibling InterleavedArrays test
     * uses; the snapshots above are taken before this, so cleanup still
     * restores the pre-test enabled bits and divisor.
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
        // Put the two boundary locations this test touched back as found.
        if (savedEnabled0) GLSMVertexInput.glEnableVertexAttribArray(0);
        else GLSMVertexInput.glDisableVertexAttribArray(0);
        if (savedEnabled15) GLSMVertexInput.glEnableVertexAttribArray(15);
        else GLSMVertexInput.glDisableVertexAttribArray(15);
        GLSMVertexInput.glVertexAttribDivisor(15, savedDivisor15);
        // After the VAO restore above, whose seats also write executor
        // records: put the executor's attrib records at locations 0 and 15
        // back exactly as captured (removing any this test created), so
        // cleanup does not leave backend records behind.
        try {
            savedExecutorAttribs.restore();
        } finally {
            DirectGlExecutor.EXECUTOR.getError();
        }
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

    @Test
    void dsaRefusalsRecordInvalidValueBeforeWithVertexArray() {
        DirectGlExecutor.EXECUTOR.getError();
        final int generation = GLStateManager.ctx().batchStateGeneration;
        final boolean enabled0 = GLStateManager.ctx().vaos.isAttribEnabled(0);
        final boolean enabled15 = GLStateManager.ctx().vaos.isAttribEnabled(15);
        final int bound = GLStateManager.ctx().boundVAO;
        final int unbound = bound + 780254;

        // vaobj == 0 used to return silently before the guarded seat.
        GLSMVertexInput.glEnableVertexArrayAttrib(0, 16);
        assertRefused("glEnableVertexArrayAttrib vaobj 0");
        GLSMVertexInput.glDisableVertexArrayAttrib(0, -1);
        assertRefused("glDisableVertexArrayAttrib vaobj 0");

        // Recording with an unbound vaobj used to return silently too;
        // client-array state is not compiled, so the refusal errors at
        // once and replay records nothing.
        DisplayListManager.glNewList(LIST_ID, GL_COMPILE);
        GLSMVertexInput.glEnableVertexArrayAttrib(unbound, 16);
        assertRefused("glEnableVertexArrayAttrib unbound inside GL_COMPILE");
        GLSMVertexInput.glDisableVertexArrayAttrib(unbound, 16);
        assertRefused("glDisableVertexArrayAttrib unbound inside GL_COMPILE");
        GLSMVertexInput.glEnableVertexArrayAttrib(bound, -1);
        assertRefused("glEnableVertexArrayAttrib bound inside GL_COMPILE");
        DisplayListManager.glEndList();
        DisplayListManager.glCallList(LIST_ID);
        assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                "no client-array command is compiled, so replay records nothing");

        assertEquals(enabled0, GLStateManager.ctx().vaos.isAttribEnabled(0),
                "a refused DSA index must not move location 0's enable");
        assertEquals(enabled15, GLStateManager.ctx().vaos.isAttribEnabled(15),
                "a refused DSA index must not move location 15's enable");
        assertEquals(generation, GLStateManager.ctx().batchStateGeneration,
                "a refused DSA index must not bump the batch generation");
        assertEquals(bound, GLStateManager.ctx().boundVAO,
                "a refused DSA index must not move the VAO binding");

        // A valid DSA index on the bound VAO still lands.
        GLSMVertexInput.glEnableVertexArrayAttrib(bound, 15);
        assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                "a valid DSA index records no error");
        assertTrue(GLStateManager.ctx().vaos.isAttribEnabled(15),
                "enabling location 15 through the DSA spelling lands");
        GLSMVertexInput.glDisableVertexArrayAttrib(bound, 15);
        assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                "disabling location 15 through the DSA spelling records no error");
        assertFalse(GLStateManager.ctx().vaos.isAttribEnabled(15),
                "disabling location 15 through the DSA spelling lands");
    }

    /**
     * Snapshot of the executor's per-VAO attrib records at locations 0 and
     * 15, taken by reflection because the records are package-private to
     * the backend. The boundary test and cleanup write these records, so
     * cleanup restores every field exactly and removes a record this test
     * created where none stood before. Mirrors the sibling
     * InterleavedArrays test's snapshot, scoped to the locations touched.
     */
    private static final class ExecutorAttribs {
        private static final String[] FIELDS = {
            "enabled", "integer", "buffer", "size", "type", "normalized",
            "stride", "offset", "divisor", "bindingIndex"
        };
        private static final int[] LOCATIONS = {0, 15};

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
