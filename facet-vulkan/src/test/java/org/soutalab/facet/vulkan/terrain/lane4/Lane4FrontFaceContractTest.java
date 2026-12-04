package org.soutalab.facet.vulkan.terrain.lane4;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Lane 4 counterpart of the Lane 1 C-1 front-face contract (DIAG-LANE4 seat #1):
 * {@code Lane4Shaders.LOD_VERTEX} must mirror U exactly when
 * {@code negFace == (axis == 2u)} — the same rule as {@code Lane1Shaders}. The pre-fix
 * {@code if (negFace)} mirrored the wrong faces, so every +Y ground surface and +X face
 * was back-face culled while -Y cave ceilings and leaf undersides showed through.
 * <p>
 * The geometry half transcribes the shader's corner table and per-axis (U, V) basis and
 * checks, for all six (axis, negFace) directions, that both triangles' edge cross
 * products equal the outward normal (GL counter-clockwise seen from outside, which the
 * shared {@code VK_FRONT_FACE_CLOCKWISE} + positive-height viewport maps to visible).
 */
class Lane4FrontFaceContractTest {

    /** CORNER_U / CORNER_V transcribed: two triangles over the unit quad. */
    private static final double[][] CORNERS = {
            {0, 0}, {1, 0}, {1, 1},
            {0, 0}, {1, 1}, {0, 1},
    };

    /** The (U, V) basis each axis uses in the shader's position reconstruction. */
    private static final double[][][] BASIS = {
            {{0, 0, 1}, {0, 1, 0}}, // axis 0: U = +Z, V = +Y
            {{1, 0, 0}, {0, 0, 1}}, // axis 1: U = +X, V = +Z
            {{1, 0, 0}, {0, 1, 0}}, // axis 2: U = +X, V = +Y
    };

    private static double[] axisUnit(int axis) {
        double[] unit = {0, 0, 0};
        unit[axis] = 1;
        return unit;
    }

    private static double[] corner(int axis, boolean negFace, double[] uv) {
        double u = uv[0];
        double v = uv[1];
        if (negFace == (axis == 2)) {
            u = 1.0 - u;
        }
        double[] uAxis = BASIS[axis][0];
        double[] vAxis = BASIS[axis][1];
        return new double[]{
                uAxis[0] * u + vAxis[0] * v,
                uAxis[1] * u + vAxis[1] * v,
                uAxis[2] * u + vAxis[2] * v,
        };
    }

    private static double[] sub(double[] a, double[] b) {
        return new double[]{a[0] - b[0], a[1] - b[1], a[2] - b[2]};
    }

    private static double[] cross(double[] a, double[] b) {
        return new double[]{
                a[1] * b[2] - a[2] * b[1],
                a[2] * b[0] - a[0] * b[2],
                a[0] * b[1] - a[1] * b[0],
        };
    }

    @Test
    void theTranscriptionIsTheShadersOwnText() {
        String shader = Lane4Shaders.LOD_VERTEX;
        assertTrue(shader.contains("const int CORNER_U[6] = int[6](0, 1, 1, 0, 1, 0);"),
                "corner table U, transcribed above");
        assertTrue(shader.contains("const int CORNER_V[6] = int[6](0, 0, 1, 0, 1, 1);"),
                "corner table V, transcribed above");
        assertTrue(shader.contains("if (negFace == (axis == 2u))"),
                "the winding mirror fires exactly when negFace == (axis == 2), as in Lane 1");
        assertTrue(shader.contains("cu = 1.0 - cu;"),
                "the mirror flips corner U only");
        assertTrue(shader.contains("if (axis == 1u) {"),
                "axis 1 branch: U = X, V = Z");
        assertTrue(shader.contains("} else if (axis == 0u) {"),
                "axis 0 branch: U = Z, V = Y");
        assertTrue(shader.contains("normal = vec3(0.0, 0.0, negFace ? -1.0 : 1.0);"),
                "axis 2 branch: U = X, V = Y, normal along Z");
    }

    @Test
    void everyAxisFaceWindsCounterClockwiseSeenFromOutside() {
        for (int axis = 0; axis < 3; axis++) {
            for (boolean negFace : new boolean[]{false, true}) {
                double[] outward = axisUnit(axis);
                if (negFace) {
                    outward = new double[]{-outward[0], -outward[1], -outward[2]};
                }
                for (int triangle = 0; triangle < 2; triangle++) {
                    double[] p0 = corner(axis, negFace, CORNERS[triangle * 3]);
                    double[] p1 = corner(axis, negFace, CORNERS[triangle * 3 + 1]);
                    double[] p2 = corner(axis, negFace, CORNERS[triangle * 3 + 2]);
                    double[] normal = cross(sub(p1, p0), sub(p2, p0));
                    for (int component = 0; component < 3; component++) {
                        assertEquals(outward[component], normal[component], 0.0,
                                "axis " + axis + ", negFace " + negFace
                                        + ", triangle " + triangle
                                        + ": the edge cross product is the outward normal,"
                                        + " so the face survives BACK_BIT culling with CW front face");
                    }
                }
            }
        }
    }
}
