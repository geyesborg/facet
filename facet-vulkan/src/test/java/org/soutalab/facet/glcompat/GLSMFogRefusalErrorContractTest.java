package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.system.MemoryUtil;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;
import org.soutalab.facet.glcompat.capture.DirectGlCaptureEntry;
import org.soutalab.facet.glcompat.capture.GlFn;
import org.soutalab.facet.vulkan.ImmediateFogState;

/**
 * A refused glFog call records its GL error, not just the refusal: an
 * undefined pname or unknown fog mode is GL_INVALID_ENUM, a negative or
 * non-finite density and a short/empty or non-finite colour buffer are
 * GL_INVALID_VALUE, with state unchanged in both cache modes. The GLSM
 * fog guards returned silently, so glGetError reported GL_NO_ERROR for
 * calls GL errors on. Display lists follow the GLSM convention: the
 * command is recorded before validation, a COMPILE-only refusal errors
 * on replay (not at compile time), and COMPILE_AND_EXECUTE errors at
 * once and again on replay. The raw/capture routes record the same
 * errors instead of vanishing in the fog owner's silent refusal.
 */
final class GLSMFogRefusalErrorContractTest {

    private static final int GL_COMPILE = 0x1300;
    private static final int GL_COMPILE_AND_EXECUTE = 0x1301;
    // Id no other test in this module compiles, so the shared static cache cannot collide.
    private static final int LIST_ID = 780227;

    @AfterEach
    void cleanup() {
        DisplayListManager.glDeleteLists(LIST_ID, 1);
        DisplayListManager.abortIfLeaked();
        DirectGlExecutor.EXECUTOR.getError();
    }

