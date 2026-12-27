package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;

/**
 * {@code glShadeModel} defines only {@code GL_FLAT} and {@code GL_SMOOTH}; any other
 * mode is {@code GL_INVALID_ENUM} and leaves the shade model unchanged. The tracker
 * recorded whatever it was handed, so the {@code GL_SHADE_MODEL} query answered a
 * refused mode back as if it had landed.
 */
final class GLSMShadeModelContractTest {

    @Test
    void undefinedShadeModelIsRefusedAndQueryKeepsTheOldMode() {
        try {
            GLSMRasterizer.glShadeModel(GL11.GL_FLAT);
            assertEquals(GL11.GL_FLAT, GLSMQueries.glGetInteger(GL11.GL_SHADE_MODEL));
            DirectGlExecutor.EXECUTOR.getError();

            GLSMRasterizer.glShadeModel(0x1D01 + 0x100);
            assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "an undefined shade model records GL_INVALID_ENUM");
            assertEquals(GL11.GL_FLAT, GLSMQueries.glGetInteger(GL11.GL_SHADE_MODEL),
                    "an undefined shade model must not replace the recorded one");

            GLSMRasterizer.glShadeModel(0);
            assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "zero records GL_INVALID_ENUM");
            assertEquals(GL11.GL_FLAT, GLSMQueries.glGetInteger(GL11.GL_SHADE_MODEL),
                    "zero is not a shade model either");

            GLSMRasterizer.glShadeModel(GL11.GL_SMOOTH);
            assertEquals(GL11.GL_SMOOTH, GLSMQueries.glGetInteger(GL11.GL_SHADE_MODEL),
                    "the defined modes still land");
        } finally {
            GLSMRasterizer.glShadeModel(GL11.GL_SMOOTH);
            DirectGlExecutor.EXECUTOR.getError();
        }
    }
}
