package org.soutalab.facet.core;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.soutalab.facet.glcompat.GLStateManager;
import org.soutalab.facet.glcompat.GLSMMatrices;
import org.soutalab.facet.glcompat.GLSMQueries;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;

/**
 * Contract for the raw hint glMatrixMode route: an undefined mode is GL_INVALID_ENUM
 * and leaves the GLSM matrix mode unchanged, while a valid raw call is not refused.
 */
final class RawHintMatrixModeGuardContractTest {

    @Test
    void rawHintMatrixModeRefusesUndefinedEnumWithoutMovingGlsmMode() {
        boolean savedBypass = GLStateManager.BYPASS_CACHE;
        int savedMode = GLSMQueries.glGetInteger(GL11.GL_MATRIX_MODE);
        try {
            GLStateManager.BYPASS_CACHE = false;
            GLSMMatrices.glMatrixMode(GL11.GL_PROJECTION);
            DirectGlExecutor.EXECUTOR.getError();

            FacetGllessHint.glMatrixMode(0x9999);
            assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "an undefined raw matrix mode records GL_INVALID_ENUM");
            assertEquals(GL11.GL_PROJECTION, GLSMQueries.glGetInteger(GL11.GL_MATRIX_MODE),
                    "a refused raw matrix mode must leave the GLSM mode unchanged");

            FacetGllessHint.glMatrixMode(GL11.GL_TEXTURE);
            assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                    "a defined raw matrix mode is not refused");
        } finally {
            GLSMMatrices.glMatrixMode(savedMode);
            GLStateManager.BYPASS_CACHE = savedBypass;
            DirectGlExecutor.EXECUTOR.getError();
        }
    }
}
