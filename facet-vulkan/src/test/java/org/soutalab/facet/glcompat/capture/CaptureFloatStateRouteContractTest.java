package org.soutalab.facet.glcompat.capture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.glcompat.GLSMTextures;
import org.soutalab.facet.glcompat.GLStateManager;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;
import org.soutalab.facet.vulkan.NativeRasterState;
import org.soutalab.facet.vulkan.PixelUnpackState;

/**
 * e86: glPointSize / glSampleCoverage / glPixelStoref were SEM_NOOP rows in the
 * capture table. Floats never reach the no-op slots, so a raw caller's value was
 * dropped even though the GLSM seats exist (and SEM_PIXEL_STORE already handled
 * the f spelling). Real A_FLOAT rows now marshal the values to the seats.
 */
final class CaptureFloatStateRouteContractTest {

    private static final int GL_UNPACK_ALIGNMENT = 0x0CF5;

    @Test
    void captureRoutesRecordFloatState() throws Exception {
        installEntry();
        DirectGlExecutor.EXECUTOR.getError();
        int alignmentBefore = PixelUnpackState.current().pixelStoreValue(GL_UNPACK_ALIGNMENT);
        try {
            call("glPointSize", bits(3.5f));
            assertEquals(3.5f, GLStateManager.ctx().pointState.getSize(), 1e-6f);

            call("glSampleCoverage", bits(0.25f), 1L);
            assertEquals(0.25f, GLStateManager.ctx().sampleCoverageValue, 1e-6f);
            assertTrue(GLStateManager.ctx().sampleCoverageInvert);

            call("glPixelStoref", GL_UNPACK_ALIGNMENT, bits(2.0f));
            assertEquals(2, PixelUnpackState.current().pixelStoreValue(GL_UNPACK_ALIGNMENT));

            assertTrue(DirectGlCaptureEntry.isImplemented("glPointSize"));
            assertTrue(DirectGlCaptureEntry.isImplemented("glSampleCoverage"));
            assertTrue(DirectGlCaptureEntry.isImplemented("glPixelStoref"));
        } finally {
            NativeRasterState.glSampleCoverage(1.0f, false);
            GLSMTextures.glPixelStorei(GL_UNPACK_ALIGNMENT, alignmentBefore);
            DirectGlExecutor.EXECUTOR.getError();
            uninstallEntry();
        }
    }

    @Test
    void transformerDoorRecordsSampleCoverage() {
        try {
            NativeRasterState.glSampleCoverage(0.5f, true);
            assertEquals(0.5f, GLStateManager.ctx().sampleCoverageValue, 1e-6f);
            assertTrue(GLStateManager.ctx().sampleCoverageInvert);
        } finally {
            NativeRasterState.glSampleCoverage(1.0f, false);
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
