package org.soutalab.facet.glcompat.capture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.glcompat.GLSMQueries;
import org.soutalab.facet.glcompat.GLStateManager;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;
import org.soutalab.facet.vulkan.NativeRasterState;

/**
 * q-1185: glProvokingVertex / glClampColor were dropped on every route
 * (transformer VOID_NOOPS, capture no-op rows with no route, empty executor
 * sink), so the state and its queries had no seat. Direct capture routes
 * (deliberately no new SEM: 92-96 is the in-flight #989/#990/#991 band) and
 * transformer doors now record into GLContextState.
 */
final class ProvokingClampSeatContractTest {

    private static final int GL_FIRST_VERTEX_CONVENTION = 0x8E4D;
    private static final int GL_LAST_VERTEX_CONVENTION = 0x8E4E;
    private static final int GL_CLAMP_READ_COLOR = 0x891C;
    private static final int GL_FIXED_ONLY = 0x891D;
    private static final int GL_TRUE = 1;
    private static final int GL_FALSE = 0;
    private static final int GL_INVALID_ENUM = 0x0500;

    @AfterEach
    void drainRecordedRefusalErrors() {
        // A refused mode records GL_INVALID_ENUM on the shared executor;
        // drain it so no pending error leaks into a later test class.
        DirectGlExecutor.EXECUTOR.getError();
    }

    @Test
    void captureRoutesRecordProvokingAndClamp() throws Exception {
        installEntry();
        try {
            call("glProvokingVertex", GL_FIRST_VERTEX_CONVENTION);
            assertEquals(GL_FIRST_VERTEX_CONVENTION, GLStateManager.ctx().provokingVertexMode);
            assertEquals(GL_FIRST_VERTEX_CONVENTION, GLSMQueries.glGetInteger(0x8E4F));

            // Invalid mode must not overwrite the recorded convention, and
            // the refusal records GL_INVALID_ENUM instead of dropping silently.
            call("glProvokingVertex", 0x1234);
            assertEquals(GL_FIRST_VERTEX_CONVENTION, GLStateManager.ctx().provokingVertexMode);
            assertEquals(GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "a refused mode records GL_INVALID_ENUM");

            call("glClampColor", GL_CLAMP_READ_COLOR, GL_FALSE);
            assertEquals(GL_FALSE, GLStateManager.ctx().clampReadColor);
            assertEquals(GL_FALSE, GLSMQueries.glGetInteger(GL_CLAMP_READ_COLOR));

            assertTrue(DirectGlCaptureEntry.isImplemented("glProvokingVertex"));
            assertTrue(DirectGlCaptureEntry.isImplemented("glClampColor"));
        } finally {
            NativeRasterState.glProvokingVertex(GL_LAST_VERTEX_CONVENTION);
            NativeRasterState.glClampColor(GL_CLAMP_READ_COLOR, GL_FIXED_ONLY);
            uninstallEntry();
        }
    }

    @Test
    void transformerDoorsRecordState() {
        try {
            NativeRasterState.glProvokingVertex(GL_FIRST_VERTEX_CONVENTION);
            NativeRasterState.glClampColor(0x891A, GL_FALSE);
            assertEquals(GL_FIRST_VERTEX_CONVENTION, GLStateManager.ctx().provokingVertexMode);
            assertEquals(GL_FALSE, GLStateManager.ctx().clampVertexColor);
        } finally {
            NativeRasterState.glProvokingVertex(GL_LAST_VERTEX_CONVENTION);
            NativeRasterState.glClampColor(0x891A, GL_TRUE);
        }
    }

    // Same reflection harness as CaptureFloatStateRouteContractTest (e86).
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
