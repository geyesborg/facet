package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.Arrays;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;
import org.soutalab.facet.glcompat.ffp.ShaderManager;
import org.soutalab.facet.glcompat.ffp.VAOManager;

/**
 * A refused {@code glInterleavedArrays} records its GL error: an undefined
 * format is {@code GL_INVALID_ENUM} and a negative stride is
 * {@code GL_INVALID_VALUE}, with every client array left standing. The seat
 * used to return silently for an undefined format (and only after the
 * shader-active gate), and to install the pointers for a negative stride,
 * so {@code glGetError} reported {@code GL_NO_ERROR} either way. All
 * fourteen defined formats stay valid. Client-array state is not compiled
 * into a display list, so a refusal inside {@code GL_COMPILE} errors at
 * call time and replay records nothing.
 */
final class InterleavedArraysRefusalErrorContractTest {

    private static final int GL_COMPILE = 0x1300;
    private static final int GL_COMPILE_AND_EXECUTE = 0x1301;
    // Id no other test in this module compiles, so the shared static cache cannot collide.
    private static final int LIST_ID = 780263;
    private static final int[] SLOTS = {
        VAOManager.CONV_POSITION, VAOManager.CONV_NORMAL, VAOManager.CONV_COLOR, VAOManager.CONV_TEX0
    };

    private final boolean savedShaderActive = ShaderManager.getInstance().isActive();
    private final ExecutorAttribs savedExecutorAttribs = ExecutorAttribs.snapshot();
    private final boolean savedBypassCache = GLStateManager.BYPASS_CACHE;
    private final int savedClientActiveUnit = GLStateManager.ctx().clientActiveTextureUnit;
    private final int savedVertexFlags = ShaderManager.getInstance().getCurrentVertexFlags();
    private final boolean[] savedEnabled = snapshotEnabled();
    private final long[][] savedFields = snapshotFields();
    private final ByteBuffer[] savedPointers = snapshotPointers();

    private static boolean[] snapshotEnabled() {
        final boolean[] enabled = new boolean[VAOManager.CONV_COUNT];
        for (int conv = 0; conv < enabled.length; conv++) {
            enabled[conv] = GLStateManager.ctx().vaos.isConventionalEnabled(conv);
        }
        return enabled;
    }

    /** One row per seeded slot; a slot that does not exist yet reads as all -1. */
    private static long[][] snapshotFields() {
        final long[][] fields = new long[SLOTS.length][];
        for (int i = 0; i < SLOTS.length; i++) {
            final VAOManager.Attrib a = GLStateManager.ctx().vaos.conventional(SLOTS[i]);
            fields[i] = a == null ? new long[] {-1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1}
                    : new long[] {a.size, a.type, a.stride, a.offset, a.vboId, a.divisor,
                            a.enabled ? 1 : 0, a.normalized ? 1 : 0, a.integer ? 1 : 0,
                            a.clientAddress, a.genericPointer ? 1 : 0};
        }
        return fields;
    }

    private static ByteBuffer[] snapshotPointers() {
        final ByteBuffer[] pointers = new ByteBuffer[SLOTS.length];
        for (int i = 0; i < SLOTS.length; i++) {
            final VAOManager.Attrib a = GLStateManager.ctx().vaos.conventional(SLOTS[i]);
            pointers[i] = a == null ? null : a.clientPointer;
        }
        return pointers.clone();
    }

