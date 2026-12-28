package org.soutalab.facet.glcompat.capture;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.system.MemoryUtil;
import org.soutalab.facet.glcompat.GLSMTexEnvGen;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;
import org.soutalab.facet.vulkan.NativeTextureEnvironment;

/**
 * Raw/capture texenv/texgen routing: the capture rows wrote
 * NativeTextureEnvironment directly (or, for texgen, were no-ops), so
 * a refused raw call stored its value or vanished with GL_NO_ERROR
 * while the GLSM spelling recorded GL_INVALID_ENUM/GL_INVALID_VALUE.
 * The capture route now converges on GLSMTexEnvGen first and mirrors
 * into the native seats only for accepted calls.
 */
final class RawTexEnvGenCaptureContractTest {

    private static final int BAD = 0x1234;
    private static final int GL_POINT_SPRITE = 0x8861;
    private static final int GL_COORD_REPLACE = 0x8862;

    @AfterEach
    void cleanup() {
        DirectGlExecutor.EXECUTOR.getError();
    }

    @Test
    void captureTexEnvRefusalsRecordErrorAndMoveNoMirror() throws Exception {
        int savedMode = GLSMTexEnvGen.glGetTexEnvi(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_MODE);
        FloatBuffer floats = MemoryUtil.memAllocFloat(4);
        IntBuffer ints = MemoryUtil.memAllocInt(4);
        Object previousEntry = installEntry();
        try {
            call("glTexEnvi", GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_MODE, GL11.GL_MODULATE);
            assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError());
            assertEquals(GL11.GL_MODULATE, NativeTextureEnvironment.current()
                    .activeParameter(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_MODE));

            call("glTexEnvi", BAD, GL11.GL_TEXTURE_ENV_MODE, GL13.GL_COMBINE);
            assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "raw undefined texenv target records GL_INVALID_ENUM");
            call("glTexEnvf", GL11.GL_TEXTURE_ENV, GL13.GL_RGB_SCALE, bits(Float.NaN));
            assertEquals(GL11.GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                    "raw non-finite texenv scale records GL_INVALID_VALUE, not a stored 0");
            floats.put(0, Float.NaN).put(1, 0).put(2, 0).put(3, 1);
            call("glTexEnvfv", GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_COLOR,
                    MemoryUtil.memAddress(floats));
            assertEquals(GL11.GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                    "raw non-finite env colour records GL_INVALID_VALUE");
            call("glTexEnvfv", GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_COLOR, 0L);
            assertEquals(GL11.GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                    "raw null env colour pointer records GL_INVALID_VALUE");
            ints.put(0, GL13.GL_COMBINE);
            call("glTexEnviv", GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_MODE,
                    MemoryUtil.memAddress(ints));
            assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                    "glTexEnviv reads through its pointer");
            assertEquals(GL13.GL_COMBINE, NativeTextureEnvironment.current()
                    .activeParameter(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_MODE));
            call("glTexEnvi", GL_POINT_SPRITE, GL_COORD_REPLACE, 1);
            assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                    "raw POINT_SPRITE/COORD_REPLACE is defined and accepted");

            // Refused getter writes nothing through the out pointer.
            floats.put(0, 9.0f);
            call("glGetTexEnvfv", BAD, GL11.GL_TEXTURE_ENV_COLOR, MemoryUtil.memAddress(floats));
            assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError());
            assertEquals(9.0f, floats.get(0), "a refused raw getter must not write");
        } finally {
            uninstallEntry(previousEntry);
            MemoryUtil.memFree(floats);
            MemoryUtil.memFree(ints);
            GLSMTexEnvGen.glTexEnvi(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_MODE, savedMode);
            NativeTextureEnvironment.current()
                    .parameter(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_MODE, savedMode);
            DirectGlExecutor.EXECUTOR.getError();
        }
    }

    @Test
    void captureTexGenRowsReachTheSeatAndRefuseWithError() throws Exception {
        int savedMode = GLSMTexEnvGen.glGetTexGeni(GL11.GL_S, GL11.GL_TEXTURE_GEN_MODE);
        FloatBuffer floats = MemoryUtil.memAllocFloat(4);
        Object previousEntry = installEntry();
        try {
            call("glTexGeni", GL11.GL_S, GL11.GL_TEXTURE_GEN_MODE, GL11.GL_OBJECT_LINEAR);
            assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError());
            assertEquals(GL11.GL_OBJECT_LINEAR,
                    GLSMTexEnvGen.glGetTexGeni(GL11.GL_S, GL11.GL_TEXTURE_GEN_MODE),
                    "raw glTexGeni lands in the GLSM seat, not a no-op row");

            call("glTexGeni", BAD, GL11.GL_TEXTURE_GEN_MODE, GL11.GL_EYE_LINEAR);
            assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "raw undefined texgen coord records GL_INVALID_ENUM");
            floats.put(0, 0).put(1, Float.NaN).put(2, 0).put(3, 0);
            call("glTexGenfv", GL11.GL_S, GL11.GL_EYE_PLANE, MemoryUtil.memAddress(floats));
            assertEquals(GL11.GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                    "raw non-finite texgen plane records GL_INVALID_VALUE before any mirror");
            call("glTexGenfv", GL11.GL_S, GL11.GL_EYE_PLANE, 0L);
            assertEquals(GL11.GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                    "raw null texgen plane pointer records GL_INVALID_VALUE");
            assertEquals(GL11.GL_OBJECT_LINEAR,
                    GLSMTexEnvGen.glGetTexGeni(GL11.GL_S, GL11.GL_TEXTURE_GEN_MODE),
                    "refused raw texgen calls move no mode");
        } finally {
            uninstallEntry(previousEntry);
            MemoryUtil.memFree(floats);
            // savedMode 0 is the seat's unset default, not a restorable
            // mode: reset both seats to GL_EYE_LINEAR rather than leak
            // the GL_OBJECT_LINEAR this test set.
            int restoreMode = savedMode != 0 ? savedMode : GL11.GL_EYE_LINEAR;
            GLSMTexEnvGen.glTexGeni(GL11.GL_S, GL11.GL_TEXTURE_GEN_MODE, restoreMode);
            org.soutalab.facet.vulkan.NativeTexGen.current()
                    .setMode(org.soutalab.facet.vulkan.NativeTexGen.S, restoreMode);
            DirectGlExecutor.EXECUTOR.getError();
        }
    }

    private static long bits(float value) {
        return Float.floatToRawIntBits(value) & 0xFFFF_FFFFL;
    }

    private static Object installEntry() throws Exception {
        var ctor = DirectGlCaptureEntry.class.getDeclaredConstructor();
        ctor.setAccessible(true);
        Field installed = DirectGlCaptureEntry.class.getDeclaredField("installed");
        installed.setAccessible(true);
        Object previous = installed.get(null);
        installed.set(null, ctor.newInstance());
        return previous;
    }

    private static void uninstallEntry(Object previous) throws Exception {
        Field installed = DirectGlCaptureEntry.class.getDeclaredField("installed");
        installed.setAccessible(true);
        installed.set(null, previous);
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
