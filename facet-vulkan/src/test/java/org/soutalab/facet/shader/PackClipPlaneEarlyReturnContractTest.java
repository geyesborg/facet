package org.soutalab.facet.shader;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.model.InputAvailability;
import org.soutalab.facet.shader.transform.PatchShaderType;
import org.soutalab.facet.shader.transform.TransformPatcher;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The native clip-plane epilogue must run on every path out of vertex
 * main. On the Vulkan path ({@code injectNativeClipPlanes} with the
 * SDL-GPU form off) the transform prepends the {@code gl_ClipDistance}
 * zero-init and appends the conditional dot products at main's tail - so
 * a pack vertex main that early-returns left the epilogue unreachable on
 * that path and gl_ClipDistance[0..7] kept the zero defaults: every
 * enabled user clip plane read distance 0 (inside the kept half-space)
 * and geometry the game asked to clip rendered anyway. The SDL-GPU form
 * already rewrote each return to run its plane code first; this pins the
 * same guarantee on the Vulkan form: each exit from main applies the
 * planes exactly once.
 */
class PackClipPlaneEarlyReturnContractTest {

    private static final String APPLY_PLANES = "if (glsm_ClipPlanesEnabled) {";

    private static final String EARLY_RETURN_VSH = """
            #version 120
            uniform float facet_skip;

            void main() {
                if (facet_skip > 0.0) {
                    gl_Position = vec4(0.0);
                    return;
                }
                gl_Position = gl_ProjectionMatrix * gl_ModelViewMatrix * gl_Vertex;
            }
            """;

    private static final String UNBRACED_RETURN_VSH = """
            #version 120
            uniform float facet_skip;

            void main() {
                if (facet_skip > 0.0) return;
                gl_Position = gl_ProjectionMatrix * gl_ModelViewMatrix * gl_Vertex;
            }
            """;

    private static final String PLAIN_FSH = """
            #version 120
            void main() {
                gl_FragColor = vec4(1.0);
            }
            """;

    private static int occurrences(String text, String needle) {
        int count = 0;
        for (int at = text.indexOf(needle); at >= 0; at = text.indexOf(needle, at + 1)) {
            count++;
        }
        return count;
    }

    private static String transformVertex(String vsh) {
        Map<PatchShaderType, String> transformed = TransformPatcher.patchAttributes(
                vsh, null, PLAIN_FSH, InputAvailability.ALL, null);
        assertNotNull(transformed);
        String vertex = transformed.get(PatchShaderType.VERTEX);
        assertNotNull(vertex);
        assertTrue(vertex.contains("glsm_ClipPlanesEnabled"),
                "the clip-capable attribute transform must inject the plane gate: " + vertex);
        return vertex;
    }

    @Test
    void aBracedEarlyReturnStillAppliesThePlanes() {
        String vertex = transformVertex(EARLY_RETURN_VSH);
        assertTrue(vertex.contains("return"),
                "the pack's early return must survive the transform: " + vertex);
        // Two exits from main - the early return and the fall-through tail -
        // each carry the conditional plane application.
        org.junit.jupiter.api.Assertions.assertEquals(2, occurrences(vertex, APPLY_PLANES),
                "the early-return path must apply the clip planes before returning: " + vertex);
    }

    @Test
    void anUnbracedEarlyReturnStillAppliesThePlanes() {
        String vertex = transformVertex(UNBRACED_RETURN_VSH);
        org.junit.jupiter.api.Assertions.assertEquals(2, occurrences(vertex, APPLY_PLANES),
                "an unbraced early return must apply the clip planes before returning: " + vertex);
    }
}
