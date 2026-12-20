package org.soutalab.facet.shader.transform;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.glcompat.CompatShaderTransformer;
import org.soutalab.facet.shader.model.InputAvailability;
import org.soutalab.facet.shader.transform.PatchShaderType;

/**
 * {@code gl_FogFragCoord} is the vertex's eye-space distance, but both supply seats wrote a
 * constant {@code 0.0}: a pack or a legacy shader reading it saw fog depth zero everywhere.
 * The pipelines now write the real eye-space |z| from the position each one carries -
 * {@code iris_Vertex} on the attribute route, {@code facet_getVertexPosition()} on Facet
 * terrain (whose init lands earlier in main by prepend order), {@code glsm_Vertex} in the
 * compat transform when the source positions through it. Composite/final program vertices
 * are a generated fullscreen triangle with no scene-space position, so those keep 0.0.
 */
class FogFragCoordSupplyContractTest {

    private static final String VSH = """
            #version 120
            void main() { gl_Position = ftransform(); }
            """;
    private static final String FSH = """
            #version 120
            void main() { gl_FragData[0] = vec4(1.0); }
            """;

    @Test
    void attributeVertexWritesEyeSpaceZ() {
        String vsh = TransformPatcher.patchAttributes(VSH, null, FSH, InputAvailability.ALL)
                .get(PatchShaderType.VERTEX);
        assertTrue(vsh.contains("iris_FogFragCoord = abs((iris_ModelViewMatrix * iris_Vertex).z);"),
                "attribute vertex must write eye-space |z| to the fog varying, got:\n" + vsh);
    }

    @Test
    void facetTerrainVertexWritesEyeSpaceZ() {
        String vsh = TransformPatcher.patchFacetTerrain(VSH, null, FSH)
                .get(PatchShaderType.VERTEX);
        assertTrue(vsh.contains("iris_FogFragCoord = abs((iris_ModelViewMatrix * facet_getVertexPosition()).z);"),
                "terrain vertex must write eye-space |z| to the fog varying, got:\n" + vsh);
        // The fetch init is prepended after the fog line, so it must land earlier in main.
        int init = vsh.indexOf("facet_terrain_init();");
        int fog = vsh.indexOf("iris_FogFragCoord =");
        assertTrue(init >= 0 && fog > init,
                "facet_terrain_init() must run before the fog write, got:\n" + vsh);
    }

    @Test
    void compositeVertexKeepsConstant() {
        String vsh = TransformPatcher.patchComposite(VSH, null, FSH)
                .get(PatchShaderType.VERTEX);
        assertTrue(vsh.contains("iris_FogFragCoord = 0.0f;"),
                "composite's generated fullscreen triangle has no scene-space position, got:\n" + vsh);
    }

    // CompatShaderTransformer re-serializes the AST, which spaces every token;
    // judge on the whitespace-stripped form.
    private static String packed(String source) {
        return source.replaceAll("\\s+", "");
    }

    @Test
    void compatVertexWritesEyeSpaceZWhenPositioned() {
        String out = CompatShaderTransformer.transform(VSH, false);
        assertTrue(packed(out).contains("glsm_FogFragCoord=abs((glsm_ModelViewMatrix*glsm_Vertex).z);"),
                "compat vertex with gl_Vertex/ftransform must write eye-space |z|, got:\n" + out);
        assertTrue(packed(out).contains("invec4glsm_Vertex"), "glsm_Vertex must be declared, got:\n" + out);
    }

    @Test
    void compatVertexWithoutPositionKeepsConstant() {
        // gl_MultiTexCoord0 pulls the source onto the legacy path without any
        // position attribute, so glsm_Vertex is never declared.
        String vsh = """
                #version 120
                varying vec2 uv;
                void main() { uv = gl_MultiTexCoord0.xy; gl_Position = vec4(0.0, 0.0, 0.0, 1.0); }
                """;
        String out = CompatShaderTransformer.transform(vsh, false);
        assertTrue(packed(out).contains("glsm_FogFragCoord=0.0;"),
                "a vertex source with no position attribute keeps the constant, got:\n" + out);
        assertFalse(packed(out).contains("glsm_Vertex"), "no glsm_Vertex may be referenced or declared, got:\n" + out);
    }
}
