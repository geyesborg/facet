package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.DoubleBuffer;
import java.util.Arrays;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.system.MemoryUtil;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;
import org.soutalab.facet.glcompat.capture.DirectGlCaptureEntry;
import org.soutalab.facet.glcompat.capture.GlFn;
import org.soutalab.facet.glcompat.states.ClipPlaneState;

/**
 * A refused {@code glClipPlane}/{@code glGetClipPlane} records its GL error:
 * a plane outside {@code GL_CLIP_PLANE0}..{@code GL_CLIP_PLANE0+7} is
 * {@code GL_INVALID_ENUM}, and a short equation buffer or a component that
 * is not finite as a float is {@code GL_INVALID_VALUE}, where both seats
 * only returned silently (or threw {@code IndexOutOfBoundsException} from
 * the buffer read) so {@code glGetError} reported {@code GL_NO_ERROR}. The
 * setter records first, so compile-only records silently and replay records
 * the error, while compile-and-execute errors at once and again on replay;
 * the getter is an immediate query and errors even during
 * {@code GL_COMPILE}, writing nothing. The raw capture route converges on
 * the same seat, a null equation pointer included.
 */
final class GLSMClipPlaneRefusalContractTest {

    private static final int GL_CLIP_PLANE0 = 0x3000;
    private static final int GL_CLIP_PLANE7 = 0x3007;
    private static final int GL_COMPILE = 0x1300;
    private static final int GL_COMPILE_AND_EXECUTE = 0x1301;
    // Id no other test in this module compiles, so the shared static cache cannot collide.
    private static final int LIST_ID = 780296;

    private float[] savedEyePlanes;
    private int savedGeneration;
    private boolean savedBypassCache;

    @BeforeEach
    void snapshot() throws Exception {
        savedEyePlanes = eyePlanes().clone();
        savedGeneration = GLStateManager.ctx().clipPlaneGeneration;
        savedBypassCache = GLStateManager.BYPASS_CACHE;
    }

    @AfterEach
    void cleanup() throws Exception {
        DisplayListManager.glDeleteLists(LIST_ID, 1);
        DisplayListManager.abortIfLeaked();
        System.arraycopy(savedEyePlanes, 0, eyePlanes(), 0, savedEyePlanes.length);
        GLStateManager.ctx().clipPlaneGeneration = savedGeneration;
        GLStateManager.BYPASS_CACHE = savedBypassCache;
        DirectGlExecutor.EXECUTOR.getError();
    }

    private static float[] eyePlanes() throws Exception {
        Field field = ClipPlaneState.class.getDeclaredField("eyePlanes");
        field.setAccessible(true);
        return (float[]) field.get(GLStateManager.ctx().clipPlaneState);
    }

    private static DoubleBuffer equation(double a, double b, double c, double d) {
        DoubleBuffer buffer = DoubleBuffer.allocate(4);
        buffer.put(a).put(b).put(c).put(d).flip();
        return buffer;
    }

