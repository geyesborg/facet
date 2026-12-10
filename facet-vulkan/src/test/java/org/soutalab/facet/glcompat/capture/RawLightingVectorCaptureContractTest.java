package org.soutalab.facet.glcompat.capture;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;

import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;
import org.soutalab.facet.glcompat.GLStateManager;
import org.soutalab.facet.glcompat.GLSMLighting;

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

    @Test
    void captureRouteRecordsLightingVectors() throws Exception {
        var ctx = GLStateManager.ctx();
        float spotX = ctx.lightDataStates[0].spotDirection.x;
        float diffuseR = ctx.frontMaterial.diffuse.x;
        float ambientR = ctx.lightModel.ambient.x;
        float twoSide = ctx.lightModel.twoSide;
        ByteBuffer floats = MemoryUtil.memAlloc(64);
        ByteBuffer ints = MemoryUtil.memAlloc(64);
        installEntry();
        try {
            FloatBuffer f = floats.asFloatBuffer();
            f.put(0, 0.25f).put(1, -0.5f).put(2, 0.75f).put(3, 1.0f);
            long addr = MemoryUtil.memAddress(floats);
            // A pname the old hint route dropped entirely.
            call("glLightfv", GL_LIGHT0, GL_SPOT_DIRECTION, addr);
            assertEquals(0.25f, ctx.lightDataStates[0].spotDirection.x, 1e-6f);
            assertEquals(-0.5f, ctx.lightDataStates[0].spotDirection.y, 1e-6f);
            call("glMaterialfv", GL_FRONT, GL_DIFFUSE, addr);
            assertEquals(0.25f, ctx.frontMaterial.diffuse.x, 1e-6f);
            call("glLightModelfv", GL_LIGHT_MODEL_AMBIENT, addr);
            assertEquals(0.25f, ctx.lightModel.ambient.x, 1e-6f);
            IntBuffer i = ints.asIntBuffer();
            i.put(0, 1);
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
            GLSMLighting.glLight(GL_LIGHT0, GL_SPOT_DIRECTION,
                    FloatBuffer.wrap(new float[] {spotX, ctx.lightDataStates[0].spotDirection.y,
                            ctx.lightDataStates[0].spotDirection.z}));
            ctx.frontMaterial.diffuse.x = diffuseR;
            ctx.lightModel.ambient.x = ambientR;
            ctx.lightModel.twoSide = twoSide;
            MemoryUtil.memFree(floats);
            MemoryUtil.memFree(ints);
            uninstallEntry();
        }
    }

    private static void installEntry() throws Exception {
        var ctor = DirectGlCaptureEntry.class.getDeclaredConstructor();
        ctor.setAccessible(true);
        Field installed = DirectGlCaptureEntry.class.getDeclaredField("installed");
        installed.setAccessible(true);
        installed.set(null, ctor.newInstance());
    }

    private static void uninstallEntry() throws Exception {
        Field installed = DirectGlCaptureEntry.class.getDeclaredField("installed");
        installed.setAccessible(true);
        installed.set(null, null);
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
