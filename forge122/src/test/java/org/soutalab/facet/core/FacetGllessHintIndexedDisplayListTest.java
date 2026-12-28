package org.soutalab.facet.core;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.state.LightStateRegister;
import org.soutalab.facet.glcompat.DirectGlDispatcher;
import org.soutalab.facet.glcompat.DisplayListManager;
import org.soutalab.facet.glcompat.GLContextState;
import org.soutalab.facet.glcompat.GLSMBlend;
import org.soutalab.facet.glcompat.GLSMEnable;
import org.soutalab.facet.glcompat.GLStateManager;
import org.soutalab.facet.glcompat.capture.DirectGlCaptureEntry;
import org.soutalab.facet.vulkan.NativeRasterState;
import org.soutalab.facet.vulkan.lane2.RenderStateTable;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The transformer's indexed hint routes ({@link FacetGllessHint#glEnableIndexed},
 * {@link FacetGllessHint#glBlendFuncSeparateIndexed}, {@link FacetGllessHint#glColorMaskIndexed})
 * are production entry points too: inside GL_COMPILE they must record the indexed commands
 * without moving live state, and replay must apply them to every seat with buffer-0-only
 * ledger mirrors.
 */
class FacetGllessHintIndexedDisplayListTest {

    private static final int GL_COMPILE = 0x1300;
    private static final int GL_BLEND = 0x0BE2;
    private static final int GL_ONE = 1;
    private static final int GL_ZERO = 0;
    private static final int GL_SRC_ALPHA = 0x0302;
    private static final int GL_ONE_MINUS_SRC_ALPHA = 0x0303;

    // Id no other test in this module compiles, so the shared static cache cannot collide.
    private static final int LIST_ID = 780215;

    private LightStateRegister register;

    @BeforeEach
    void attach() {
        this.register = new LightStateRegister();
        DirectGlDispatcher.attachRegister(this.register);
    }

    @AfterEach
    void detach() {
        DisplayListManager.glDeleteLists(LIST_ID, 1);
        DisplayListManager.abortIfLeaked();
        DirectGlDispatcher.attachRegister(null);
        this.register.close();
    }

    @Test
    void hintIndexedStateCompilesWithoutMutatingAndReplays() {
        GLSMEnable.glDisable(GL_BLEND);
        GLSMEnable.glEnable(GL_BLEND);
        DirectGlCaptureEntry.setCapability(GL_BLEND, true);
        DirectGlCaptureEntry.setCapabilityIndexed(GL_BLEND, 2, false);
        GLSMBlend.glBlendFuncSeparate(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ONE, GL_ZERO);
        NativeRasterState.current().blendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ONE, GL_ZERO);
        RenderStateTable.current().setBlendFuncSeparate(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ONE, GL_ZERO);
        GLSMBlend.glColorMask(true, true, true, true);
        RenderStateTable.current().setColorMask(true, true, true, true);
        NativeRasterState.current().colorMask(0b1111);
        GLContextState ctx = GLStateManager.ctx();
        assertTrue(FacetGllessHint.glIsEnabledIndexed(GL_BLEND, 0), "premise: index 0 starts enabled");
        assertFalse(FacetGllessHint.glIsEnabledIndexed(GL_BLEND, 2), "premise: index 2 starts disabled");

        try {
            DisplayListManager.glNewList(LIST_ID, GL_COMPILE);
            try {
                FacetGllessHint.glEnableIndexed(GL_BLEND, 0, false);
                FacetGllessHint.glEnableIndexed(GL_BLEND, 2, true);
                FacetGllessHint.glBlendFuncSeparateIndexed(0, GL_ONE, GL_ZERO, GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA);
                FacetGllessHint.glBlendFuncSeparateIndexed(2, GL_ZERO, GL_ONE, GL_ZERO, GL_ONE);
                FacetGllessHint.glColorMaskIndexed(0, false, true, false, true);
                FacetGllessHint.glColorMaskIndexed(2, true, false, false, false);
            } finally {
                DisplayListManager.glEndList();
            }

            assertTrue(FacetGllessHint.glIsEnabledIndexed(GL_BLEND, 0),
                    "compile must not execute hint glEnableIndexed(GL_BLEND, 0, false)");
            assertFalse(FacetGllessHint.glIsEnabledIndexed(GL_BLEND, 2),
                    "compile must not execute hint glEnableIndexed(GL_BLEND, 2, true)");
            assertTrue(NativeRasterState.current().blendEnabled(),
                    "compile must not move the scalar blend seat");
            assertTrue(GLSMEnable.glIsEnabledi(GL_BLEND, 0),
                    "compile must not execute the executor disable");
            assertFalse(GLSMEnable.glIsEnabledi(GL_BLEND, 2),
                    "compile must not execute the executor enable");
            assertEquals(GL_SRC_ALPHA, ctx.blendState.getSrcRgb(),
                    "compile must not execute hint glBlendFuncSeparateIndexed(0, ...)");
            assertEquals(GL_ONE_MINUS_SRC_ALPHA, ctx.blendState.getDstRgb(),
                    "compile must not execute hint glBlendFuncSeparateIndexed(0, ...)");
            assertArrayEquals(new int[]{GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ONE, GL_ZERO},
                    new int[]{NativeRasterState.current().blendSrcRgb(),
                            NativeRasterState.current().blendDstRgb(),
                            NativeRasterState.current().blendSrcAlpha(),
                            NativeRasterState.current().blendDstAlpha()},
                    "compile must not mirror hint indexed blend factors into the native raster seat");
            assertArrayEquals(new int[]{GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ONE, GL_ZERO},
                    new int[]{RenderStateTable.current().blendSrcRgb(),
                            RenderStateTable.current().blendDstRgb(),
                            RenderStateTable.current().blendSrcAlpha(),
                            RenderStateTable.current().blendDstAlpha()},
                    "compile must not mirror hint indexed blend factors into the single table");
            assertTrue(ctx.colorMask.red && ctx.colorMask.green
                            && ctx.colorMask.blue && ctx.colorMask.alpha,
                    "compile must not execute hint glColorMaskIndexed(0, ...)");
            assertEquals(0b1111, NativeRasterState.current().colorMask(),
                    "compile must not mirror hint indexed mask into the native raster seat");
            assertEquals(0b1111, RenderStateTable.current().colorWriteMask(),
                    "compile must not mirror hint indexed mask into the single table");

            DisplayListManager.glCallList(LIST_ID);

            assertFalse(FacetGllessHint.glIsEnabledIndexed(GL_BLEND, 0));
            assertTrue(FacetGllessHint.glIsEnabledIndexed(GL_BLEND, 2));
            assertFalse(NativeRasterState.current().blendEnabled(),
                    "replay of the index-0 disable must move the scalar blend seat");
            assertFalse(GLSMEnable.glIsEnabledi(GL_BLEND, 0));
            assertTrue(GLSMEnable.glIsEnabledi(GL_BLEND, 2));
            assertEquals(GL_ONE, ctx.blendState.getSrcRgb());
            assertEquals(GL_ZERO, ctx.blendState.getDstRgb());
            assertEquals(GL_SRC_ALPHA, ctx.blendState.getSrcAlpha());
            assertEquals(GL_ONE_MINUS_SRC_ALPHA, ctx.blendState.getDstAlpha());
            assertEquals(GL_ONE, NativeRasterState.current().blendSrcRgb(),
                    "replay of the hint's buffer-0 blend factors must mirror into the native raster seat");
            assertEquals(GL_ONE, RenderStateTable.current().blendSrcRgb(),
                    "replay of the hint's buffer-0 blend factors must mirror into the single table");
            assertFalse(ctx.colorMask.red);
            assertTrue(ctx.colorMask.green);
            assertFalse(ctx.colorMask.blue);
            assertTrue(ctx.colorMask.alpha);
            assertEquals(0b1010, NativeRasterState.current().colorMask(),
                    "replay of the hint's index-0 mask must mirror into the native raster seat");
            assertEquals(0b1010, RenderStateTable.current().colorWriteMask(),
                    "replay of the hint's index-0 mask must mirror into the single table");
        } finally {
            DisplayListManager.glDeleteLists(LIST_ID, 1);
            GLSMEnable.glDisable(GL_BLEND);
            DirectGlCaptureEntry.setCapability(GL_BLEND, true);
            GLSMBlend.glBlendFuncSeparate(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ONE, GL_ZERO);
            NativeRasterState.current().blendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ONE, GL_ZERO);
            RenderStateTable.current().setBlendFuncSeparate(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ONE, GL_ZERO);
            GLSMBlend.glColorMask(true, true, true, true);
            RenderStateTable.current().setColorMask(true, true, true, true);
            NativeRasterState.current().colorMask(0b1111);
        }
    }
}
