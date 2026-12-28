package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;
import org.soutalab.facet.glcompat.capture.DirectGlCaptureEntry;
import org.soutalab.facet.glcompat.capture.GlFn;

/**
 * A refused {@code glClampColor} records its GL error: a target outside
 * {@code GL_CLAMP_VERTEX_COLOR}/{@code GL_CLAMP_FRAGMENT_COLOR}/
 * {@code GL_CLAMP_READ_COLOR}, or a mode outside {@code GL_TRUE}/
 * {@code GL_FALSE}/{@code GL_FIXED_ONLY}, is {@code GL_INVALID_ENUM} and
 * moves no recorded clamp mode, where the guard only returned silently so
 * {@code glGetError} reported {@code GL_NO_ERROR}. An undefined target with
 * a valid mode also bumped the batch-state generation before the switch
 * refused it; both enums are now validated before that bump. The call has a
 * display-list command, so compile-only records silently and replay records
 * the error, while compile-and-execute errors at once and again on replay.
 * The raw capture route converges on the same seat with no pre-check.
 */
final class ClampColorRefusalErrorContractTest {

    private static final int GL_CLAMP_VERTEX_COLOR = 0x891A;
    private static final int GL_CLAMP_FRAGMENT_COLOR = 0x891B;
    private static final int GL_CLAMP_READ_COLOR = 0x891C;
    private static final int GL_FIXED_ONLY = 0x891D;
    private static final int GL_TRUE = 1;
    private static final int GL_FALSE = 0;
    private static final int GL_COMPILE = 0x1300;
    private static final int GL_COMPILE_AND_EXECUTE = 0x1301;
    // Id no other test in this module compiles, so the shared static cache cannot collide.
    private static final int LIST_ID = 780261;

    private final int savedVertex = GLStateManager.ctx().clampVertexColor;
    private final int savedFragment = GLStateManager.ctx().clampFragmentColor;
    private final int savedRead = GLStateManager.ctx().clampReadColor;
    private final int savedGeneration = GLStateManager.ctx().batchStateGeneration;
    private final boolean savedBypassCache = GLStateManager.BYPASS_CACHE;

    @AfterEach
    void cleanup() {
        DisplayListManager.glDeleteLists(LIST_ID, 1);
        DisplayListManager.abortIfLeaked();
        GLStateManager.BYPASS_CACHE = savedBypassCache;
        final GLContextState ctx = GLStateManager.ctx();
        ctx.clampVertexColor = savedVertex;
        ctx.clampFragmentColor = savedFragment;
        ctx.clampReadColor = savedRead;
        ctx.batchStateGeneration = savedGeneration;
        DirectGlExecutor.EXECUTOR.getError();
    }

