package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.IntBuffer;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;
import org.soutalab.facet.vulkan.NativeRasterState;

/**
 * {@code glPolygonMode} defines only {@code GL_FRONT}, {@code GL_BACK} and
 * {@code GL_FRONT_AND_BACK} as faces and only {@code GL_POINT}, {@code GL_LINE}
 * and {@code GL_FILL} as modes; anything else is {@code GL_INVALID_ENUM} and
 * leaves both recorded modes unchanged. The GLSM front treated an undefined
 * face as {@code GL_FRONT_AND_BACK} and recorded an undefined mode, so the
 * {@code GL_POLYGON_MODE} query answered a refused call back as if it had
 * landed and the Lane 2 ledger diverged from the DirectGl tracker, which
 * already refuses both.
 */
final class GLSMPolygonModeContractTest {

    private static int[] queriedModes() {
        IntBuffer params = IntBuffer.allocate(2);
        GLSMQueries.glGetInteger(GL11.GL_POLYGON_MODE, params);
        return new int[] {params.get(0), params.get(1)};
    }

    @Test
    void undefinedFaceOrModeIsRefusedAndQueriesKeepTheOldModes() {
        try {
            GLSMRasterizer.glPolygonMode(GL11.GL_FRONT, GL11.GL_LINE);
            GLSMRasterizer.glPolygonMode(GL11.GL_BACK, GL11.GL_POINT);
            assertEquals(GL11.GL_LINE, queriedModes()[0]);
            assertEquals(GL11.GL_POINT, queriedModes()[1]);

            for (int badMode : new int[] {0, 0x1AFF, 0x1B03, GL11.GL_FRONT, -1}) {
                for (int face : new int[] {GL11.GL_FRONT, GL11.GL_BACK, GL11.GL_FRONT_AND_BACK}) {
                    GLSMRasterizer.glPolygonMode(face, badMode);
                    assertEquals(GL11.GL_LINE, queriedModes()[0],
                            "an undefined mode must not replace the recorded front mode");
                    assertEquals(GL11.GL_POINT, queriedModes()[1],
                            "an undefined mode must not replace the recorded back mode");
                }
            }
            for (int badFace : new int[] {0, 0x0403, 0x0406, GL11.GL_FILL, -1}) {
                GLSMRasterizer.glPolygonMode(badFace, GL11.GL_FILL);
                assertEquals(GL11.GL_LINE, queriedModes()[0],
                        "an undefined face must not be treated as GL_FRONT_AND_BACK");
                assertEquals(GL11.GL_POINT, queriedModes()[1],
                        "an undefined face must not be treated as GL_FRONT_AND_BACK");
            }

            GLSMRasterizer.glPolygonMode(GL11.GL_FRONT_AND_BACK, GL11.GL_FILL);
            assertEquals(GL11.GL_FILL, queriedModes()[0], "the defined faces and modes still land");
            assertEquals(GL11.GL_FILL, queriedModes()[1], "the defined faces and modes still land");
        } finally {
            GLSMRasterizer.glPolygonMode(GL11.GL_FRONT_AND_BACK, GL11.GL_FILL);
            // The refused calls above record GL_INVALID_ENUM on the shared
            // executor; drain it so it cannot leak into another test.
            DirectGlExecutor.EXECUTOR.getError();
        }
    }

    @Test
    void ledgerRefusesTheSameCallsWithoutAVersionBump() {
        NativeRasterState raster = new NativeRasterState();
        raster.polygonMode(GL11.GL_FRONT, GL11.GL_LINE);
        raster.polygonMode(GL11.GL_BACK, GL11.GL_POINT);
        long settled = raster.version();

        raster.polygonMode(GL11.GL_FRONT_AND_BACK, 0x1B03);
        raster.polygonMode(0x0406, GL11.GL_FILL);
        assertEquals(GL11.GL_LINE, raster.polygonModeFront());
        assertEquals(GL11.GL_POINT, raster.polygonModeBack());
        assertEquals(settled, raster.version(), "a refused call is not a state change");
    }

    @Test
    void undefinedFaceOrModeRecordsInvalidEnum() {
        try {
            GLSMRasterizer.glPolygonMode(GL11.GL_FRONT, GL11.GL_LINE);
            GLSMRasterizer.glPolygonMode(GL11.GL_BACK, GL11.GL_POINT);
            // Drain any error an earlier test left on the shared executor;
            // the assertions below are about this test's refused calls.
            DirectGlExecutor.EXECUTOR.getError();

            GLSMRasterizer.glPolygonMode(0x0406, GL11.GL_FILL);
            assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "an undefined face records GL_INVALID_ENUM, not GL_NO_ERROR");
            assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                    "the recorded error is read-and-clear");

            GLSMRasterizer.glPolygonMode(GL11.GL_FRONT_AND_BACK, 0x1B03);
            assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "an undefined mode records GL_INVALID_ENUM, not GL_NO_ERROR");
            assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                    "the recorded error is read-and-clear");

            assertEquals(GL11.GL_LINE, queriedModes()[0],
                    "recording the error must not move the recorded front mode");
            assertEquals(GL11.GL_POINT, queriedModes()[1],
                    "recording the error must not move the recorded back mode");
        } finally {
            GLSMRasterizer.glPolygonMode(GL11.GL_FRONT_AND_BACK, GL11.GL_FILL);
            DirectGlExecutor.EXECUTOR.getError();
        }
    }
}
