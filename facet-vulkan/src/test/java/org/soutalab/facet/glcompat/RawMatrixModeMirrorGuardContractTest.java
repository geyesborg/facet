package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;
import org.soutalab.facet.glcompat.capture.DirectGlCaptureEntry;
import org.soutalab.facet.glcompat.capture.GlFn;
import org.soutalab.facet.vulkan.lane2.Lane2StateMirror;

/**
 * Contract for the raw matrix-mode capture route: an undefined glMatrixMode enum is
 * refused by GLSM with GL_INVALID_ENUM and must not move the Lane 2 mirror to the old
 * MODELVIEW fallback; defined modes (including GL_COLOR's existing fallback) still land.
 */
final class RawMatrixModeMirrorGuardContractTest {

    private static final int GL_MODELVIEW = 0x1700;
    private static final int GL_PROJECTION = 0x1701;
    private static final int GL_TEXTURE = 0x1702;
    private static final int GL_COLOR = 0x1800;
    private static final int GL_INVALID_ENUM = 0x0500;

    private static void call(DirectGlCaptureEntry entry, String name, long... callArgs) throws Exception {
        Method dispatch = DirectGlCaptureEntry.class.getDeclaredMethod(
                "dispatchArgs", GlFn.class, long[].class);
        dispatch.setAccessible(true);
        long[] args = new long[16];
        System.arraycopy(callArgs, 0, args, 0, callArgs.length);
        dispatch.invoke(entry, DirectGlCaptureEntry.row(DirectGlCaptureEntry.ids().get(name)), args);
    }

    @Test
    void undefinedMatrixModeDoesNotMoveTheLane2Mirror() throws Exception {
        var ctor = DirectGlCaptureEntry.class.getDeclaredConstructor();
        ctor.setAccessible(true);
        Field installed = DirectGlCaptureEntry.class.getDeclaredField("installed");
        installed.setAccessible(true);
        DirectGlCaptureEntry previousInstalled = (DirectGlCaptureEntry) installed.get(null);
        DirectGlCaptureEntry stub = ctor.newInstance();
        installed.set(null, stub);
        Lane2StateMirror mirror = Lane2StateMirror.current();
        int savedMirrorMode = mirror.matrixMode();
        int savedGlsmMode = GLStateManager.ctx().matrixMode.getMode();
        boolean savedBypass = GLStateManager.BYPASS_CACHE;
        GLStateManager.setDrawableGLHolder(Thread.currentThread());
        try {
            GLStateManager.BYPASS_CACHE = false;
            call(stub, "glMatrixMode", GL_PROJECTION);
            DirectGlExecutor.EXECUTOR.getError();
            assertEquals(GL_PROJECTION, mirror.matrixMode());

            call(stub, "glMatrixMode", 0x9999);
            assertEquals(GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "an undefined matrix mode records GL_INVALID_ENUM");
            assertEquals(GL_PROJECTION, mirror.matrixMode(),
                    "a refused matrix mode must leave the Lane 2 mirror unchanged");
            assertEquals(GL_PROJECTION, GLStateManager.ctx().matrixMode.getMode(),
                    "a refused matrix mode must leave the GLSM mode unchanged");

            call(stub, "glMatrixMode", GL_TEXTURE);
            assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError());
            assertEquals(GL_TEXTURE, mirror.matrixMode(),
                    "a defined matrix mode still reaches the Lane 2 mirror");
            call(stub, "glMatrixMode", GL_COLOR);
            assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                    "GL_COLOR stays a defined matrix mode");
            assertEquals(GL_MODELVIEW, mirror.matrixMode(),
                    "GL_COLOR keeps the mirror's existing MODELVIEW fallback");
            call(stub, "glMatrixMode", GL_MODELVIEW);
            assertEquals(GL_MODELVIEW, mirror.matrixMode());
        } finally {
            installed.set(null, previousInstalled);
            GLStateManager.BYPASS_CACHE = false;
            GLSMMatrices.glMatrixMode(savedGlsmMode);
            mirror.setMatrixMode(savedMirrorMode);
            GLStateManager.BYPASS_CACHE = savedBypass;
            DirectGlExecutor.EXECUTOR.getError();
        }
    }
}