    /**
     * Seeding conventional slots needs an initialized VAO manager: the first
     * conventional slot clones the current attrib array, which is null until
     * {@code init} runs, so a test order where no earlier test initialized it
     * (or a deleted bound VAO cleared it) failed in setup. Same guard the
     * other VAO-touching contract tests use; the snapshots above are taken
     * before this, so cleanup still restores the pre-test enabled bits and
     * slot fields (all-clear defaults when nothing was initialized).
     */
    @BeforeEach
    void ensureVaoManagerInitialized() throws Exception {
        // Pin the shader-active gate open: a defined format returns at that
        // gate when the FFP shader manager is inactive, so without the pin
        // the valid-format coverage below depends on whether an earlier
        // test in the shared JVM happened to leave it active. The captured
        // value is restored in cleanup. Reflection because activate() would
        // also compile/upload an FFP variant, which this seat never draws.
        setShaderActive(true);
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
        GLStateManager.ctx().clientActiveTextureUnit = savedClientActiveUnit;
        for (int conv = 0; conv < savedEnabled.length; conv++) {
            GLStateManager.ctx().vaos.applyConventionalEnabled(conv, savedEnabled[conv]);
        }
        for (int i = 0; i < SLOTS.length; i++) {
            final VAOManager.Attrib a = GLStateManager.ctx().vaos.conventional(SLOTS[i]);
            if (a == null) continue;
            final long[] f = savedFields[i];
            // A slot seeded by this test did not exist before it; restore it
            // to the empty defaults rather than the seeded values.
            a.size = f[0] < 0 ? 0 : (int) f[0];
            a.type = f[1] < 0 ? 0 : (int) f[1];
            a.stride = f[2] < 0 ? 0 : (int) f[2];
            a.offset = f[3] < 0 ? 0 : f[3];
            a.vboId = f[4] < 0 ? 0 : (int) f[4];
            a.divisor = f[5] < 0 ? 0 : (int) f[5];
            a.enabled = f[6] > 0;
            a.normalized = f[7] > 0;
            a.integer = f[8] > 0;
            a.clientAddress = f[9] < 0 ? 0 : f[9];
            a.genericPointer = f[10] > 0;
            a.clientPointer = savedPointers[i];
        }
        ShaderManager.getInstance().setCurrentVertexFlags(savedVertexFlags);
        // After the VAO restore above, whose enable re-points also write
        // executor records: put the executor's per-VAO attrib records for
        // every mapped conventional location back exactly as captured
        // (removing any this test created), then restore the gate.
        try {
            savedExecutorAttribs.restore();
        } finally {
            try {
                setShaderActive(savedShaderActive);
            } catch (ReflectiveOperationException e) {
                throw new AssertionError("could not restore ShaderManager.active", e);
            }
        }
        DirectGlExecutor.EXECUTOR.getError();
    }

    /** Distinct standing state a refusal must not move. */
    private void seedArrays() {
        GLStateManager.ctx().clientActiveTextureUnit = 0;
        GLStateManager.ctx().vaos.applyConventionalEnabled(VAOManager.CONV_POSITION, true);
        GLStateManager.ctx().vaos.applyConventionalEnabled(VAOManager.CONV_NORMAL, false);
        GLStateManager.ctx().vaos.applyConventionalEnabled(VAOManager.CONV_COLOR, true);
        GLStateManager.ctx().vaos.applyConventionalEnabled(VAOManager.CONV_TEX0, false);
        for (int i = 0; i < SLOTS.length; i++) {
            final VAOManager.Attrib a = GLStateManager.ctx().vaos.conventional(SLOTS[i]);
            a.size = 2 + i;
            a.type = GL11.GL_FLOAT;
            a.stride = 40 + i;
            a.offset = 100 + i;
        }
        DirectGlExecutor.EXECUTOR.getError();
    }

    private void assertArraysStanding(String where) {
        final VAOManager vaos = GLStateManager.ctx().vaos;
        assertEquals(true, vaos.isConventionalEnabled(VAOManager.CONV_POSITION), where + ": position enabled");
        assertEquals(false, vaos.isConventionalEnabled(VAOManager.CONV_NORMAL), where + ": normal enabled");
        assertEquals(true, vaos.isConventionalEnabled(VAOManager.CONV_COLOR), where + ": colour enabled");
        assertEquals(false, vaos.isConventionalEnabled(VAOManager.CONV_TEX0), where + ": texcoord enabled");
        for (int i = 0; i < SLOTS.length; i++) {
            final VAOManager.Attrib a = vaos.conventional(SLOTS[i]);
            assertEquals(2 + i, a.size, where + ": slot " + SLOTS[i] + " size");
            assertEquals(GL11.GL_FLOAT, a.type, where + ": slot " + SLOTS[i] + " type");
            assertEquals(40 + i, a.stride, where + ": slot " + SLOTS[i] + " stride");
            assertEquals(100 + i, a.offset, where + ": slot " + SLOTS[i] + " offset");
        }
    }

