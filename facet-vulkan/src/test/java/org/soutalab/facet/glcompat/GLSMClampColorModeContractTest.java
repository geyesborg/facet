package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;

/**
 * {@code glClampColor} defines only {@code GL_TRUE}, {@code GL_FALSE} and
 * {@code GL_FIXED_ONLY} as modes; any other mode is {@code GL_INVALID_ENUM}
 * and leaves the recorded clamp mode unchanged. The tracker stored whatever
 * it was handed, so the clamp queries answered a refused mode back as if it
 * had landed.
 */
final class GLSMClampColorModeContractTest {

    private static final int GL_CLAMP_VERTEX_COLOR = 0x891A;
    private static final int GL_CLAMP_FRAGMENT_COLOR = 0x891B;
    private static final int GL_CLAMP_READ_COLOR = 0x891C;
    private static final int GL_FIXED_ONLY = 0x891D;
    private static final int GL_TRUE = 1;
    private static final int GL_FALSE = 0;

    @Test
    void undefinedClampModeIsRefusedAndQueriesKeepTheOldModes() {
        final int savedVertex = GLSMQueries.glGetInteger(GL_CLAMP_VERTEX_COLOR);
        final int savedFragment = GLSMQueries.glGetInteger(GL_CLAMP_FRAGMENT_COLOR);
        final int savedRead = GLSMQueries.glGetInteger(GL_CLAMP_READ_COLOR);
        try {
            GLSMRasterizer.glClampColor(GL_CLAMP_VERTEX_COLOR, GL_FALSE);
            GLSMRasterizer.glClampColor(GL_CLAMP_FRAGMENT_COLOR, GL_FIXED_ONLY);
            GLSMRasterizer.glClampColor(GL_CLAMP_READ_COLOR, GL_TRUE);
            assertEquals(GL_FALSE, GLSMQueries.glGetInteger(GL_CLAMP_VERTEX_COLOR));
            assertEquals(GL_FIXED_ONLY, GLSMQueries.glGetInteger(GL_CLAMP_FRAGMENT_COLOR));
            assertEquals(GL_TRUE, GLSMQueries.glGetInteger(GL_CLAMP_READ_COLOR));

            for (int bad : new int[] {2, -1, 0x891E, GL_CLAMP_VERTEX_COLOR}) {
                GLSMRasterizer.glClampColor(GL_CLAMP_VERTEX_COLOR, bad);
                GLSMRasterizer.glClampColor(GL_CLAMP_FRAGMENT_COLOR, bad);
                GLSMRasterizer.glClampColor(GL_CLAMP_READ_COLOR, bad);
                assertEquals(GL_FALSE, GLSMQueries.glGetInteger(GL_CLAMP_VERTEX_COLOR),
                        "an undefined clamp mode must not replace the recorded one");
                assertEquals(GL_FIXED_ONLY, GLSMQueries.glGetInteger(GL_CLAMP_FRAGMENT_COLOR),
                        "an undefined clamp mode must not replace the recorded one");
                assertEquals(GL_TRUE, GLSMQueries.glGetInteger(GL_CLAMP_READ_COLOR),
                        "an undefined clamp mode must not replace the recorded one");
            }

            GLSMRasterizer.glClampColor(GL_CLAMP_VERTEX_COLOR, GL_TRUE);
            GLSMRasterizer.glClampColor(GL_CLAMP_FRAGMENT_COLOR, GL_FALSE);
            GLSMRasterizer.glClampColor(GL_CLAMP_READ_COLOR, GL_FIXED_ONLY);
            assertEquals(GL_TRUE, GLSMQueries.glGetInteger(GL_CLAMP_VERTEX_COLOR),
                    "the defined modes still land");
            assertEquals(GL_FALSE, GLSMQueries.glGetInteger(GL_CLAMP_FRAGMENT_COLOR),
                    "the defined modes still land");
            assertEquals(GL_FIXED_ONLY, GLSMQueries.glGetInteger(GL_CLAMP_READ_COLOR),
                    "the defined modes still land");
        } finally {
            GLSMRasterizer.glClampColor(GL_CLAMP_VERTEX_COLOR, savedVertex);
            GLSMRasterizer.glClampColor(GL_CLAMP_FRAGMENT_COLOR, savedFragment);
            GLSMRasterizer.glClampColor(GL_CLAMP_READ_COLOR, savedRead);
            // The refused modes above record GL_INVALID_ENUM on the shared
            // executor; drain it so it cannot leak into another test.
            DirectGlExecutor.EXECUTOR.getError();
        }
    }
}
