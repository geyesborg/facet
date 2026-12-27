package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;

/**
 * glStencilOp/glStencilOpSeparate accept only the eight defined stencil
 * actions (GL_KEEP, GL_ZERO, GL_REPLACE, GL_INCR, GL_INCR_WRAP, GL_DECR,
 * GL_DECR_WRAP, GL_INVERT); any other action is GL_INVALID_ENUM and leaves
 * every recorded action unchanged. The GLSM setters recorded whatever they
 * were handed (the DirectGl tracker already refuses these), so the
 * GL_STENCIL_FAIL / pass queries answered a refused action back while the
 * executor kept the old actions.
 */
final class GLSMStencilOpContractTest {

    private static final int GL_STENCIL_BACK_FAIL = 0x8801;
    private static final int GL_STENCIL_BACK_PASS_DEPTH_FAIL = 0x8802;
    private static final int GL_STENCIL_BACK_PASS_DEPTH_PASS = 0x8803;

    @Test
    void undefinedStencilOpsAreRefusedAndQueriesKeepTheOldActions() {
        try {
            GLSMDepthStencilAlpha.glStencilOp(GL11.GL_REPLACE, GL11.GL_INCR, GL11.GL_DECR);
            GLSMDepthStencilAlpha.glStencilOpSeparate(
                    GL11.GL_BACK, GL11.GL_INVERT, GL14.GL_INCR_WRAP, GL14.GL_DECR_WRAP);

            // 0x1E04 sits between the GL_INCR/GL_DECR tokens but is no GL
            // token; the rest are plainly not stencil actions.
            for (int bad : new int[] {0x1E04, GL11.GL_FRONT, GL11.GL_ALWAYS, -1}) {
                GLSMDepthStencilAlpha.glStencilOp(bad, GL11.GL_KEEP, GL11.GL_KEEP);
                assertEquals(GL11.GL_REPLACE, GLSMQueries.glGetInteger(GL11.GL_STENCIL_FAIL),
                        "an undefined stencil op must not replace the recorded fail action");
                assertEquals(GL11.GL_INCR, GLSMQueries.glGetInteger(GL11.GL_STENCIL_PASS_DEPTH_FAIL),
                        "a refused stencil op must not move the depth-fail action either");
                assertEquals(GL11.GL_DECR, GLSMQueries.glGetInteger(GL11.GL_STENCIL_PASS_DEPTH_PASS),
                        "a refused stencil op must not move the depth-pass action either");
                assertEquals(GL11.GL_INVERT, GLSMQueries.glGetInteger(GL_STENCIL_BACK_FAIL),
                        "an undefined stencil op must not replace the back fail action");

                GLSMDepthStencilAlpha.glStencilOp(GL11.GL_KEEP, GL11.GL_KEEP, bad);
                assertEquals(GL11.GL_REPLACE, GLSMQueries.glGetInteger(GL11.GL_STENCIL_FAIL),
                        "one undefined action refuses the whole call");

                GLSMDepthStencilAlpha.glStencilOpSeparate(
                        GL11.GL_BACK, GL11.GL_KEEP, bad, GL11.GL_KEEP);
                assertEquals(GL11.GL_INVERT, GLSMQueries.glGetInteger(GL_STENCIL_BACK_FAIL),
                        "an undefined separate stencil op must not replace the back fail action");
                assertEquals(GL14.GL_INCR_WRAP,
                        GLSMQueries.glGetInteger(GL_STENCIL_BACK_PASS_DEPTH_FAIL),
                        "a refused separate stencil op must not move the back depth-fail action");
                assertEquals(GL14.GL_DECR_WRAP,
                        GLSMQueries.glGetInteger(GL_STENCIL_BACK_PASS_DEPTH_PASS),
                        "a refused separate stencil op must not move the back depth-pass action");
            }

            for (int op : new int[] {GL11.GL_KEEP, GL11.GL_ZERO, GL11.GL_REPLACE, GL11.GL_INCR,
                    GL14.GL_INCR_WRAP, GL11.GL_DECR, GL14.GL_DECR_WRAP, GL11.GL_INVERT}) {
                GLSMDepthStencilAlpha.glStencilOp(op, op, op);
                assertEquals(op, GLSMQueries.glGetInteger(GL11.GL_STENCIL_FAIL),
                        "the defined actions still land");
                assertEquals(op, GLSMQueries.glGetInteger(GL_STENCIL_BACK_PASS_DEPTH_PASS),
                        "the defined actions still land on the back face");
            }
        } finally {
            GLSMDepthStencilAlpha.glStencilOp(GL11.GL_KEEP, GL11.GL_KEEP, GL11.GL_KEEP);
            // The refused calls above record GL_INVALID_ENUM on the shared
            // executor; drain it so it cannot leak into another test.
            DirectGlExecutor.EXECUTOR.getError();
        }
    }
}
