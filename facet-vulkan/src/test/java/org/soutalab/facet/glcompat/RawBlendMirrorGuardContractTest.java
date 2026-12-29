package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;
import org.soutalab.facet.glcompat.capture.DirectGlCaptureEntry;
import org.soutalab.facet.glcompat.capture.GlFn;
import org.soutalab.facet.vulkan.NativeRasterState;
import org.soutalab.facet.vulkan.lane2.RenderStateTable;

/**
 * Contract for the raw/capture blend routes: an invalid factor or equation is refused by
 * GLSM with GL_INVALID_ENUM, and the native raster and Lane 2 table mirrors must not move
 * to the refused value when the call is routed through the raw helpers or the capture
 * dispatch. A negative draw-buffer index on the indexed capture routes likewise
 * converges on GLSMBlend's GL_INVALID_VALUE instead of vanishing silently.
 */
final class RawBlendMirrorGuardContractTest {

    private static final int SRC_ALPHA = GL11.GL_SRC_ALPHA;
    private static final int ONE_MINUS_SRC_ALPHA = GL11.GL_ONE_MINUS_SRC_ALPHA;
    private static final int ONE = GL11.GL_ONE;
    private static final int ZERO = GL11.GL_ZERO;
    private static final int BAD_FACTOR = 0x0309;
    private static final int BAD_EQUATION = 0x8009;

    private static void assertBaseline(String message) {
        NativeRasterState raster = NativeRasterState.current();
        RenderStateTable table = RenderStateTable.current();
        assertEquals(SRC_ALPHA, raster.blendSrcRgb(), message);
        assertEquals(ONE_MINUS_SRC_ALPHA, raster.blendDstRgb(), message);
        assertEquals(ONE, raster.blendSrcAlpha(), message);
        assertEquals(ZERO, raster.blendDstAlpha(), message);
        assertEquals(GL14.GL_FUNC_ADD, raster.blendEquationRgb(), message);
        assertEquals(GL14.GL_FUNC_ADD, raster.blendEquationAlpha(), message);
        assertEquals(SRC_ALPHA, table.blendSrcRgb(), message);
        assertEquals(ONE_MINUS_SRC_ALPHA, table.blendDstRgb(), message);
        assertEquals(GL14.GL_FUNC_ADD, table.blendEquationRgb(), message);
    }