    @Test
    void scalarRefusalsRecordTheirErrorInBothCacheModes() throws Exception {
        withFogSeat(() -> {
            for (boolean bypass : new boolean[] {false, true}) {
                GLStateManager.BYPASS_CACHE = bypass;
                GLSMFog.glFogf(GL11.GL_FOG_DENSITY, 0.25f);
                GLSMFog.glFogi(GL11.GL_FOG_MODE, GL11.GL_LINEAR);
                DirectGlExecutor.EXECUTOR.getError();

                GLSMFog.glFogf(0x1234, 0.5f);
                assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                        "undefined pname records GL_INVALID_ENUM (BYPASS_CACHE=" + bypass + ")");
                GLSMFog.glFogi(GL11.GL_FOG_MODE, 0x1234);
                assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                        "unknown fog mode records GL_INVALID_ENUM (BYPASS_CACHE=" + bypass + ")");
                assertEquals(GL11.GL_LINEAR, GLSMFog.getFogState().getFogMode(),
                        "recording the error must not move the recorded mode");
                GLSMFog.glFogf(GL11.GL_FOG_DENSITY, -1.0f);
                assertEquals(GL11.GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                        "negative density records GL_INVALID_VALUE (BYPASS_CACHE=" + bypass + ")");
                GLSMFog.glFogf(GL11.GL_FOG_DENSITY, Float.NaN);
                assertEquals(GL11.GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                        "non-finite density records GL_INVALID_VALUE (BYPASS_CACHE=" + bypass + ")");
                assertEquals(0.25f, GLSMFog.getFogState().getDensity(), 1e-6f,
                        "recording the error must not move the recorded density");
                assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                        "the recorded error is read-and-clear");
            }
            // Valid boundary values still land and record no error.
            GLStateManager.BYPASS_CACHE = false;
            GLSMFog.glFogf(GL11.GL_FOG_DENSITY, 0.0f);
            for (int mode : new int[] {GL11.GL_LINEAR, GL11.GL_EXP, GL11.GL_EXP2}) {
                GLSMFog.glFogi(GL11.GL_FOG_MODE, mode);
                assertEquals(mode, GLSMFog.getFogState().getFogMode());
            }
            assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                    "valid fog calls record no error");
        });
    }

    @Test
    void bufferRefusalsRecordTheirError() throws Exception {
        withFogSeat(() -> {
            GLSMFog.glFogf(GL11.GL_FOG_DENSITY, 0.125f);
            DirectGlExecutor.EXECUTOR.getError();

            GLSMFog.glFog(GL11.GL_FOG_COLOR, FloatBuffer.wrap(new float[] {0.9f, 0.9f}));
            assertEquals(GL11.GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                    "short colour buffer records GL_INVALID_VALUE");
            GLSMFog.glFog(GL11.GL_FOG_COLOR,
                    FloatBuffer.wrap(new float[] {0.5f, Float.NaN, 0.5f, 1.0f}));
            assertEquals(GL11.GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                    "non-finite colour records GL_INVALID_VALUE");
            GLSMFog.glFog(GL11.GL_FOG_DENSITY, FloatBuffer.wrap(new float[0]));
            assertEquals(GL11.GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                    "empty scalar buffer records GL_INVALID_VALUE");
            GLSMFog.glFog(GL11.GL_FOG_DENSITY, IntBuffer.wrap(new int[0]));
            assertEquals(GL11.GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                    "empty int buffer records GL_INVALID_VALUE");
            GLSMFog.glFog(0x1234, FloatBuffer.wrap(new float[] {0.5f}));
            assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "undefined buffer pname records GL_INVALID_ENUM");
            GLSMFog.glFog(GL11.GL_FOG_MODE, IntBuffer.wrap(new int[] {0x1234}));
            assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "unknown int-buffer mode records GL_INVALID_ENUM");
            assertEquals(0.125f, GLSMFog.getFogState().getDensity(), 1e-6f,
                    "buffer refusals leave the recorded density standing");
        });
    }

    @Test
    void compileTimeRefusalsRecordAndErrorOnReplay() throws Exception {
        withFogSeat(() -> {
            GLSMFog.glFogf(GL11.GL_FOG_DENSITY, 0.125f);
            DirectGlExecutor.EXECUTOR.getError();
            DisplayListManager.glNewList(LIST_ID, GL_COMPILE);
            GLSMFog.glFogf(GL11.GL_FOG_DENSITY, -1.0f);
            DisplayListManager.glEndList();
            assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                    "a refused call records no error at compile time");
            DisplayListManager.glCallList(LIST_ID);
            assertEquals(GL11.GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                    "replaying a compiled refusal records its error");
            assertEquals(0.125f, GLSMFog.getFogState().getDensity(), 1e-6f,
                    "replaying a compiled refusal must not install the refused value");

            DisplayListManager.glNewList(LIST_ID, GL_COMPILE);
            GLSMFog.glFogf(0x1234, 0.5f);
            GLSMFog.glFog(GL11.GL_FOG_COLOR, FloatBuffer.wrap(new float[] {0.9f, 0.9f}));
            DisplayListManager.glEndList();
            assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                    "compiled undefined-pname and short-colour refusals error only on replay");
            DisplayListManager.glCallList(LIST_ID);
            int replayError = DirectGlExecutor.EXECUTOR.getError();
            assertEquals(true, replayError == GL11.GL_INVALID_ENUM
                            || replayError == GL11.GL_INVALID_VALUE,
                    "replaying compiled buffer/scalar refusals records an error, got " + replayError);
        });
    }

    @Test
    void compileAndExecuteRefusalErrorsAtOnceAndOnReplay() throws Exception {
        withFogSeat(() -> {
            GLSMFog.glFogf(GL11.GL_FOG_DENSITY, 0.125f);
            DirectGlExecutor.EXECUTOR.getError();
            DisplayListManager.glNewList(LIST_ID, GL_COMPILE_AND_EXECUTE);
            GLSMFog.glFogf(GL11.GL_FOG_DENSITY, -1.0f);
            assertEquals(GL11.GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                    "COMPILE_AND_EXECUTE records the refusal error at once");
            DisplayListManager.glEndList();
            DisplayListManager.glCallList(LIST_ID);
            assertEquals(GL11.GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                    "replaying the COMPILE_AND_EXECUTE refusal records its error again");
            assertEquals(0.125f, GLSMFog.getFogState().getDensity(), 1e-6f,
                    "the refused value never lands");
        });
    }

    @Test
    void rawCaptureRefusalsRecordTheirError() throws Exception {
        var ctor = DirectGlCaptureEntry.class.getDeclaredConstructor();
        ctor.setAccessible(true);
        Field installed = DirectGlCaptureEntry.class.getDeclaredField("installed");
        installed.setAccessible(true);
        DirectGlCaptureEntry previousInstalled = (DirectGlCaptureEntry) installed.get(null);
        DirectGlCaptureEntry stub = ctor.newInstance();
        installed.set(null, stub);
        ImmediateFogState fog = ImmediateFogState.current();
        float savedDensity = fog.getFogDensity();
        int savedMode = fog.glMode();
        float[] savedColor = fog.getFogColor().clone();
        FloatBuffer params = MemoryUtil.memAllocFloat(4);
        try {
            call(stub, "glFogf", GL11.GL_FOG_DENSITY, Float.floatToRawIntBits(0.375f));
            assertEquals(0.375f, fog.getFogDensity(), 1e-6f,
                    "a valid raw fog call still reaches the owner");
            DirectGlExecutor.EXECUTOR.getError();

            call(stub, "glFogf", GL11.GL_FOG_DENSITY, Float.floatToRawIntBits(-1.0f));
            assertEquals(GL11.GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                    "raw negative density records GL_INVALID_VALUE");
            call(stub, "glFogf", 0x1234, Float.floatToRawIntBits(0.5f));
            assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "raw undefined pname records GL_INVALID_ENUM");
            call(stub, "glFogi", GL11.GL_FOG_MODE, 0x1234);
            assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "raw unknown fog mode records GL_INVALID_ENUM");
            assertEquals(0.375f, fog.getFogDensity(), 1e-6f,
                    "raw refusals leave the owner's density standing");

            params.put(0, Float.NaN).put(1, 0.5f).put(2, 0.5f).put(3, 1.0f);
            call(stub, "glFogfv", GL11.GL_FOG_COLOR, MemoryUtil.memAddress(params));
            assertEquals(GL11.GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                    "raw non-finite colour records GL_INVALID_VALUE");
            params.put(0, -2.0f);
            call(stub, "glFogfv", GL11.GL_FOG_DENSITY, MemoryUtil.memAddress(params));
            assertEquals(GL11.GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                    "raw vector negative density records GL_INVALID_VALUE");
            assertEquals(0.375f, fog.getFogDensity(), 1e-6f,
                    "raw vector refusals leave the owner's density standing");
        } finally {
            MemoryUtil.memFree(params);
            installed.set(null, previousInstalled);
            fog.parameter(GL11.GL_FOG_DENSITY, savedDensity);
            fog.parameter(GL11.GL_FOG_MODE, savedMode);
            fog.color(savedColor[0], savedColor[1], savedColor[2], savedColor[3]);
            DirectGlExecutor.EXECUTOR.getError();
        }
    }

    private static void call(DirectGlCaptureEntry entry, String name, long... callArgs)
            throws Exception {
        Method dispatch = DirectGlCaptureEntry.class.getDeclaredMethod(
                "dispatchArgs", GlFn.class, long[].class);
        dispatch.setAccessible(true);
        long[] args = new long[16];
        System.arraycopy(callArgs, 0, args, 0, callArgs.length);
        dispatch.invoke(entry, DirectGlCaptureEntry.row(DirectGlCaptureEntry.ids().get(name)), args);
    }

    private interface Body {
        void run() throws Exception;
    }

    private static void withFogSeat(Body body) throws Exception {
        Field splash = GLStateManager.class.getDeclaredField("splashComplete");
        splash.setAccessible(true);
        boolean previousSplash = splash.getBoolean(null);
        boolean bypassCache = GLStateManager.BYPASS_CACHE;
        var fog = GLSMFog.getFogState();
        float density = fog.getDensity(), start = fog.getStart(), end = fog.getEnd();
        int mode = fog.getFogMode();
        try {
            splash.setBoolean(null, true);
            // Setup must land in the cache the assertions read, whatever
            // another test in this JVM left in the flag.
            GLStateManager.BYPASS_CACHE = false;
            body.run();
        } finally {
            GLStateManager.BYPASS_CACHE = bypassCache;
            fog.setDensity(density);
            fog.setStart(start);
            fog.setEnd(end);
            fog.setFogMode(mode);
            splash.setBoolean(null, previousSplash);
            DirectGlExecutor.EXECUTOR.getError();
        }
    }
}