    @Test
    void undefinedFormatsAndNegativeStridesRecordTheirErrorsInBothCacheModes() {
        for (boolean bypass : new boolean[] {false, true}) {
            GLStateManager.BYPASS_CACHE = bypass;
            seedArrays();

            for (int format : new int[] {0, -1, Integer.MIN_VALUE, GL11.GL_VERTEX_ARRAY,
                    GL11.GL_T4F_C4F_N3F_V4F + 1}) {
                GLSMVertexInput.glInterleavedArrays(format, 0, 0L);
                assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                        "undefined format " + format + " records GL_INVALID_ENUM"
                                + " (BYPASS_CACHE=" + bypass + ")");
                assertArraysStanding("refused format " + format);
            }
            for (int stride : new int[] {-1, Integer.MIN_VALUE}) {
                GLSMVertexInput.glInterleavedArrays(GL11.GL_V3F, stride, 0L);
                assertEquals(GL11.GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                        "negative stride " + stride + " records GL_INVALID_VALUE"
                                + " (BYPASS_CACHE=" + bypass + ")");
                assertArraysStanding("refused stride " + stride);
            }
            // Wrong in both ways: the format refusal answers first.
            GLSMVertexInput.glInterleavedArrays(0, -1, 0L);
            assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "undefined format with a negative stride records GL_INVALID_ENUM");
            assertArraysStanding("refused format and stride");
            // The buffer spelling converges on the same seat.
            GLSMVertexInput.glInterleavedArrays(0, 0, ByteBuffer.allocateDirect(64));
            assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "buffer spelling with an undefined format records GL_INVALID_ENUM");
            assertArraysStanding("refused buffer spelling");
            assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                    "the recorded error is read-and-clear");
        }
    }

    @Test
    void everyDefinedFormatStaysValid() {
        seedArrays();
        for (int format : new int[] {GL11.GL_V2F, GL11.GL_V3F, GL11.GL_C4UB_V2F, GL11.GL_C4UB_V3F,
                GL11.GL_C3F_V3F, GL11.GL_N3F_V3F, GL11.GL_C4F_N3F_V3F, GL11.GL_T2F_V3F, GL11.GL_T4F_V4F,
                GL11.GL_T2F_C4UB_V3F, GL11.GL_T2F_C3F_V3F, GL11.GL_T2F_N3F_V3F,
                GL11.GL_T2F_C4F_N3F_V3F, GL11.GL_T4F_C4F_N3F_V4F}) {
            GLSMVertexInput.glInterleavedArrays(format, 0, 0L);
            assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                    "defined format 0x" + Integer.toHexString(format) + " records no error");
            GLSMVertexInput.glInterleavedArrays(format, 64, 0L);
            assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                    "defined format 0x" + Integer.toHexString(format) + " with a stride records no error");
        }
        // The last call (GL_T4F_C4F_N3F_V4F, stride 64) must have landed,
        // not returned at the shader-active gate: texcoord at offset 0,
        // colour at 16, normal at 32, position at 44, all enabled. The
        // seeded values (sizes 2..5, strides 40..43, offsets 100..103)
        // differ from every one of these, so a gate return fails here.
        assertLanded(VAOManager.CONV_TEX0, 4, 0);
        assertLanded(VAOManager.CONV_COLOR, 4, 16);
        assertLanded(VAOManager.CONV_NORMAL, 3, 32);
        assertLanded(VAOManager.CONV_POSITION, 4, 44);
    }

    private void assertLanded(int conv, int size, long offset) {
        final VAOManager vaos = GLStateManager.ctx().vaos;
        assertEquals(true, vaos.isConventionalEnabled(conv), "slot " + conv + " enabled");
        final VAOManager.Attrib a = vaos.conventional(conv);
        assertEquals(size, a.size, "slot " + conv + " size");
        assertEquals(GL11.GL_FLOAT, a.type, "slot " + conv + " type");
        assertEquals(64, a.stride, "slot " + conv + " stride");
        assertEquals(offset, a.offset, "slot " + conv + " offset");
    }

    /**
     * Cleanup re-applies the saved enable for every conventional slot, and
     * {@code applyConventionalEnabled} writes the executor record at each
     * mapped location — including the secondary UV locations 3, 5 and 6,
     * which no seeded slot uses. The executor snapshot must therefore
     * cover every mapped location, not only the seeded slots': flip each
     * mapped location's enabled bit, restore, and the original bit (or
     * absence, which reads disabled) must be back.
     */
    @Test
    void executorSnapshotRestoresEveryMappedConventionalLocation() {
        final int[] locations = new int[VAOManager.CONV_COUNT];
        int count = 0;
        for (int conv = 0; conv < VAOManager.CONV_COUNT; conv++) {
            final int location = VAOManager.conventionalLocation(conv);
            if (location < 0) continue;
            boolean seen = false;
            for (int i = 0; i < count; i++) seen |= locations[i] == location;
            if (!seen) locations[count++] = location;
        }
        final boolean[] enabledBefore = new boolean[count];
        for (int i = 0; i < count; i++) enabledBefore[i] = executorEnabled(locations[i]);
        final ExecutorAttribs snapshot = ExecutorAttribs.snapshot();
        for (int i = 0; i < count; i++) {
            if (enabledBefore[i]) {
                DirectGlExecutor.EXECUTOR.disableVertexAttribArray(locations[i]);
            } else {
                DirectGlExecutor.EXECUTOR.enableVertexAttribArray(locations[i]);
            }
        }
        snapshot.restore();
        for (int i = 0; i < count; i++) {
            assertEquals(enabledBefore[i], executorEnabled(locations[i]),
                    "executor enabled bit at mapped location " + locations[i] + " restored");
        }
    }

    private static boolean executorEnabled(int location) {
        final IntBuffer params = IntBuffer.allocate(1);
        // GL_VERTEX_ATTRIB_ARRAY_ENABLED
        DirectGlExecutor.EXECUTOR.getVertexAttribi(location, 0x8622, params);
        return params.get(0) != 0;
    }

    private static void setShaderActive(boolean active) throws ReflectiveOperationException {
        final Field field = ShaderManager.class.getDeclaredField("active");
        field.setAccessible(true);
        field.setBoolean(ShaderManager.getInstance(), active);
    }

    /**
     * Snapshot of the executor's per-VAO attrib records at every mapped
     * conventional location (derived from {@code VAOManager.CONV_COUNT},
     * so the secondary UV locations cleanup's enable loop writes are
     * covered alongside the seeded slots), taken by reflection because
     * the records are package-private to the backend and no query seat
     * exposes the offset
     * or integer flag. A defined format writes these records through
     * {@code EXECUTOR.vertexAttribPointer} (and the enable re-points), so
     * cleanup restores every field exactly and removes a record this test
     * created where none stood before. The assembler's attribsVersion is
     * left bumped: it only keys a resolved-layout cache, and a bump
     * invalidates rather than stale-serves.
     */
    private static final class ExecutorAttribs {
        private static final String[] FIELDS = {
            "enabled", "integer", "buffer", "size", "type", "normalized",
            "stride", "offset", "divisor", "bindingIndex"
        };

        private final Map<Integer, Object> vertexArrays;
        private final int boundVertexArray;
        private final int[] locations;
        private final Object[][] values;

        private ExecutorAttribs(Map<Integer, Object> vertexArrays, int boundVertexArray,
                                int[] locations, Object[][] values) {
            this.vertexArrays = vertexArrays;
            this.boundVertexArray = boundVertexArray;
            this.locations = locations;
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
                final int[] mapped = new int[VAOManager.CONV_COUNT];
                int count = 0;
                for (int conv = 0; conv < VAOManager.CONV_COUNT; conv++) {
                    final int location = VAOManager.conventionalLocation(conv);
                    if (location < 0) continue;
                    boolean seen = false;
                    for (int i = 0; i < count; i++) seen |= mapped[i] == location;
                    if (!seen) mapped[count++] = location;
                }
                final int[] locations = Arrays.copyOf(mapped, count);
                final Object[][] values = new Object[count][];
                for (int i = 0; i < count; i++) {
                    final Object attrib = attribs == null ? null : attribs.get(locations[i]);
                    if (attrib != null) {
                        values[i] = new Object[FIELDS.length];
                        for (int f = 0; f < FIELDS.length; f++) {
                            values[i][f] = field(attrib, FIELDS[f]);
                        }
                    }
                }
                return new ExecutorAttribs(vertexArrays, bound, locations, values);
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
                for (int i = 0; i < locations.length; i++) {
                    if (locations[i] < 0) continue;
                    if (values[i] == null) {
                        // No record stood here before; remove any the test made.
                        if (attribs != null) attribs.remove(locations[i]);
                        continue;
                    }
                    Object attrib = attribs.get(locations[i]);
                    if (attrib == null) {
                        // Removed under the test: recreate the record type
                        // from a surviving sibling is impossible, so fail
                        // loudly rather than leave the views disagreeing.
                        throw new AssertionError(
                                "executor attrib record at location " + locations[i] + " vanished");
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

    @Test
    void refusalInsideDisplayListCompileErrorsAtCallTimeAndReplayIsSilent() {
        seedArrays();

        DisplayListManager.glNewList(LIST_ID, GL_COMPILE);
        GLSMVertexInput.glInterleavedArrays(0, 0, 0L);
        assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                "client-array state is not compiled, so GL_COMPILE still errors at call time");
        DisplayListManager.glEndList();
        DisplayListManager.glCallList(LIST_ID);
        assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                "no interleaved command is compiled, so replay records nothing");
        assertArraysStanding("compile refusal");

        DisplayListManager.glNewList(LIST_ID, GL_COMPILE_AND_EXECUTE);
        GLSMVertexInput.glInterleavedArrays(GL11.GL_V3F, -1, 0L);
        assertEquals(GL11.GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                "COMPILE_AND_EXECUTE records the refusal error at once");
        DisplayListManager.glEndList();
        DisplayListManager.glCallList(LIST_ID);
        assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                "replaying the list does not record the refusal again");
        assertArraysStanding("compile-and-execute refusal");
    }
}