    private void seedModes() {
        // Drain any error an earlier test left on the shared executor; the
        // clean-state assertion below is about seeding defined modes.
        DirectGlExecutor.EXECUTOR.getError();
        GLSMRasterizer.glClampColor(GL_CLAMP_VERTEX_COLOR, GL_FALSE);
        GLSMRasterizer.glClampColor(GL_CLAMP_FRAGMENT_COLOR, GL_FIXED_ONLY);
        GLSMRasterizer.glClampColor(GL_CLAMP_READ_COLOR, GL_TRUE);
        assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                "seeding the defined targets/modes records no error");
    }

    private void assertModesStanding(String where) {
        // Read the owning seat directly, as cleanup does. The cached query
        // (GLSMQueries) and the capture query router answer these pnames from
        // ctx, but the BYPASS_CACHE query delegates to the executor tracker,
        // which has no clamp cases and returns 0, so querying here would fail
        // the bypass iteration on the query route, not on the refusal seat.
        final GLContextState ctx = GLStateManager.ctx();
        assertEquals(GL_FALSE, ctx.clampVertexColor,
                where + ": vertex clamp mode standing");
        assertEquals(GL_FIXED_ONLY, ctx.clampFragmentColor,
                where + ": fragment clamp mode standing");
        assertEquals(GL_TRUE, ctx.clampReadColor,
                where + ": read clamp mode standing");
    }

    @Test
    void undefinedTargetsAndModesRecordInvalidEnumInBothCacheModes() {
        for (boolean bypass : new boolean[] {false, true}) {
            GLStateManager.BYPASS_CACHE = bypass;
            seedModes();
            final int generation = GLStateManager.ctx().batchStateGeneration;

            for (int target : new int[] {0x8919, GL_FIXED_ONLY, 0, -1, Integer.MIN_VALUE}) {
                GLSMRasterizer.glClampColor(target, GL_TRUE);
                assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                        "undefined target " + target + " records GL_INVALID_ENUM"
                                + " (BYPASS_CACHE=" + bypass + ")");
                assertModesStanding("refused target " + target);
            }
            for (int target : new int[] {
                    GL_CLAMP_VERTEX_COLOR, GL_CLAMP_FRAGMENT_COLOR, GL_CLAMP_READ_COLOR}) {
                for (int mode : new int[] {2, -1, 0x891E, GL_CLAMP_VERTEX_COLOR}) {
                    GLSMRasterizer.glClampColor(target, mode);
                    assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                            "undefined mode " + mode + " for target " + target
                                    + " records GL_INVALID_ENUM (BYPASS_CACHE=" + bypass + ")");
                    assertModesStanding("refused mode " + mode);
                }
            }
            // Both enums undefined at once: still the one GL_INVALID_ENUM.
            GLSMRasterizer.glClampColor(0x8919, 2);
            assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "undefined target and mode together record GL_INVALID_ENUM");
            assertModesStanding("refused target and mode");
            assertEquals(generation, GLStateManager.ctx().batchStateGeneration,
                    "a refused call must not bump the batch-state generation");
            assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                    "the recorded error is read-and-clear");
        }
    }

    @Test
    void definedTargetsAndModesLandWithNoError() {
        seedModes();

        // Distinct from the seeded modes, so these assertions fail if a
        // valid-target write branch is a no-op.
        GLSMRasterizer.glClampColor(GL_CLAMP_VERTEX_COLOR, GL_FIXED_ONLY);
        GLSMRasterizer.glClampColor(GL_CLAMP_FRAGMENT_COLOR, GL_FALSE);
        GLSMRasterizer.glClampColor(GL_CLAMP_READ_COLOR, GL_FALSE);
        assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                "defined targets/modes record no error");
        final GLContextState ctx = GLStateManager.ctx();
        assertEquals(GL_FIXED_ONLY, ctx.clampVertexColor,
                "vertex clamp mode landed");
        assertEquals(GL_FALSE, ctx.clampFragmentColor,
                "fragment clamp mode landed");
        assertEquals(GL_FALSE, ctx.clampReadColor,
                "read clamp mode landed");
        // The cached query route answers the same seat; pin it with the cache
        // explicitly on (the bypass route does not answer clamp pnames).
        GLStateManager.BYPASS_CACHE = false;
        assertEquals(GL_FIXED_ONLY, GLSMQueries.glGetInteger(GL_CLAMP_VERTEX_COLOR),
                "cached query answers the vertex clamp mode");
        assertEquals(GL_FALSE, GLSMQueries.glGetInteger(GL_CLAMP_FRAGMENT_COLOR),
                "cached query answers the fragment clamp mode");
        assertEquals(GL_FALSE, GLSMQueries.glGetInteger(GL_CLAMP_READ_COLOR),
                "cached query answers the read clamp mode");
    }

    @Test
    void refusalInsideDisplayListCompileStaysSilentUntilReplay() {
        seedModes();
        final int generation = GLStateManager.ctx().batchStateGeneration;

        DisplayListManager.glNewList(LIST_ID, GL_COMPILE);
        GLSMRasterizer.glClampColor(0x8919, GL_TRUE);
        GLSMRasterizer.glClampColor(GL_CLAMP_READ_COLOR, 2);
        assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                "GL_COMPILE records no error at compile time");
        DisplayListManager.glEndList();
        assertModesStanding("compile refusal");
        assertEquals(generation, GLStateManager.ctx().batchStateGeneration,
                "compiling a refused call moves no generation");

        DisplayListManager.glCallList(LIST_ID);
        assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                "replay validates and records the refusal error");
        assertModesStanding("replayed refusal");
        assertEquals(generation, GLStateManager.ctx().batchStateGeneration,
                "replaying a refused call moves no generation");
    }

    @Test
    void refusalInsideCompileAndExecuteErrorsAtOnceAndAgainOnReplay() {
        seedModes();
        final int generation = GLStateManager.ctx().batchStateGeneration;

        DisplayListManager.glNewList(LIST_ID, GL_COMPILE_AND_EXECUTE);
        GLSMRasterizer.glClampColor(GL_CLAMP_VERTEX_COLOR, 2);
        assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                "COMPILE_AND_EXECUTE records the refusal error at once");
        DisplayListManager.glEndList();
        assertModesStanding("compile-and-execute refusal");

        DisplayListManager.glCallList(LIST_ID);
        assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                "replaying the list records the refusal error again");
        assertModesStanding("replayed compile-and-execute refusal");
        assertEquals(generation, GLStateManager.ctx().batchStateGeneration,
                "a refused call moves no generation in either record mode");
    }

    @Test
    void rawCaptureRouteRecordsTheSameRefusalError() throws Exception {
        seedModes();
        final int generation = GLStateManager.ctx().batchStateGeneration;
        final Object savedInstalled = installEntry();
        try {
            call("glClampColor", 0x8919, GL_TRUE);
            assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "raw capture route records GL_INVALID_ENUM for an undefined target");
            call("glClampColor", GL_CLAMP_READ_COLOR, 2);
            assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "raw capture route records GL_INVALID_ENUM for an undefined mode");
            assertModesStanding("raw capture refusal");
            assertEquals(generation, GLStateManager.ctx().batchStateGeneration,
                    "raw capture refusal moves no generation");
        } finally {
            restoreEntry(savedInstalled);
        }
    }

    // Same reflection harness as ProvokingClampSeatContractTest, restoring the
    // captured installed entry rather than assuming none was installed.
    private static Object installEntry() throws Exception {
        Field installed = DirectGlCaptureEntry.class.getDeclaredField("installed");
        installed.setAccessible(true);
        Object saved = installed.get(null);
        var ctor = DirectGlCaptureEntry.class.getDeclaredConstructor();
        ctor.setAccessible(true);
        installed.set(null, ctor.newInstance());
        return saved;
    }

    private static void restoreEntry(Object saved) throws Exception {
        Field installed = DirectGlCaptureEntry.class.getDeclaredField("installed");
        installed.setAccessible(true);
        installed.set(null, saved);
    }

    private static void call(String name, long... callArgs) throws Exception {
        Method dispatch = DirectGlCaptureEntry.class.getDeclaredMethod(
                "dispatchArgs", GlFn.class, long[].class);
        dispatch.setAccessible(true);
        long[] args = new long[16];
        System.arraycopy(callArgs, 0, args, 0, callArgs.length);
        dispatch.invoke(DirectGlCaptureEntry.installed(),
                DirectGlCaptureEntry.row(DirectGlCaptureEntry.ids().get(name)), args);
    }
}
