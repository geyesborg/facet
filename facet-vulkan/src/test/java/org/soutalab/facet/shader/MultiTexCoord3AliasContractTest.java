package org.soutalab.facet.shader;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.model.InputAvailability;
import org.soutalab.facet.shader.transform.PatchShaderType;
import org.soutalab.facet.shader.transform.TransformPatcher;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code gl_MultiTexCoord3} is the fixed-function name of the mid-texture-
 * coordinate attribute; OptiFine re-uses it as the {@code mc_midTexCoord}
 * alias, and pack shaders read it undeclared, like every other legacy
 * attribute builtin. Both alias seats on the pack transform paths keyed the
 * rename on a <em>declaration</em> of {@code gl_MultiTexCoord3}
 * ({@code hasVariable} sees declarations, not uses), so the ordinary
 * undeclared use skipped the rename and the name survived into the emitted
 * core-profile source as an undeclared identifier - and a pack that declared
 * {@code mc_midTexCoord} itself skipped the rename the same way. This pins
 * both seats (ATTRIBUTES via {@code TransformPatcher.patchAttributes},
 * FACET_TERRAIN via {@code TransformPatcher.patchFacetTerrain}): every
 * {@code gl_MultiTexCoord3} use aliases onto the {@code mc_midTexCoord}
 * attribute, which is injected only when the pack did not declare it.
 */
class MultiTexCoord3AliasContractTest {

    private static final String PLAIN_FSH = """
            #version 120
            uniform sampler2D gtexture;
            varying vec2 texcoord;
            void main() {
                gl_FragColor = texture2D(gtexture, texcoord);
            }
            """;

    private static String patchAttributesVertex(String vsh) {
        Map<PatchShaderType, String> transformed = TransformPatcher.patchAttributes(
                vsh, null, PLAIN_FSH, InputAvailability.ALL);
        assertNotNull(transformed);
        String vertex = transformed.get(PatchShaderType.VERTEX);
        assertNotNull(vertex);
        return vertex;
    }

    private static String patchTerrainVertex(String vsh) {
        Map<PatchShaderType, String> transformed = TransformPatcher.patchFacetTerrain(
                vsh, null, PLAIN_FSH);
        assertNotNull(transformed);
        String vertex = transformed.get(PatchShaderType.VERTEX);
        assertNotNull(vertex);
        return vertex;
    }

    @Test
    void undeclaredMultiTexCoord3AliasesToMidTexCoord() {
        String vsh = """
                #version 120
                varying vec2 texcoord;
                varying vec2 midcoord;
                void main() {
                    texcoord = gl_MultiTexCoord0.xy;
                    midcoord = gl_MultiTexCoord3.xy;
                    gl_Position = ftransform();
                }
                """;
        String vertex = patchAttributesVertex(vsh);
        assertFalse(vertex.contains("gl_MultiTexCoord3"),
                "an undeclared gl_MultiTexCoord3 use must not survive the transform:\n" + vertex);
        assertTrue(vertex.contains("mc_midTexCoord"),
                "the use must alias onto the mc_midTexCoord attribute:\n" + vertex);
    }

    @Test
    void packDeclaredMidTexCoordStillAliases() {
        String vsh = """
                #version 120
                attribute vec2 mc_midTexCoord;
                varying vec2 texcoord;
                varying vec2 midcoord;
                void main() {
                    texcoord = gl_MultiTexCoord0.xy;
                    midcoord = gl_MultiTexCoord3.xy + mc_midTexCoord;
                    gl_Position = ftransform();
                }
                """;
        String vertex = patchAttributesVertex(vsh);
        assertFalse(vertex.contains("gl_MultiTexCoord3"),
                "gl_MultiTexCoord3 must alias onto the pack-declared mc_midTexCoord:\n" + vertex);
        assertTrue(vertex.contains("mc_midTexCoord"),
                "the pack-declared attribute must remain:\n" + vertex);
    }

    @Test
    void terrainPathUndeclaredMultiTexCoord3Aliases() {
        String vsh = """
                #version 120
                varying vec2 texcoord;
                varying vec2 midcoord;
                void main() {
                    texcoord = gl_MultiTexCoord0.xy;
                    midcoord = gl_MultiTexCoord3.xy;
                    gl_Position = ftransform();
                }
                """;
        String vertex = patchTerrainVertex(vsh);
        assertFalse(vertex.contains("gl_MultiTexCoord3"),
                "an undeclared gl_MultiTexCoord3 use must not survive the terrain transform:\n" + vertex);
        assertTrue(vertex.contains("iris_MidTex"),
                "the terrain path folds the alias into the mid-texcoord fetch:\n" + vertex);
    }

    @Test
    void noMidTexCoordUseInjectsNothing() {
        String vsh = """
                #version 120
                varying vec2 texcoord;
                void main() {
                    texcoord = gl_MultiTexCoord0.xy;
                    gl_Position = ftransform();
                }
                """;
        String vertex = patchAttributesVertex(vsh);
        assertFalse(vertex.contains("mc_midTexCoord"),
                "a shader that never names the mid-texcoord attribute must not gain it:\n" + vertex);
    }
}
