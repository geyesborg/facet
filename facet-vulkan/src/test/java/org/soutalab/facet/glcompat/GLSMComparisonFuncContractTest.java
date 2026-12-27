package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;

/**
 * The depth, alpha and stencil tests accept only the eight comparison
 * functions {@code GL_NEVER}..{@code GL_ALWAYS}; any other function is
 * {@code GL_INVALID_ENUM} and leaves the recorded state unchanged. The GLSM
 * setters recorded whatever they were handed (the DirectGl tracker already
 * refuses these, #2974), so the {@code GL_DEPTH_FUNC} /
 * {@code GL_ALPHA_TEST_FUNC} / {@code GL_STENCIL_FUNC} queries answered a
 * refused function back, with its ref/mask/reference moved too.
 */
final class GLSMComparisonFuncContractTest {

    private static final int GL_STENCIL_BACK_FUNC = 0x8800;
    private static final int GL_STENCIL_BACK_REF = 0x8CA3;

    @Test
    void undefinedComparisonFuncsAreRefusedAndQueriesKeepTheOldState() {
        try {
            GLSMDepthStencilAlpha.glDepthFunc(GL11.GL_EQUAL);
            GLSMDepthStencilAlpha.glAlphaFunc(GL11.GL_GREATER, 0.25f);
            GLSMDepthStencilAlpha.glStencilFunc(GL11.GL_LESS, 3, 0x7F);

            for (int bad : new int[] {0, GL11.GL_NEVER - 1, GL11.GL_ALWAYS + 1, GL11.GL_FRONT, -1}) {
                GLSMDepthStencilAlpha.glDepthFunc(bad);
                assertEquals(GL11.GL_EQUAL, GLSMQueries.glGetInteger(GL11.GL_DEPTH_FUNC),
                        "an undefined depth func must not replace the recorded one");

                GLSMDepthStencilAlpha.glAlphaFunc(bad, 0.75f);
                assertEquals(GL11.GL_GREATER, GLSMQueries.glGetInteger(GL11.GL_ALPHA_TEST_FUNC),
                        "an undefined alpha func must not replace the recorded one");
                assertEquals(0.25f, GLSMQueries.glGetFloat(GL11.GL_ALPHA_TEST_REF),
                        "a refused alpha func must not move the reference either");

                GLSMDepthStencilAlpha.glStencilFunc(bad, 9, 0x0F);
                assertEquals(GL11.GL_LESS, GLSMQueries.glGetInteger(GL11.GL_STENCIL_FUNC),
                        "an undefined stencil func must not replace the recorded one");
                assertEquals(GL11.GL_LESS, GLSMQueries.glGetInteger(GL_STENCIL_BACK_FUNC),
                        "an undefined stencil func must not replace the back func either");
                assertEquals(3, GLSMQueries.glGetInteger(GL11.GL_STENCIL_REF),
                        "a refused stencil func must not move the ref either");
                assertEquals(0x7F, GLSMQueries.glGetInteger(GL11.GL_STENCIL_VALUE_MASK),
                        "a refused stencil func must not move the value mask either");

                GLSMDepthStencilAlpha.glStencilFuncSeparate(GL11.GL_BACK, bad, 9, 0x0F);
                assertEquals(GL11.GL_LESS, GLSMQueries.glGetInteger(GL_STENCIL_BACK_FUNC),
                        "an undefined separate stencil func must not replace the back func");
                assertEquals(3, GLSMQueries.glGetInteger(GL_STENCIL_BACK_REF),
                        "a refused separate stencil func must not move the back ref either");
            }

            GLSMDepthStencilAlpha.glDepthFunc(GL11.GL_ALWAYS);
            assertEquals(GL11.GL_ALWAYS, GLSMQueries.glGetInteger(GL11.GL_DEPTH_FUNC),
                    "the defined functions still land");
            GLSMDepthStencilAlpha.glAlphaFunc(GL11.GL_NEVER, 0.5f);
            assertEquals(GL11.GL_NEVER, GLSMQueries.glGetInteger(GL11.GL_ALPHA_TEST_FUNC),
                    "the defined functions still land");
            GLSMDepthStencilAlpha.glStencilFuncSeparate(GL11.GL_BACK, GL11.GL_NOTEQUAL, 9, 0x0F);
            assertEquals(GL11.GL_NOTEQUAL, GLSMQueries.glGetInteger(GL_STENCIL_BACK_FUNC),
                    "the defined functions still land");
            assertEquals(9, GLSMQueries.glGetInteger(GL_STENCIL_BACK_REF));
        } finally {
            GLSMDepthStencilAlpha.glDepthFunc(GL11.GL_LESS);
            GLSMDepthStencilAlpha.glAlphaFunc(GL11.GL_ALWAYS, 0.0f);
            GLSMDepthStencilAlpha.glStencilFunc(GL11.GL_ALWAYS, 0, 0xFFFFFFFF);
        }
    }
}
