package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;
import org.soutalab.facet.vulkan.NativeRasterState;

/**
 * glStencilFuncSeparate, glStencilMaskSeparate and glStencilOpSeparate
 * accept only GL_FRONT, GL_BACK and GL_FRONT_AND_BACK as the face; any
 * other face is GL_INVALID_ENUM and leaves both faces unchanged. The GLSM
 * setters dual-write the Lane 2 ledger unconditionally and the ledger
 * reads an undefined face as front-and-back, so a refused call moved both
 * ledger faces (and its version) while the GLSM cache and the DirectGl
 * tracker, which already refuses these, kept the old state.
 */
final class GLSMStencilFaceContractTest {

    private static final int GL_STENCIL_BACK_FUNC = 0x8800;

    @Test
    void undefinedStencilFaceIsRefusedAndLedgerKeepsBothFaces() {
        NativeRasterState ledger = NativeRasterState.current();
        try {
            GLSMDepthStencilAlpha.glStencilFuncSeparate(GL11.GL_FRONT, GL11.GL_EQUAL, 3, 0x7F);
            GLSMDepthStencilAlpha.glStencilFuncSeparate(GL11.GL_BACK, GL11.GL_NOTEQUAL, 9, 0x3F);
            GLSMDepthStencilAlpha.glStencilMaskSeparate(GL11.GL_FRONT, 0x0F);
            GLSMDepthStencilAlpha.glStencilMaskSeparate(GL11.GL_BACK, 0xF0);
            GLSMDepthStencilAlpha.glStencilOpSeparate(
                    GL11.GL_FRONT, GL11.GL_REPLACE, GL11.GL_INCR, GL11.GL_DECR);
            GLSMDepthStencilAlpha.glStencilOpSeparate(
                    GL11.GL_BACK, GL11.GL_INVERT, GL11.GL_KEEP, GL11.GL_ZERO);
            long version = ledger.version();

            // 0x0406/0x0407 sit between the face tokens but are no GL face;
            // the rest are plainly not faces.
            for (int bad : new int[] {0x0406, 0x0407, GL11.GL_ALWAYS, -1, 0}) {
                GLSMDepthStencilAlpha.glStencilFuncSeparate(bad, GL11.GL_NEVER, 1, 0x01);
                GLSMDepthStencilAlpha.glStencilMaskSeparate(bad, 0x00);
                GLSMDepthStencilAlpha.glStencilOpSeparate(
                        bad, GL11.GL_KEEP, GL11.GL_KEEP, GL11.GL_KEEP);

                assertEquals(GL11.GL_EQUAL, ledger.stencilFunc(),
                        "an undefined face must not move the ledger front func");
                assertEquals(GL11.GL_NOTEQUAL, ledger.stencilBackFunc(),
                        "an undefined face must not move the ledger back func");
                assertEquals(3, ledger.stencilRef());
                assertEquals(9, ledger.stencilBackRef());
                assertEquals(0x0F, ledger.stencilWriteMask(),
                        "an undefined face must not move the ledger front write mask");
                assertEquals(0xF0, ledger.stencilBackWriteMask(),
                        "an undefined face must not move the ledger back write mask");
                assertEquals(GL11.GL_REPLACE, ledger.stencilFail(),
                        "an undefined face must not move the ledger front actions");
                assertEquals(GL11.GL_INVERT, ledger.stencilBackFail(),
                        "an undefined face must not move the ledger back actions");
                assertEquals(version, ledger.version(),
                        "a refused face must not bump the ledger version");
                assertEquals(GL11.GL_EQUAL, GLSMQueries.glGetInteger(GL11.GL_STENCIL_FUNC));
                assertEquals(GL11.GL_NOTEQUAL,
                        GLSMQueries.glGetInteger(GL_STENCIL_BACK_FUNC));
            }

            // The defined faces still land, front-and-back on both.
            GLSMDepthStencilAlpha.glStencilFuncSeparate(
                    GL11.GL_FRONT_AND_BACK, GL11.GL_LESS, 5, 0x1F);
            assertEquals(GL11.GL_LESS, ledger.stencilFunc());
            assertEquals(GL11.GL_LESS, ledger.stencilBackFunc());
            GLSMDepthStencilAlpha.glStencilMaskSeparate(GL11.GL_FRONT_AND_BACK, 0xFF);
            assertEquals(0xFF, ledger.stencilWriteMask());
            assertEquals(0xFF, ledger.stencilBackWriteMask());
            GLSMDepthStencilAlpha.glStencilOpSeparate(
                    GL11.GL_FRONT_AND_BACK, GL11.GL_KEEP, GL11.GL_KEEP, GL11.GL_KEEP);
            assertEquals(GL11.GL_KEEP, ledger.stencilFail());
            assertEquals(GL11.GL_KEEP, ledger.stencilBackFail());
        } finally {
            GLSMDepthStencilAlpha.glStencilFunc(GL11.GL_ALWAYS, 0, 0xFFFFFFFF);
            GLSMDepthStencilAlpha.glStencilOp(GL11.GL_KEEP, GL11.GL_KEEP, GL11.GL_KEEP);
            GLSMDepthStencilAlpha.glStencilMask(0xFFFFFFFF);
            // The refused calls above record GL_INVALID_ENUM on the shared
            // executor; drain it so it cannot leak into another test.
            DirectGlExecutor.EXECUTOR.getError();
        }
    }
}
