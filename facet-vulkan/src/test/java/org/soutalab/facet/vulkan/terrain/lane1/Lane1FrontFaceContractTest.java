package org.soutalab.facet.vulkan.terrain.lane1;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.VulkanCullState;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.lwjgl.vulkan.VK10.VK_FRONT_FACE_CLOCKWISE;
import static org.lwjgl.vulkan.VK10.VK_FRONT_FACE_COUNTER_CLOCKWISE;

/**
 * The C-1 contract (Neon culling review, 2026-11-29): the axis stream's winding and
 * the rasterizer front face have to agree, or every outward terrain face is culled
 * and only the inside of the world renders.
 * <p>
 * The winding half is evaluated here by transcribing {@code Lane1Shaders.AXIS_VERTEX}
 * exactly - the corner table, the per-axis (U, V) basis the shader adds into the
 * section-local position, and the U mirror that fires when
 * {@code negativeFacing == (axis == 2)} - and checking that for every
 * (axis, negativeFacing) pair both triangles' edge cross products point along the
 * face's outward direction. In the right-handed world space the game uses, a cross
 * product along the outward normal is exactly "counter-clockwise seen from outside",
 * which is the OpenGL front-face convention the mesher and the shader were built to.
 * The source pins keep the transcription honest.
 * <p>
 * The pipeline half pins {@link Lane1TerrainFrontend#FRONT_FACE}: the frame transform
 * chain flips Y nowhere (the projection only remaps depth through
 * {@code vulkanProjection}, the viewport the adapter sets around the Lane 1 record is
 * positive-height), and Vulkan's framebuffer Y axis runs the other way from OpenGL's
 * window coordinates, so a GL counter-clockwise front face is a Vulkan clockwise one.
 * That is the mapping {@link VulkanCullState} encodes for the immediate path -
 * verified against real GL in docs/evidence/cull-face-2026-11-03.md - and the test
 * asserts the two values are the same constant, so the terrain pipelines cannot drift
 * away from the verified mapping again.
 */
class Lane1FrontFaceContractTest {

    /** The shader's corner table, transcribed: two triangles over the unit quad. */
    private static final double[][] CORNERS = {
            {0, 0}, {1, 0}, {0, 1},
            {0, 1}, {1, 0}, {1, 1},
    };

    /** The (U, V) basis each axis adds into the local position, transcribed from the shader. */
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

    /** One geometric corner after the shader's winding mirror, at unit extents. */
    private static double[] corner(int axis, boolean negativeFacing, double[] uv) {
        double u = uv[0];
        double v = uv[1];
        if (negativeFacing == (axis == 2)) {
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
        String shader = Lane1Shaders.AXIS_VERTEX;
        assertTrue(shader.contains("uint cornerIndex = uint(gl_VertexIndex) & 3u;"));
        assertTrue(shader.contains("vec2 corner = vec2(cornerIndex & 1u, cornerIndex >> 1u);"),
                "the axis indices select corners (0,0), (1,0), (0,1), (1,1)");
        assertTrue(shader.contains(
                        "if (negativeFacing == (axis == 2u)) {"),
                "the winding mirror fires exactly when negativeFacing == (axis == 2)");
        assertTrue(shader.contains("corner.x = 1.0 - corner.x;"),
                "the mirror flips corner U, position and UV together");
        assertTrue(shader.contains(
                        "if (axis == 0u) { local.z += corner.x * float(extentU); local.y += corner.y * float(extentV); }"),
                "axis 0 basis: U = +Z, V = +Y");
        assertTrue(shader.contains(
                        "else if (axis == 1u) { local.x += corner.x * float(extentU); local.z += corner.y * float(extentV); }"),
                "axis 1 basis: U = +X, V = +Z");
        assertTrue(shader.contains(
                        "else { local.x += corner.x * float(extentU); local.y += corner.y * float(extentV); }"),
                "axis 2 basis: U = +X, V = +Y");
    }

    @Test
    void everyAxisFaceWindsCounterClockwiseSeenFromOutside() {
        double[][] cornersFlip = {
                {0, 0}, {1, 0}, {1, 1},
                {0, 0}, {1, 1}, {0, 1},
        };
        assertTrue(Lane1Shaders.AXIS_VERTEX.contains(
                        "const vec2 CORNERS_FLIP[6] = vec2[](vec2(0,0), vec2(1,0), vec2(1,1), vec2(0,0), vec2(1,1), vec2(0,1));"),
                "the flipped-diagonal corner table matches the winding check");
        for (double[][] table : new double[][][]{CORNERS, cornersFlip}) {
            for (int axis = 0; axis < 3; axis++) {
                for (boolean negativeFacing : new boolean[]{false, true}) {
                    double[] outward = axisUnit(axis);
                    if (negativeFacing) {
                        outward = new double[]{-outward[0], -outward[1], -outward[2]};
                    }
                    for (int triangle = 0; triangle < 2; triangle++) {
                        double[] p0 = corner(axis, negativeFacing, table[triangle * 3]);
                        double[] p1 = corner(axis, negativeFacing, table[triangle * 3 + 1]);
                        double[] p2 = corner(axis, negativeFacing, table[triangle * 3 + 2]);
                        double[] normal = cross(sub(p1, p0), sub(p2, p0));
                        for (int component = 0; component < 3; component++) {
                            assertEquals(outward[component], normal[component], 0.0,
                                    "axis " + axis + ", negativeFacing " + negativeFacing
                                            + ", triangle " + triangle
                                            + ": the edge cross product is the outward normal,"
                                            + " so the face winds GL counter-clockwise from outside");
                        }
                    }
                }
            }
        }
    }

    @Test
    void thePipelineFrontFaceIsTheVerifiedFramebufferMapping() {
        assertEquals(VK_FRONT_FACE_CLOCKWISE, Lane1TerrainFrontend.FRONT_FACE,
                "GL counter-clockwise winding is Vulkan clockwise in this framebuffer:"
                        + " the transform chain flips Y nowhere, so the OpenGL value would"
                        + " cull every outward axis face");
        assertEquals(
                VulkanCullState.vkFrontFace(VulkanCullState.encode(true,
                        VulkanCullState.GL_BACK, VulkanCullState.GL_CCW)),
                Lane1TerrainFrontend.FRONT_FACE,
                "Lane 1 declares the same front face the GPU-verified GL mapping selects"
                        + " for GL's default pair (docs/evidence/cull-face-2026-11-03.md)");
        assertTrue(Lane1TerrainFrontend.FRONT_FACE != VK_FRONT_FACE_COUNTER_CLOCKWISE,
                "the pre-fix value is the defect this contract exists to keep out");
    }
}