    @Test
    void nativeRasterBlendHelpersRefuseInvalidEnumsWithoutMovingMirrors() {
        NativeRasterState raster = NativeRasterState.current();
        RenderStateTable table = RenderStateTable.current();
        int savedNativeRgb = raster.blendSrcRgb();
        int savedNativeDst = raster.blendDstRgb();
        int savedNativeAlpha = raster.blendSrcAlpha();
        int savedNativeDstAlpha = raster.blendDstAlpha();
        int savedNativeEqRgb = raster.blendEquationRgb();
        int savedNativeEqAlpha = raster.blendEquationAlpha();
        int savedTableRgb = table.blendSrcRgb();
        int savedTableDst = table.blendDstRgb();
        int savedTableAlpha = table.blendSrcAlpha();
        int savedTableDstAlpha = table.blendDstAlpha();
        int savedTableEqRgb = table.blendEquationRgb();
        int savedTableEqAlpha = table.blendEquationAlpha();
        int savedGlsmSrcRgb = GLSMBlend.getBlendState().getSrcRgb();
        int savedGlsmDstRgb = GLSMBlend.getBlendState().getDstRgb();
        int savedGlsmSrcAlpha = GLSMBlend.getBlendState().getSrcAlpha();
        int savedGlsmDstAlpha = GLSMBlend.getBlendState().getDstAlpha();
        int savedGlsmEqRgb = GLSMBlend.getBlendState().getEquationRgb();
        int savedGlsmEqAlpha = GLSMBlend.getBlendState().getEquationAlpha();
        try {
            NativeRasterState.glBlendFuncSeparate(SRC_ALPHA, ONE_MINUS_SRC_ALPHA, ONE, ZERO);
            NativeRasterState.glBlendEquationSeparate(GL14.GL_FUNC_ADD, GL14.GL_FUNC_ADD);
            DirectGlExecutor.EXECUTOR.getError();

            NativeRasterState.glBlendFunc(BAD_FACTOR, ONE);
            assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError());
            assertBaseline("invalid raw glBlendFunc must not move native/table mirrors");
            NativeRasterState.glBlendFuncSeparate(SRC_ALPHA, BAD_FACTOR, ONE, ZERO);
            assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError());
            assertBaseline("invalid raw glBlendFuncSeparate must not move native/table mirrors");
            NativeRasterState.glBlendEquation(BAD_EQUATION);
            assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError());
            assertBaseline("invalid raw glBlendEquation must not move native/table mirrors");
            NativeRasterState.glBlendEquationSeparate(GL14.GL_FUNC_ADD, BAD_EQUATION);
            assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError());
            assertBaseline("invalid raw glBlendEquationSeparate must not move native/table mirrors");

            DirectGlCaptureEntry.blendFuncSeparateIndexed(0, SRC_ALPHA, BAD_FACTOR, ONE, ZERO);
            assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError());
            assertBaseline("invalid indexed blend func must not move native/table mirrors");
            DirectGlCaptureEntry.blendEquationIndexed(0, GL14.GL_FUNC_ADD, BAD_EQUATION);
            assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError());
            assertBaseline("invalid indexed blend equation must not move native/table mirrors");

            DirectGlCaptureEntry.blendFuncSeparateIndexed(-1, SRC_ALPHA, ONE_MINUS_SRC_ALPHA, ONE, ZERO);
            assertEquals(GL11.GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                    "a negative indexed blend buffer records GL_INVALID_VALUE");
            assertBaseline("negative indexed blend func must not move native/table mirrors");
            DirectGlCaptureEntry.blendEquationIndexed(-1, GL14.GL_FUNC_ADD, GL14.GL_FUNC_ADD);
            assertEquals(GL11.GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                    "a negative indexed blend equation buffer records GL_INVALID_VALUE");
            assertBaseline("negative indexed blend equation must not move native/table mirrors");
            // Factor/equation validation keeps its precedence over the
            // buffer check, exactly as on the GLSM seat.
            DirectGlCaptureEntry.blendFuncSeparateIndexed(-1, BAD_FACTOR, ONE, ONE, ZERO);
            assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "an invalid factor records GL_INVALID_ENUM before the buffer check");
            assertBaseline("doubly-invalid indexed blend func must not move mirrors");

            NativeRasterState.glBlendFunc(0x88F9, ONE_MINUS_SRC_ALPHA);
            assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError());
            assertEquals(0x88F9, raster.blendSrcRgb(),
                    "valid raw blend factors still reach the native mirror");
        } finally {
            GLSMBlend.glBlendFuncSeparate(savedGlsmSrcRgb, savedGlsmDstRgb, savedGlsmSrcAlpha, savedGlsmDstAlpha);
            GLSMBlend.glBlendEquationSeparate(savedGlsmEqRgb, savedGlsmEqAlpha);
            raster.blendFunc(savedNativeRgb, savedNativeDst, savedNativeAlpha, savedNativeDstAlpha);
            raster.blendEquation(savedNativeEqRgb, savedNativeEqAlpha);
            table.setBlendFuncSeparate(savedTableRgb, savedTableDst, savedTableAlpha, savedTableDstAlpha);
            table.setBlendEquation(savedTableEqRgb, savedTableEqAlpha);
            DirectGlExecutor.EXECUTOR.getError();
        }
    }

    @Test
    void captureBlendDispatchRefusesInvalidEnumsWithoutMovingNativeMirror() throws Exception {
        var ctor = DirectGlCaptureEntry.class.getDeclaredConstructor();
        ctor.setAccessible(true);
        Field installed = DirectGlCaptureEntry.class.getDeclaredField("installed");
        installed.setAccessible(true);
        DirectGlCaptureEntry previousInstalled = (DirectGlCaptureEntry) installed.get(null);
        DirectGlCaptureEntry stub = ctor.newInstance();
        installed.set(null, stub);
        NativeRasterState raster = NativeRasterState.current();
        RenderStateTable table = RenderStateTable.current();
        int savedNativeRgb = raster.blendSrcRgb();
        int savedNativeDst = raster.blendDstRgb();
        int savedNativeAlpha = raster.blendSrcAlpha();
        int savedNativeDstAlpha = raster.blendDstAlpha();
        int savedNativeEqRgb = raster.blendEquationRgb();
        int savedNativeEqAlpha = raster.blendEquationAlpha();
        int savedTableRgb = table.blendSrcRgb();
        int savedTableDst = table.blendDstRgb();
        int savedTableAlpha = table.blendSrcAlpha();
        int savedTableDstAlpha = table.blendDstAlpha();
        int savedTableEqRgb = table.blendEquationRgb();
        int savedTableEqAlpha = table.blendEquationAlpha();
        int savedGlsmSrcRgb = GLSMBlend.getBlendState().getSrcRgb();
        int savedGlsmDstRgb = GLSMBlend.getBlendState().getDstRgb();
        int savedGlsmSrcAlpha = GLSMBlend.getBlendState().getSrcAlpha();
        int savedGlsmDstAlpha = GLSMBlend.getBlendState().getDstAlpha();
        int savedGlsmEqRgb = GLSMBlend.getBlendState().getEquationRgb();
        int savedGlsmEqAlpha = GLSMBlend.getBlendState().getEquationAlpha();
        try {
            NativeRasterState.glBlendFuncSeparate(SRC_ALPHA, ONE_MINUS_SRC_ALPHA, ONE, ZERO);
            NativeRasterState.glBlendEquationSeparate(GL14.GL_FUNC_ADD, GL14.GL_FUNC_ADD);
            DirectGlExecutor.EXECUTOR.getError();

            call(stub, "glBlendFunc", BAD_FACTOR, ONE);
            assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError());
            assertBaseline("invalid captured glBlendFunc must not move native/table mirrors");
            call(stub, "glBlendFuncSeparate", SRC_ALPHA, BAD_FACTOR, ONE, ZERO);
            assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError());
            assertBaseline("invalid captured glBlendFuncSeparate must not move native/table mirrors");
            call(stub, "glBlendEquation", BAD_EQUATION);
            assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError());
            assertBaseline("invalid captured glBlendEquation must not move native/table mirrors");
            call(stub, "glBlendEquationSeparate", GL14.GL_FUNC_ADD, BAD_EQUATION);
            assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError());
            assertBaseline("invalid captured glBlendEquationSeparate must not move native/table mirrors");

            call(stub, "glBlendFunc", 0x88F9, ONE_MINUS_SRC_ALPHA);
            assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError());
            assertEquals(0x88F9, raster.blendSrcRgb(),
                    "a valid captured blend func still reaches the native mirror");
        } finally {
            installed.set(null, previousInstalled);
            GLSMBlend.glBlendFuncSeparate(savedGlsmSrcRgb, savedGlsmDstRgb, savedGlsmSrcAlpha, savedGlsmDstAlpha);
            GLSMBlend.glBlendEquationSeparate(savedGlsmEqRgb, savedGlsmEqAlpha);
            raster.blendFunc(savedNativeRgb, savedNativeDst, savedNativeAlpha, savedNativeDstAlpha);
            raster.blendEquation(savedNativeEqRgb, savedNativeEqAlpha);
            table.setBlendFuncSeparate(savedTableRgb, savedTableDst, savedTableAlpha, savedTableDstAlpha);
            table.setBlendEquation(savedTableEqRgb, savedTableEqAlpha);
            DirectGlExecutor.EXECUTOR.getError();
        }
    }

    private static void call(DirectGlCaptureEntry entry, String name, long... callArgs) throws Exception {
        Method dispatch = DirectGlCaptureEntry.class.getDeclaredMethod(
                "dispatchArgs", GlFn.class, long[].class);
        dispatch.setAccessible(true);
        long[] args = new long[16];
        System.arraycopy(callArgs, 0, args, 0, callArgs.length);
        dispatch.invoke(entry, DirectGlCaptureEntry.row(DirectGlCaptureEntry.ids().get(name)), args);
    }
}
