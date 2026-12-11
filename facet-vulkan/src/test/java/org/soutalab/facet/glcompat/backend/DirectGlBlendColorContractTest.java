package org.soutalab.facet.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.glcompat.GLStateManager;
import org.soutalab.facet.glcompat.capture.DirectGlCaptureEntry;
import org.soutalab.facet.glcompat.capture.GlFn;
import org.soutalab.facet.vulkan.NativeRasterState;

/**
 * glBlendColor routing contract (q-1174): the capture table used to no-op the call and
 * the transformer had no adapter case, so a raw glBlendColor never reached the GLSM
 * record or the Lane 3 tracker - CONSTANT_COLOR blending kept the initial (0,0,0,0)
 * constants and the GL_BLEND_COLOR query answered zeros. Both raw routes must land in
 * the GLSM blend state (which also feeds the tracker via the executor).
 */
final class DirectGlBlendColorContractTest {

    @Test
    void captureRouteRecordsTheConstantColour() throws Exception {
        installEntry();
        try {
            call("glBlendColor", bits(0.25f), bits(0.5f), bits(0.75f), bits(1.0f));
            assertEquals(0.25f, GLStateManager.ctx().blendState.getBlendColorR(), 1e-6f);
            assertEquals(0.5f, GLStateManager.ctx().blendState.getBlendColorG(), 1e-6f);
            assertEquals(0.75f, GLStateManager.ctx().blendState.getBlendColorB(), 1e-6f);
            assertEquals(1.0f, GLStateManager.ctx().blendState.getBlendColorA(), 1e-6f);
        } finally {
            NativeRasterState.glBlendColor(0f, 0f, 0f, 0f);
            uninstallEntry();
        }
    }

    @Test
    void transformerDoorRecordsTheConstantColour() {
        try {
            NativeRasterState.glBlendColor(0.125f, 0.375f, 0.625f, 0.875f);
            assertEquals(0.125f, GLStateManager.ctx().blendState.getBlendColorR(), 1e-6f);
            assertEquals(0.875f, GLStateManager.ctx().blendState.getBlendColorA(), 1e-6f);
        } finally {
            NativeRasterState.glBlendColor(0f, 0f, 0f, 0f);
        }
    }

    private static long bits(float value) {
        return Float.floatToRawIntBits(value) & 0xFFFF_FFFFL;
    }

    // Same reflection harness as GenSeatFormContractTest.
    private static void installEntry() throws Exception {
        var ctor = DirectGlCaptureEntry.class.getDeclaredConstructor();
        ctor.setAccessible(true);
        DirectGlCaptureEntry stub = ctor.newInstance();
        Field installed = DirectGlCaptureEntry.class.getDeclaredField("installed");
        installed.setAccessible(true);
        installed.set(null, stub);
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
