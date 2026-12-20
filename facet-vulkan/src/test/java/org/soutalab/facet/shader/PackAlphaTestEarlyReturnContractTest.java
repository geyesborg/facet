package org.soutalab.facet.shader;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.model.InputAvailability;
import org.soutalab.facet.shader.transform.PatchShaderType;
import org.soutalab.facet.shader.transform.TransformPatcher;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The injected alpha-test discard is appended to the tail of {@code main()}
 * (CommonTransformer's core-profile fragment flattening): a pack fragment
 * whose own main leaves through an early {@code return;} never reaches the
 * tail, so the alpha test is dropped on that path and texels it must kill
 * survive (cutout geometry renders whole). Every exit path out of main must
 * run the check, the same treatment the clip-plane epilogue already gives
 * its appended code.
 */
class PackAlphaTestEarlyReturnContractTest {

    private static final String TERRAIN_VSH = """
            #version 120
            varying vec2 texcoord;
            varying vec4 color;
            void main() {
                texcoord = gl_MultiTexCoord0.xy;
                color = gl_Color;
                gl_Position = ftransform();
            }
            """;

    // Writes output 0, then leaves main early on one path: the tail-appended
    // alpha test is unreachable there.
    private static final String FSH_EARLY_RETURN = """
            #version 120
            uniform sampler2D texture;
            varying vec2 texcoord;
            varying vec4 color;
            void main() {
                gl_FragData[0] = texture2D(texture, texcoord) * color;
                if (color.a >= 0.99) {
                    return;
                }
                gl_FragData[0].rgb *= 0.5;
            }
            """;

    private static int occurrences(String haystack, String needle) {
        int count = 0;
        for (int i = haystack.indexOf(needle); i >= 0; i = haystack.indexOf(needle, i + 1)) {
            count++;
        }
        return count;
    }

    @Test
    void terrainEarlyReturnStillRunsTheInjectedAlphaTest() {
        String fsh = TransformPatcher.patchFacetTerrain(TERRAIN_VSH, null, FSH_EARLY_RETURN)
                .get(PatchShaderType.FRAGMENT);
        assertNotNull(fsh);
        assertTrue(fsh.contains("iris_currentAlphaTest"), "the alpha-test seat is injected:\n" + fsh);
        assertEquals(2, occurrences(fsh, "discard"),
                "the alpha test must run before the pack's return and at the tail:\n" + fsh);
        assertTrue(fsh.indexOf("discard") < fsh.indexOf("return"),
                "the discard must precede the pack's own return:\n" + fsh);
    }

    @Test
    void attributesEarlyReturnStillRunsTheInjectedAlphaTest() {
        Map<PatchShaderType, String> patched = TransformPatcher.patchAttributes(
                TERRAIN_VSH, null, FSH_EARLY_RETURN, InputAvailability.ALL, null, false);
        String fsh = patched.get(PatchShaderType.FRAGMENT);
        assertNotNull(fsh);
        assertEquals(2, occurrences(fsh, "discard"),
                "the catalog programs owe the alpha test on the early-return path too:\n" + fsh);
    }

    @Test
    void returnsInHelperFunctionsAreNotRewritten() {
        String fsh = """
                #version 120
                uniform sampler2D texture;
                varying vec2 texcoord;
                varying vec4 color;
                float gain() {
                    if (texcoord.x > 0.5) return 2.0;
                    return 1.0;
                }
                void main() {
                    gl_FragData[0] = texture2D(texture, texcoord) * color * gain();
                    if (color.a >= 0.99) {
                        return;
                    }
                }
                """;
        String patched = TransformPatcher.patchFacetTerrain(TERRAIN_VSH, null, fsh)
                .get(PatchShaderType.FRAGMENT);
        assertNotNull(patched);
        assertEquals(2, occurrences(patched, "discard"),
                "returns in non-main functions must not run the fragment discard:\n" + patched);
    }

    @Test
    void unbracedEarlyReturnStillRunsTheInjectedAlphaTest() {
        String fsh = """
                #version 120
                uniform sampler2D texture;
                varying vec2 texcoord;
                varying vec4 color;
                void main() {
                    gl_FragData[0] = texture2D(texture, texcoord) * color;
                    if (color.a >= 0.99) return;
                    gl_FragData[0].rgb *= 0.5;
                }
                """;
        String patched = TransformPatcher.patchFacetTerrain(TERRAIN_VSH, null, fsh)
                .get(PatchShaderType.FRAGMENT);
        assertNotNull(patched);
        assertEquals(2, occurrences(patched, "discard"),
                "an unbraced `if (...) return;` must not drop the alpha test either:\n" + patched);
    }

    @Test
    void mainWithoutEarlyReturnKeepsTheSingleTailCheck() {
        String fsh = """
                #version 120
                uniform sampler2D texture;
                varying vec2 texcoord;
                varying vec4 color;
                void main() {
                    gl_FragData[0] = texture2D(texture, texcoord) * color;
                }
                """;
        String patched = TransformPatcher.patchFacetTerrain(TERRAIN_VSH, null, fsh)
                .get(PatchShaderType.FRAGMENT);
        assertNotNull(patched);
        assertEquals(1, occurrences(patched, "discard"),
                "a main without early returns keeps exactly the tail check:\n" + patched);
    }
}