    /** Seeds plane 0 with a distinct equation; returns the stored eye planes and generation. */
    private float[] seedPlaneZero() throws Exception {
        DirectGlExecutor.EXECUTOR.getError();
        GLSMRasterizer.glClipPlane(GL_CLIP_PLANE0, equation(0.25, -0.5, 0.75, -1.0));
        assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                "seeding a defined plane records no error");
        return eyePlanes().clone();
    }

    private void assertStanding(float[] seeded, int generation, String where) throws Exception {
        assertArrayEquals(seeded, eyePlanes(), where + ": eye planes standing");
        assertEquals(generation, GLStateManager.ctx().clipPlaneGeneration,
                where + ": a refused call must not bump the clip-plane generation");
    }

    @Test
    void undefinedPlanesRecordInvalidEnumInBothCacheModes() throws Exception {
        for (boolean bypass : new boolean[] {false, true}) {
            GLStateManager.BYPASS_CACHE = bypass;
            float[] seeded = seedPlaneZero();
            int generation = GLStateManager.ctx().clipPlaneGeneration;

            for (int plane : new int[] {
                    GL_CLIP_PLANE0 - 1, GL_CLIP_PLANE7 + 1, 0, -1,
                    Integer.MIN_VALUE, Integer.MAX_VALUE}) {
                DoubleBuffer buffer = equation(1.0, 2.0, 3.0, 4.0);
                GLSMRasterizer.glClipPlane(plane, buffer);
                assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                        "undefined plane " + plane + " records GL_INVALID_ENUM"
                                + " (BYPASS_CACHE=" + bypass + ")");
                assertEquals(0, buffer.position(), "the caller's buffer position never moves");
                assertStanding(seeded, generation, "refused plane " + plane);
            }
            assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                    "the recorded error is read-and-clear");
        }
    }

    @Test
    void shortAndNonFiniteEquationsRecordInvalidValue() throws Exception {
        float[] seeded = seedPlaneZero();
        int generation = GLStateManager.ctx().clipPlaneGeneration;

        for (int count = 0; count < 4; count++) {
            DoubleBuffer buffer = DoubleBuffer.allocate(count);
            for (int i = 0; i < count; i++) {
                buffer.put(i + 1.0);
            }
            buffer.flip();
            GLSMRasterizer.glClipPlane(GL_CLIP_PLANE0, buffer);
            assertEquals(GL11.GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                    "a " + count + "-component equation records GL_INVALID_VALUE");
            assertEquals(0, buffer.position(), "the caller's buffer position never moves");
            assertStanding(seeded, generation, "short equation of " + count);
        }
        GLSMRasterizer.glClipPlane(GL_CLIP_PLANE0, null);
        assertEquals(GL11.GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                "a null equation records GL_INVALID_VALUE");
        assertStanding(seeded, generation, "null equation");

        for (DoubleBuffer buffer : new DoubleBuffer[] {
                equation(Double.NaN, 0.0, 0.0, 0.0),
                equation(0.0, Double.POSITIVE_INFINITY, 0.0, 0.0),
                equation(0.0, 0.0, Double.NEGATIVE_INFINITY, 0.0),
                equation(0.0, 0.0, 0.0, Double.NaN),
                equation(1.0e300, 0.0, 0.0, 0.0)}) {
            GLSMRasterizer.glClipPlane(GL_CLIP_PLANE0, buffer);
            assertEquals(GL11.GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                    "a non-finite equation component records GL_INVALID_VALUE");
            assertStanding(seeded, generation, "non-finite equation");
        }

        // Precedence: an undefined plane wins over a short or non-finite equation.
        GLSMRasterizer.glClipPlane(GL_CLIP_PLANE7 + 1, DoubleBuffer.allocate(0));
        assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                "undefined plane with a short equation records GL_INVALID_ENUM");
        GLSMRasterizer.glClipPlane(GL_CLIP_PLANE0 - 1, equation(Double.NaN, 0.0, 0.0, 0.0));
        assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                "undefined plane with a non-finite equation records GL_INVALID_ENUM");
        assertStanding(seeded, generation, "precedence refusals");
    }

    @Test
    void definedBoundaryPlanesLandWithNoError() throws Exception {
        float[] seeded = seedPlaneZero();
        int generation = GLStateManager.ctx().clipPlaneGeneration;

        GLSMRasterizer.glClipPlane(GL_CLIP_PLANE7, equation(-0.25, 0.5, -0.75, 1.0));
        assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                "the last defined plane records no error");
        assertEquals(generation + 1, GLStateManager.ctx().clipPlaneGeneration,
                "a defined plane bumps the clip-plane generation once");
        assertFalse(Arrays.equals(seeded, eyePlanes()),
                "the defined plane's equation landed in the eye-plane store");

        DoubleBuffer out = equation(9.0, 9.0, 9.0, 9.0);
        GLSMRasterizer.glGetClipPlane(GL_CLIP_PLANE0, out);
        assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                "reading a defined plane records no error");
        for (int i = 0; i < 4; i++) {
            assertEquals(seeded[i], (float) out.get(i),
                    "the getter answers the seeded eye plane, component " + i);
        }
    }

    @Test
    void refusedGetterRecordsErrorAndWritesNothing() throws Exception {
        float[] seeded = seedPlaneZero();
        int generation = GLStateManager.ctx().clipPlaneGeneration;

        for (int plane : new int[] {GL_CLIP_PLANE0 - 1, GL_CLIP_PLANE7 + 1, 0, -1}) {
            DoubleBuffer out = equation(9.0, 8.0, 7.0, 6.0);
            GLSMRasterizer.glGetClipPlane(plane, out);
            assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "undefined getter plane " + plane + " records GL_INVALID_ENUM");
            assertArrayEquals(new double[] {9.0, 8.0, 7.0, 6.0},
                    new double[] {out.get(0), out.get(1), out.get(2), out.get(3)},
                    "a refused getter writes nothing");
        }
        for (int count = 0; count < 4; count++) {
            DoubleBuffer out = DoubleBuffer.allocate(count);
            for (int i = 0; i < count; i++) {
                out.put(9.0 - i);
            }
            out.flip();
            GLSMRasterizer.glGetClipPlane(GL_CLIP_PLANE0, out);
            assertEquals(GL11.GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                    "a " + count + "-component getter buffer records GL_INVALID_VALUE");
            for (int i = 0; i < count; i++) {
                assertEquals(9.0 - i, out.get(i), "a refused getter writes nothing");
            }
        }
        GLSMRasterizer.glGetClipPlane(GL_CLIP_PLANE0, null);
        assertEquals(GL11.GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                "a null getter buffer records GL_INVALID_VALUE");
        // Precedence: an undefined plane wins over a short buffer.
        GLSMRasterizer.glGetClipPlane(GL_CLIP_PLANE7 + 1, DoubleBuffer.allocate(0));
        assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                "undefined getter plane with a short buffer records GL_INVALID_ENUM");
        assertStanding(seeded, generation, "refused getters");
    }

    @Test
    void refusalInsideDisplayListCompileStaysSilentUntilReplay() throws Exception {
        float[] seeded = seedPlaneZero();
        int generation = GLStateManager.ctx().clipPlaneGeneration;

        DisplayListManager.glNewList(LIST_ID, GL_COMPILE);
        GLSMRasterizer.glClipPlane(GL_CLIP_PLANE7 + 1, equation(1.0, 2.0, 3.0, 4.0));
        assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                "GL_COMPILE records no error at compile time");
        DisplayListManager.glEndList();
        assertStanding(seeded, generation, "compile refusal");

        DisplayListManager.glCallList(LIST_ID);
        assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                "replay validates and records the refusal error");
        assertStanding(seeded, generation, "replayed refusal");
        DisplayListManager.glDeleteLists(LIST_ID, 1);

        // A short equation compiles silently too and refuses again on replay.
        DisplayListManager.glNewList(LIST_ID, GL_COMPILE);
        GLSMRasterizer.glClipPlane(GL_CLIP_PLANE0, DoubleBuffer.allocate(2));
        assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                "GL_COMPILE records a short equation without error or throw");
        DisplayListManager.glEndList();
        assertStanding(seeded, generation, "compile short equation");

        DisplayListManager.glCallList(LIST_ID);
        assertEquals(GL11.GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                "replaying a short equation records GL_INVALID_VALUE");
        assertStanding(seeded, generation, "replayed short equation");
    }

    @Test
    void refusalInsideCompileAndExecuteErrorsAtOnceAndAgainOnReplay() throws Exception {
        float[] seeded = seedPlaneZero();
        int generation = GLStateManager.ctx().clipPlaneGeneration;

        DisplayListManager.glNewList(LIST_ID, GL_COMPILE_AND_EXECUTE);
        GLSMRasterizer.glClipPlane(GL_CLIP_PLANE0 - 1, equation(1.0, 2.0, 3.0, 4.0));
        assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                "GL_COMPILE_AND_EXECUTE records the refusal error at once");
        DisplayListManager.glEndList();
        assertStanding(seeded, generation, "compile-and-execute refusal");

        DisplayListManager.glCallList(LIST_ID);
        assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                "replaying the list records the refusal error again");
        assertStanding(seeded, generation, "replayed compile-and-execute refusal");
    }

    @Test
    void getterInsideDisplayListCompileErrorsImmediately() throws Exception {
        float[] seeded = seedPlaneZero();
        int generation = GLStateManager.ctx().clipPlaneGeneration;

        DisplayListManager.glNewList(LIST_ID, GL_COMPILE);
        DoubleBuffer out = equation(9.0, 8.0, 7.0, 6.0);
        GLSMRasterizer.glGetClipPlane(GL_CLIP_PLANE7 + 1, out);
        assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                "a refused getter errors during GL_COMPILE, not on replay");
        assertArrayEquals(new double[] {9.0, 8.0, 7.0, 6.0},
                new double[] {out.get(0), out.get(1), out.get(2), out.get(3)},
                "a refused getter writes nothing during GL_COMPILE");
        DisplayListManager.glEndList();

        DisplayListManager.glCallList(LIST_ID);
        assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                "the getter recorded nothing to replay");
        assertStanding(seeded, generation, "getter during compile");
    }

    @Test
    void rawCaptureRouteRecordsTheSameRefusalError() throws Exception {
        float[] seeded = seedPlaneZero();
        int generation = GLStateManager.ctx().clipPlaneGeneration;
        Object savedInstalled = installEntry();
        DoubleBuffer equation = MemoryUtil.memAllocDouble(4);
        try {
            equation.put(1.0).put(2.0).put(3.0).put(4.0).flip();
            call("glClipPlane", GL_CLIP_PLANE7 + 1, MemoryUtil.memAddress(equation));
            assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "raw capture route records GL_INVALID_ENUM for an undefined plane");
            call("glClipPlane", GL_CLIP_PLANE7 + 1, 0L);
            assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "raw capture route with a null equation still records GL_INVALID_ENUM");
            call("glClipPlane", GL_CLIP_PLANE0, 0L);
            assertEquals(GL11.GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                    "raw capture route with a null equation records GL_INVALID_VALUE");
            assertStanding(seeded, generation, "raw capture refusal");
        } finally {
            MemoryUtil.memFree(equation);
            restoreEntry(savedInstalled);
        }
    }

    // Same reflection harness as ClampColorRefusalErrorContractTest, restoring
    // the captured installed entry rather than assuming none was installed.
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
