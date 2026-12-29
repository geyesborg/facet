package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;
import org.soutalab.facet.glcompat.stacks.BlendStateStack;
import org.soutalab.facet.glcompat.stacks.ColorMaskStack;

/**
 * Contract for the indexed blend/colour-mask buffer index: a buffer below 0
 * or at/above the advertised GL_MAX_DRAW_BUFFERS (8) is GL_INVALID_VALUE,
 * moves no cached state, unknown marking, or batch generation, in both cache
 * modes and on the RenderSystem route. Buffer 7 stays valid. Display lists
 * record first: GL_COMPILE is silent and errors on replay,
 * GL_COMPILE_AND_EXECUTE errors at once and again on replay. An undefined
 * factor/equation keeps its GL_INVALID_ENUM precedence over the index.
 */
final class IndexedBlendBufferIndexRefusalErrorContractTest {

    private static final int SRC_ALPHA = GL11.GL_SRC_ALPHA;
    private static final int ONE_MINUS_SRC_ALPHA = GL11.GL_ONE_MINUS_SRC_ALPHA;
    private static final int ONE = GL11.GL_ONE;
    private static final int ZERO = GL11.GL_ZERO;

    private static void baseline() {
        GLSMBlend.glBlendFuncSeparate(SRC_ALPHA, ONE_MINUS_SRC_ALPHA, ONE, ZERO);
        GLSMBlend.glBlendEquationSeparate(GL14.GL_FUNC_ADD, GL14.GL_FUNC_ADD);
        GLSMBlend.glColorMask(true, true, true, true);
        GLSMBlend.getBlendState().clearFuncUnknownState();
        GLSMBlend.getBlendState().clearEquationUnknownState();
        GLSMBlend.getColorMask().clearMaskUnknownState();
        DirectGlExecutor.EXECUTOR.getError();
    }

    private static void assertStanding(String message) {
        BlendStateStack blend = GLSMBlend.getBlendState();
        ColorMaskStack mask = GLSMBlend.getColorMask();
        assertEquals(SRC_ALPHA, blend.getSrcRgb(), message);
        assertEquals(ONE_MINUS_SRC_ALPHA, blend.getDstRgb(), message);
        assertEquals(ONE, blend.getSrcAlpha(), message);
        assertEquals(ZERO, blend.getDstAlpha(), message);
        assertEquals(GL14.GL_FUNC_ADD, blend.getEquationRgb(), message);
        assertEquals(GL14.GL_FUNC_ADD, blend.getEquationAlpha(), message);
        assertTrue(mask.red && mask.green && mask.blue && mask.alpha, message);
        assertFalse(blend.isFuncUnknown(), message);
        assertFalse(blend.isEquationUnknown(), message);
        assertFalse(mask.isMaskUnknown(), message);
    }

    @Test
    void outOfRangeBufferRecordsInvalidValueAndMovesNothingInBothCacheModes() {
        boolean savedBypass = GLStateManager.BYPASS_CACHE;
        try {
            GLStateManager.BYPASS_CACHE = false;
            baseline();
            int generation = GLStateManager.ctx().batchStateGeneration;
            for (boolean bypass : new boolean[] {false, true}) {
                GLStateManager.BYPASS_CACHE = bypass;
                for (int buf : new int[] {-1, -8, 8, 100, Integer.MAX_VALUE}) {
                    GLSMBlend.glColorMaski(buf, false, false, false, false);
                    assertEquals(GL11.GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                            "glColorMaski buffer " + buf + " (BYPASS_CACHE=" + bypass + ")");
                    assertStanding("refused glColorMaski must move nothing");
                    GLSMBlend.glBlendFuncSeparatei(buf, ONE, ZERO, ONE, ZERO);
                    assertEquals(GL11.GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                            "glBlendFuncSeparatei buffer " + buf);
                    assertStanding("refused glBlendFuncSeparatei must move nothing");
                    GLSMBlend.glBlendEquationSeparatei(buf, GL14.GL_MIN, GL14.GL_MAX);
                    assertEquals(GL11.GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                            "glBlendEquationSeparatei buffer " + buf);
                    assertStanding("refused glBlendEquationSeparatei must move nothing");
                    RenderSystem.blendFuncSeparatei(buf, ONE, ZERO, ONE, ZERO);
                    assertEquals(GL11.GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                            "RenderSystem.blendFuncSeparatei buffer " + buf);
                    assertStanding("refused RenderSystem write must move nothing");
                }
                assertEquals(generation, GLStateManager.ctx().batchStateGeneration,
                        "a refused indexed call must not move the batch generation");
            }

            // Precedence: an undefined factor/equation is still GL_INVALID_ENUM,
            // even with an out-of-range buffer.
            GLStateManager.BYPASS_CACHE = false;
            GLSMBlend.glBlendFuncSeparatei(8, 0x0309, ZERO, ONE, ZERO);
            assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError());
            GLSMBlend.glBlendEquationSeparatei(-1, 0x8005, GL14.GL_FUNC_ADD);
            assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError());
            assertStanding("precedence refusals must move nothing");

            // Boundary: buffer 7, the last advertised draw buffer, stays valid
            // on every indexed spelling and marks the cache unknown as before.
            GLSMBlend.glColorMaski(7, false, true, true, true);
            assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                    "buffer 7 colour mask stays valid");
            assertTrue(GLSMBlend.getColorMask().isMaskUnknown());
            GLSMBlend.glBlendFuncSeparatei(7, ONE, ZERO, ONE, ZERO);
            assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                    "buffer 7 blend func stays valid");
            assertTrue(GLSMBlend.getBlendState().isFuncUnknown());
            GLSMBlend.glBlendEquationSeparatei(7, GL14.GL_MIN, GL14.GL_MAX);
            assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                    "buffer 7 blend equation stays valid");
            assertTrue(GLSMBlend.getBlendState().isEquationUnknown());
        } finally {
            GLStateManager.BYPASS_CACHE = savedBypass;
            baseline();
        }
    }

    @Test
    void outOfRangeBufferInDisplayListErrorsOnReplayNotOnCompile() {
        boolean savedBypass = GLStateManager.BYPASS_CACHE;
        int maskList = 791311;
        int equationList = 791312;
        try {
            GLStateManager.BYPASS_CACHE = false;
            baseline();

            DisplayListManager.glNewList(maskList, GL11.GL_COMPILE);
            GLSMBlend.glColorMaski(-1, false, false, false, false);
            DisplayListManager.glEndList();
            assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                    "compiling a refused indexed mask records no error");
            assertStanding("compiling must move nothing");
            DisplayListManager.glCallList(maskList);
            assertEquals(GL11.GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                    "replaying a refused indexed mask records GL_INVALID_VALUE");
            assertStanding("replay refusal must move nothing");

            DisplayListManager.glNewList(equationList, GL11.GL_COMPILE_AND_EXECUTE);
            GLSMBlend.glBlendEquationSeparatei(8, GL14.GL_MIN, GL14.GL_MAX);
            assertEquals(GL11.GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                    "compile-and-execute errors at once");
            DisplayListManager.glEndList();
            assertStanding("compile-and-execute refusal must move nothing");
            DisplayListManager.glCallList(equationList);
            assertEquals(GL11.GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                    "and again on replay");
            assertStanding("replay refusal must move nothing");
        } finally {
            GLStateManager.BYPASS_CACHE = savedBypass;
            DisplayListManager.glDeleteLists(maskList, 1);
            DisplayListManager.glDeleteLists(equationList, 1);
            DisplayListManager.abortIfLeaked();
            baseline();
        }
    }
}
