package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;
import org.soutalab.facet.glcompat.stacks.BlendStateStack;

/**
 * Contract for the GLSM blend setters' enum validation: undefined blend factors and
 * blend equations are GL_INVALID_ENUM, leave the cached blend state unchanged, and
 * follow the display-list convention (recorded in GL_COMPILE without a compile-time
 * error, refused with GL_INVALID_ENUM on replay).
 */
final class GLSMBlendEnumContractTest {

    private static final int SRC_ALPHA = GL11.GL_SRC_ALPHA;
    private static final int ONE_MINUS_SRC_ALPHA = GL11.GL_ONE_MINUS_SRC_ALPHA;
    private static final int ONE = GL11.GL_ONE;
    private static final int ZERO = GL11.GL_ZERO;

    private static BlendStateStack baselineState() {
        GLSMBlend.glBlendFuncSeparate(SRC_ALPHA, ONE_MINUS_SRC_ALPHA, ONE, ZERO);
        GLSMBlend.glBlendEquationSeparate(GL14.GL_FUNC_ADD, GL14.GL_FUNC_ADD);
        return GLSMBlend.getBlendState();
    }

    private static void assertBaseline(BlendStateStack blend, String message) {
        assertEquals(SRC_ALPHA, blend.getSrcRgb(), message);
        assertEquals(ONE_MINUS_SRC_ALPHA, blend.getDstRgb(), message);
        assertEquals(ONE, blend.getSrcAlpha(), message);
        assertEquals(ZERO, blend.getDstAlpha(), message);
        assertEquals(GL14.GL_FUNC_ADD, blend.getEquationRgb(), message);
        assertEquals(GL14.GL_FUNC_ADD, blend.getEquationAlpha(), message);
    }

    @Test
    void undefinedFactorsAndEquationsRecordInvalidEnumInBothCacheModes() {
        boolean savedBypass = GLStateManager.BYPASS_CACHE;
        try {
            GLStateManager.BYPASS_CACHE = false;
            BlendStateStack blend = baselineState();
            DirectGlExecutor.EXECUTOR.getError();

            int[] badFactors = {2, 0x0309, 0x8006, 0x88F8, -1};
            int[] badEquations = {0, 0x8005, 0x8009, 0x800C, -1};
            for (boolean bypass : new boolean[] {false, true}) {
                GLStateManager.BYPASS_CACHE = bypass;
                for (int bad : badFactors) {
                    GLSMBlend.glBlendFunc(bad, ONE);
                    assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                            "invalid src factor must record GL_INVALID_ENUM (BYPASS_CACHE=" + bypass + ")");
                    assertBaseline(blend, "invalid src factor must leave the cached blend func unchanged");
                    GLSMBlend.glBlendFunc(ONE, bad);
                    assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError());
                    assertBaseline(blend, "invalid dst factor must leave the cached blend func unchanged");
                    GLSMBlend.glBlendFuncSeparate(bad, ONE_MINUS_SRC_ALPHA, ONE, ZERO);
                    assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError());
                    assertBaseline(blend, "invalid separate src factor must leave state unchanged");
                    GLSMBlend.glBlendFuncSeparatei(0, SRC_ALPHA, bad, ONE, ZERO);
                    assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError());
                    assertBaseline(blend, "invalid buffer-0 indexed factor must leave state unchanged");
                    GLSMBlend.glBlendFuncSeparatei(1, SRC_ALPHA, ONE_MINUS_SRC_ALPHA, bad, ZERO);
                    assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError());
                }
                for (int bad : badEquations) {
                    GLSMBlend.glBlendEquation(bad);
                    assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                            "invalid equation must record GL_INVALID_ENUM (BYPASS_CACHE=" + bypass + ")");
                    assertBaseline(blend, "invalid equation must leave the cached equation unchanged");
                    GLSMBlend.glBlendEquationSeparate(bad, GL14.GL_FUNC_ADD);
                    assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError());
                    assertBaseline(blend, "invalid separate equation must leave state unchanged");
                    GLSMBlend.glBlendEquationSeparatei(0, GL14.GL_FUNC_ADD, bad);
                    assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError());
                    assertBaseline(blend, "invalid buffer-0 indexed equation must leave state unchanged");
                    GLSMBlend.glBlendEquationSeparatei(1, bad, GL14.GL_FUNC_ADD);
                    assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError());
                }
            }

            GLStateManager.BYPASS_CACHE = false;
            GLSMBlend.glBlendFuncSeparate(0x88F9, ONE_MINUS_SRC_ALPHA, 0x8589, ZERO);
            assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                    "valid dual-source factors still land");
            assertEquals(0x88F9, blend.getSrcRgb());
            GLSMBlend.glBlendEquationSeparate(GL14.GL_FUNC_SUBTRACT, GL14.GL_MAX);
            assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError());
            assertEquals(GL14.GL_FUNC_SUBTRACT, blend.getEquationRgb());
            assertEquals(GL14.GL_MAX, blend.getEquationAlpha());
        } finally {
            GLStateManager.BYPASS_CACHE = savedBypass;
            GLSMBlend.glBlendFuncSeparate(SRC_ALPHA, ONE_MINUS_SRC_ALPHA, ONE, ZERO);
            GLSMBlend.glBlendEquationSeparate(GL14.GL_FUNC_ADD, GL14.GL_FUNC_ADD);
            DirectGlExecutor.EXECUTOR.getError();
        }
    }

    @Test
    void undefinedBlendInDisplayListErrorsOnReplayNotOnCompile() {
        int listId = 780223;
        boolean savedBypass = GLStateManager.BYPASS_CACHE;
        try {
            GLStateManager.BYPASS_CACHE = false;
            BlendStateStack blend = baselineState();
            DirectGlExecutor.EXECUTOR.getError();

            DisplayListManager.glNewList(listId, GL11.GL_COMPILE);
            GLSMBlend.glBlendFunc(0x0309, ONE);
            DisplayListManager.glEndList();
            assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                    "compiling a refused blend call records no error; it has not executed");
            DisplayListManager.glCallList(listId);
            assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "replaying a refused blend call records GL_INVALID_ENUM");
            assertBaseline(blend, "replaying a refused blend call must not move cached state");
        } finally {
            GLStateManager.BYPASS_CACHE = savedBypass;
            DisplayListManager.glDeleteLists(listId, 1);
            DisplayListManager.abortIfLeaked();
            GLSMBlend.glBlendFuncSeparate(SRC_ALPHA, ONE_MINUS_SRC_ALPHA, ONE, ZERO);
            GLSMBlend.glBlendEquationSeparate(GL14.GL_FUNC_ADD, GL14.GL_FUNC_ADD);
            DirectGlExecutor.EXECUTOR.getError();
        }
    }
}
