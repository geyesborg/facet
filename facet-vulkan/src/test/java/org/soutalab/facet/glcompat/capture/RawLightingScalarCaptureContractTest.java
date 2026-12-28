package org.soutalab.facet.glcompat.capture;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.glcompat.GLStateManager;
import org.soutalab.facet.glcompat.GLSMLighting;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;

/**
 * Raw lighting scalar routing contract (e99): glLightf/glMaterialf and family sat in
 * the capture no-op table with no route and in the transformer's VOID_NOOPS, so a mod
 * setting spot/material state straight through GL11 never reached the GLSMLighting
 * seats the mirrored path writes. The capture route must land in those seats, and a
 * bad light/face must be dropped (GL error case), never thrown into the caller.
 */
final class RawLightingScalarCaptureContractTest {

    private static final int GL_LIGHT0 = 0x4000;
    private static final int GL_SPOT_CUTOFF = 0x1206;
    private static final int GL_FRONT = 0x0404;
    private static final int GL_SHININESS = 0x1601;

    // The refused calls below record GL_INVALID_ENUM in the shared error
    // slot; drain it so later tests do not read this test's error.
    @AfterEach
    void drainErrorSlot() {
        DirectGlExecutor.EXECUTOR.getError();
    }

    @Test
    void captureRouteRecordsLightAndMaterialScalars() throws Exception {
        float cutoffBefore = GLStateManager.ctx().lightDataStates[0].spotCutoff;
        float shininessBefore = GLStateManager.ctx().frontMaterial.shininess;
        installEntry();
        try {
            call("glLightf", GL_LIGHT0, GL_SPOT_CUTOFF, bits(42.5f));
            assertEquals(42.5f, GLStateManager.ctx().lightDataStates[0].spotCutoff, 1e-6f);
            call("glMaterialf", GL_FRONT, GL_SHININESS, bits(17.25f));
            assertEquals(17.25f, GLStateManager.ctx().frontMaterial.shininess, 1e-6f);
            // GL error cases: dropped, not thrown (the seats index/throw unchecked).
            call("glLightf", GL_LIGHT0 + 99, GL_SPOT_CUTOFF, bits(1.0f));
            call("glMaterialf", 0x9999, GL_SHININESS, bits(1.0f));
            assertEquals(42.5f, GLStateManager.ctx().lightDataStates[0].spotCutoff, 1e-6f);
            assertEquals(17.25f, GLStateManager.ctx().frontMaterial.shininess, 1e-6f);
        } finally {
            GLSMLighting.glLightf(GL_LIGHT0, GL_SPOT_CUTOFF, cutoffBefore);
            GLSMLighting.glMaterialf(GL_FRONT, GL_SHININESS, shininessBefore);
            uninstallEntry();
        }
    }

    private static long bits(float value) {
        return Float.floatToRawIntBits(value) & 0xFFFF_FFFFL;
    }

    // Same reflection harness as the blend-colour contract test (q-1174).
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
