package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.ByteBuffer;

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
