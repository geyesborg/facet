package org.soutalab.facet.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.soutalab.facet.glcompat.GLStateManager;
import org.soutalab.facet.vulkan.lane2.RenderStateTable;

/**
 * Contract for the raw hint comparison routes: invalid GL comparison enums and NaN alpha
 * references are refused without moving the Lane 2 mirror, the GLSM cache, or the attribute
 * stack, while valid calls still reach both seats.
 */
class RawHintComparisonGuardContractTest {

    private static final int GL_UNDEFINED_COMPARISON = 0x0208;

    @Test
    void rawHintComparisonRoutesRefuseInvalidEnumsWithoutMovingMirrors() {
        RenderStateTable table = RenderStateTable.current();
        boolean savedAlphaTest = table.alphaTestEnabled();
        int savedTableAlphaFunc = table.alphaFunc();
        float savedTableAlphaRef = table.alphaRef();
        int savedTableDepthFunc = table.depthFunc();
        boolean savedAlphaEnabled = GLStateManager.getAlphaTest().isEnabled();
        int savedAlphaFunc = GLStateManager.getAlphaState().getFunction();
        float savedAlphaRef = GLStateManager.getAlphaState().getReference();
        int savedDepthFunc = GLStateManager.getDepthState().getFunc();
        boolean savedDepthMask = GLStateManager.getDepthState().isMaskEnabled();
        try {
            table.setAlphaFunc(GL11.GL_GREATER, 0.5f);
            GLStateManager.getAlphaState().setFunction(GL11.GL_GREATER);
            GLStateManager.getAlphaState().setReference(0.5f);
            table.setDepthFunc(GL11.GL_LESS);
            GLStateManager.getDepthState().setFunc(GL11.GL_LESS);

            FacetGllessHint.glAlphaFunc(GL_UNDEFINED_COMPARISON, 0.25f);
            assertEquals(GL11.GL_GREATER, table.alphaFunc(),
                    "an undefined raw alpha comparison must not move the Lane 2 table");
            assertEquals(0.5f, table.alphaRef(), 0.0f);
            assertEquals(GL11.GL_GREATER, GLStateManager.getAlphaState().getFunction(),
                    "an undefined raw alpha comparison must not move the GLSM cache");

            FacetGllessHint.glAlphaFunc(GL11.GL_LESS, Float.NaN);
            assertEquals(GL11.GL_GREATER, table.alphaFunc(),
                    "a NaN raw alpha reference must not move the Lane 2 table");
            assertEquals(GL11.GL_GREATER, GLStateManager.getAlphaState().getFunction(),
                    "a NaN raw alpha reference must not move the GLSM cache");

            FacetGllessHint.glAlphaFunc(GL11.GL_LEQUAL, 0.25f);
            assertEquals(GL11.GL_LEQUAL, table.alphaFunc());
            assertEquals(0.25f, table.alphaRef(), 0.0f);
            assertEquals(GL11.GL_LEQUAL, GLStateManager.getAlphaState().getFunction(),
                    "a valid raw alpha comparison reaches the GLSM cache");

            FacetGllessHint.glDepthFunc(GL_UNDEFINED_COMPARISON);
            assertEquals(GL11.GL_LESS, table.depthFunc(),
                    "an undefined raw depth comparison must not move the Lane 2 table");
            assertEquals(GL11.GL_LESS, GLStateManager.getDepthState().getFunc(),
                    "an undefined raw depth comparison must not move the GLSM cache");

            FacetGllessHint.glDepthFunc(GL11.GL_GREATER);
            assertEquals(GL11.GL_GREATER, table.depthFunc());
            assertEquals(GL11.GL_GREATER, GLStateManager.getDepthState().getFunc(),
                    "a valid raw depth comparison reaches the GLSM cache");

            FacetGllessHint.glDepthMask(false);
            assertFalse(GLStateManager.getDepthState().isMaskEnabled(),
                    "raw glDepthMask reaches the GLSM cache");
        } finally {
            table.setAlphaTestEnabled(savedAlphaTest);
            table.setAlphaFunc(savedTableAlphaFunc, savedTableAlphaRef);
            table.setDepthFunc(savedTableDepthFunc);
            GLStateManager.getAlphaTest().setEnabled(savedAlphaEnabled);
            GLStateManager.getAlphaState().setFunction(savedAlphaFunc);
            GLStateManager.getAlphaState().setReference(savedAlphaRef);
            GLStateManager.getDepthState().setFunc(savedDepthFunc);
            GLStateManager.getDepthState().setMaskEnabled(savedDepthMask);
            org.soutalab.facet.glcompat.backend.DirectGlExecutor.EXECUTOR.getError();
        }
    }
}
