package org.soutalab.facet.glcompat.capture;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.FloatBuffer;

import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;
import org.soutalab.facet.glcompat.GLStateManager;
import org.soutalab.facet.glcompat.GLSMLighting;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;

/**
 * The raw/capture lighting routes used to pre-guard an invalid
 * light/face/pname/pointer and drop the call before GLSMLighting could
 * record its error, so a raw glLightf(GL_LIGHT0 + 99, ...) reported
 * GL_NO_ERROR while the GLSM spelling recorded GL_INVALID_ENUM. Invalid
 * raw calls now reach the seat and record the same error (a null pointer
 * with valid enums is GL_INVALID_VALUE), with state and generation
 * unchanged; valid calls land as before.
 */
final class RawLightingRefusalErrorCaptureContractTest {

    private static final int GL_LIGHT0 = 0x4000;
    private static final int GL_SPOT_CUTOFF = 0x1206;
    private static final int GL_SPOT_DIRECTION = 0x1204;
    private static final int GL_FRONT = 0x0404;
    private static final int GL_DIFFUSE = 0x1201;
    private static final int GL_SHININESS = 0x1601;
    private static final int GL_LIGHT_MODEL_COLOR_CONTROL = 0x81F8;
    private static final int GL_INVALID_ENUM = 0x0500;
    private static final int GL_INVALID_VALUE = 0x0501;
    private static final int GL_NO_ERROR = 0;
    private static final int BAD = 0x1234;

    @Test
    void rawLightingRefusalsRecordTheirError() throws Exception {
        var ctx = GLStateManager.ctx();
        float cutoffBefore = ctx.lightDataStates[0].spotCutoff;
        float shininessBefore = ctx.frontMaterial.shininess;
        FloatBuffer floats = MemoryUtil.memAllocFloat(4);
        Object previousEntry = installEntry();
        try {
            floats.put(0, 0.25f).put(1, -0.5f).put(2, 0.75f).put(3, 1.0f);
            long addr = MemoryUtil.memAddress(floats);
            call("glLightf", GL_LIGHT0, GL_SPOT_CUTOFF, bits(42.5f));
            call("glMaterialf", GL_FRONT, GL_SHININESS, bits(17.25f));
            assertEquals(GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                    "valid raw lighting calls record no error");
            int generation = GLSMLighting.getLightingGeneration();

            call("glLightf", GL_LIGHT0 + 99, GL_SPOT_CUTOFF, bits(1.0f));
            assertEquals(GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "raw invalid light records GL_INVALID_ENUM");
            call("glLighti", GL_LIGHT0 - 1, 0x1205, 1);
            assertEquals(GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "raw invalid light (int form) records GL_INVALID_ENUM");
            call("glMaterialf", BAD, GL_SHININESS, bits(1.0f));
            assertEquals(GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "raw invalid material face records GL_INVALID_ENUM");
            call("glMateriali", BAD, GL_SHININESS, 1);
            assertEquals(GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "raw invalid material face (int form) records GL_INVALID_ENUM");
            call("glLightfv", GL_LIGHT0 + 99, GL_SPOT_DIRECTION, addr);
            assertEquals(GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "raw invalid light (vector form) records GL_INVALID_ENUM");
            call("glLightiv", GL_LIGHT0, BAD, addr);
            assertEquals(GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "raw undefined light pname records GL_INVALID_ENUM");
            call("glMaterialfv", BAD, GL_DIFFUSE, addr);
            assertEquals(GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "raw invalid material face (vector form) records GL_INVALID_ENUM");
            call("glMaterialiv", GL_FRONT, BAD, addr);
            assertEquals(GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "raw undefined material pname records GL_INVALID_ENUM");
            call("glLightModelfv", BAD, addr);
            assertEquals(GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "raw undefined light-model pname records GL_INVALID_ENUM");
            call("glLightModeliv", GL_LIGHT_MODEL_COLOR_CONTROL, addr);
            // addr holds 0.25f bits as an int: not a colour control.
            assertEquals(GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "raw invalid colour-control value records GL_INVALID_ENUM");
            call("glMaterialfv", GL_FRONT, GL_DIFFUSE, 0L);
            assertEquals(GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                    "raw null material pointer records GL_INVALID_VALUE");
            call("glLightfv", GL_LIGHT0, GL_SPOT_DIRECTION, 0L);
            assertEquals(GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                    "raw null light pointer records GL_INVALID_VALUE");

            assertEquals(42.5f, ctx.lightDataStates[0].spotCutoff, 1e-6f,
                    "raw refusals leave the cutoff standing");
            assertEquals(17.25f, ctx.frontMaterial.shininess, 1e-6f,
                    "raw refusals leave the shininess standing");
            assertEquals(generation, GLSMLighting.getLightingGeneration(),
                    "raw refusals move no generation");
            assertEquals(GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                    "the recorded error is read-and-clear");
        } finally {
            GLSMLighting.glLightf(GL_LIGHT0, GL_SPOT_CUTOFF, cutoffBefore);
            GLSMLighting.glMaterialf(GL_FRONT, GL_SHININESS, shininessBefore);
            uninstallEntry(previousEntry);
            MemoryUtil.memFree(floats);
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
