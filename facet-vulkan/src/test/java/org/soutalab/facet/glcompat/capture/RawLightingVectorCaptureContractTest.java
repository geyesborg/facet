package org.soutalab.facet.glcompat.capture;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;
import org.soutalab.facet.glcompat.GLStateManager;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;

/**
 * Raw lighting vector routing contract (q-1201): glLightiv/glMaterialfv/
 * glMaterialiv/glLightModeliv sat in the capture no-op table and the
 * transformer's VOID_NOOPS, and glLightfv/glLightModelfv only mirrored
 * position/diffuse/ambient, so a mod setting lighting vectors straight
 * through GL11 never reached the GLSMLighting seats. The capture route must
 * land every pname in those seats, and GL error cases (bad light/face,
 * undefined pname, null pointer) must be dropped, never thrown.
 */
final class RawLightingVectorCaptureContractTest {

    private static final int GL_LIGHT0 = 0x4000;
    private static final int GL_SPOT_DIRECTION = 0x1204;
    private static final int GL_FRONT = 0x0404;
    private static final int GL_DIFFUSE = 0x1201;
    private static final int GL_LIGHT_MODEL_AMBIENT = 0x0B53;
    private static final int GL_LIGHT_MODEL_TWO_SIDE = 0x0B52;
    private static final int GL_LIGHT_MODEL_COLOR_CONTROL = 0x81F8;
    private static final int GL_SINGLE_COLOR = 0x81F9;
    private static final int GL_SEPARATE_SPECULAR_COLOR = 0x81FA;

    // The refused calls below record GL_INVALID_ENUM/GL_INVALID_VALUE in
    // the shared error slot; drain it so later tests do not read this
    // test's error.
    @AfterEach
    void drainErrorSlot() {
        DirectGlExecutor.EXECUTOR.getError();
    }

    @Test
    void captureRouteRecordsLightingVectors() throws Exception {
        var ctx = GLStateManager.ctx();
        var spotBefore = new org.joml.Vector3f(ctx.lightDataStates[0].spotDirection);
        var diffuseBefore = new org.joml.Vector4f(ctx.frontMaterial.diffuse);
        var ambientBefore = new org.joml.Vector4f(ctx.lightModel.ambient);
        float twoSide = ctx.lightModel.twoSide;
        FloatBuffer floats = MemoryUtil.memAllocFloat(4);
        IntBuffer ints = MemoryUtil.memAllocInt(4);
        Object previousEntry = installEntry();
        try {
            floats.put(0, 0.25f).put(1, -0.5f).put(2, 0.75f).put(3, 1.0f);
            long addr = MemoryUtil.memAddress(floats);
            // A pname the old hint route dropped entirely.
            call("glLightfv", GL_LIGHT0, GL_SPOT_DIRECTION, addr);
            assertEquals(0.25f, ctx.lightDataStates[0].spotDirection.x, 1e-6f);
            assertEquals(-0.5f, ctx.lightDataStates[0].spotDirection.y, 1e-6f);
            call("glMaterialfv", GL_FRONT, GL_DIFFUSE, addr);
            assertEquals(0.25f, ctx.frontMaterial.diffuse.x, 1e-6f);
            call("glLightModelfv", GL_LIGHT_MODEL_AMBIENT, addr);
            assertEquals(0.25f, ctx.lightModel.ambient.x, 1e-6f);
            ints.put(0, 1);
            call("glLightModeliv", GL_LIGHT_MODEL_TWO_SIDE, MemoryUtil.memAddress(ints));
            assertEquals(1.0f, ctx.lightModel.twoSide, 1e-6f);
            // GL error cases: dropped, not thrown, nothing read.
            call("glLightfv", GL_LIGHT0 + 99, GL_SPOT_DIRECTION, addr);
            call("glMaterialfv", 0x9999, GL_DIFFUSE, addr);
            call("glLightfv", GL_LIGHT0, 0x9999, addr);
            call("glMaterialiv", GL_FRONT, GL_DIFFUSE, 0L);
            assertEquals(0.25f, ctx.lightDataStates[0].spotDirection.x, 1e-6f);
            assertEquals(0.25f, ctx.frontMaterial.diffuse.x, 1e-6f);
        } finally {
            ctx.lightDataStates[0].spotDirection.set(spotBefore);
            ctx.frontMaterial.diffuse.set(diffuseBefore);
            ctx.lightModel.ambient.set(ambientBefore);
            ctx.lightModel.twoSide = twoSide;
            uninstallEntry(previousEntry);
            MemoryUtil.memFree(floats);
            MemoryUtil.memFree(ints);
        }
    }

    @Test
    void colorControlFloatFormsLandAndInvalidValuesAreRefused() throws Exception {
        var ctx = GLStateManager.ctx();
        int colorControlBefore = ctx.lightModel.colorControl;
        FloatBuffer floats = MemoryUtil.memAllocFloat(1);
        IntBuffer ints = MemoryUtil.memAllocInt(1);
        Object previousEntry = installEntry();
        try {
            ctx.lightModel.colorControl = GL_SINGLE_COLOR;
            // The float vector spelling must engage separate-specular, not
            // fall into the switch default and leave SINGLE_COLOR behind.
            floats.put(0, (float) GL_SEPARATE_SPECULAR_COLOR);
            call("glLightModelfv", GL_LIGHT_MODEL_COLOR_CONTROL,
                    MemoryUtil.memAddress(floats));
            assertEquals(GL_SEPARATE_SPECULAR_COLOR, ctx.lightModel.colorControl);
            // The scalar float spelling likewise, back to single colour.
            call("glLightModelf", GL_LIGHT_MODEL_COLOR_CONTROL,
                    bits((float) GL_SINGLE_COLOR));
            assertEquals(GL_SINGLE_COLOR, ctx.lightModel.colorControl);
            // Invalid values (GL_INVALID_ENUM) leave the state unchanged in
            // every spelling; the int forms used to store any int unchecked.
            floats.put(0, 12345.0f);
            call("glLightModelfv", GL_LIGHT_MODEL_COLOR_CONTROL,
                    MemoryUtil.memAddress(floats));
            call("glLightModelf", GL_LIGHT_MODEL_COLOR_CONTROL, bits(Float.NaN));
            ints.put(0, 12345);
            call("glLightModeliv", GL_LIGHT_MODEL_COLOR_CONTROL,
                    MemoryUtil.memAddress(ints));
            call("glLightModeli", GL_LIGHT_MODEL_COLOR_CONTROL, 12345);
            assertEquals(GL_SINGLE_COLOR, ctx.lightModel.colorControl);
            // Valid int neighbours still apply.
            call("glLightModeli", GL_LIGHT_MODEL_COLOR_CONTROL,
                    GL_SEPARATE_SPECULAR_COLOR);
            assertEquals(GL_SEPARATE_SPECULAR_COLOR, ctx.lightModel.colorControl);
        } finally {
            ctx.lightModel.colorControl = colorControlBefore;
            uninstallEntry(previousEntry);
            MemoryUtil.memFree(floats);
            MemoryUtil.memFree(ints);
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
