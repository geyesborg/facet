package org.soutalab.facet.glcompat;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract for the absent-literal guards in
 * {@link CompatShaderTransformer#generatePassthroughVertexShader(String)}:
 * each forwarding scan requires its {@code glsm_*} literal, so skipping the
 * scan when the literal is absent must not change the generated shader, and
 * when the literal is present the original pattern still decides.
 */
class CompatShaderTransformerPassthroughAbsentLiteralScanContractTest {

    @Test
    void absentLiteralsForwardNothing() {
        String out = CompatShaderTransformer.generatePassthroughVertexShader(
                "#version 330 core\nout vec4 color;\nvoid main() { color = vec4(1.0); }\n");
        assertTrue(out.contains("gl_Position"));
        assertFalse(out.contains("a_Color"));
        assertFalse(out.contains("a_TexCoord"));
        assertFalse(out.contains("glsm_FogFragCoord"));
    }

    @Test
    void presentDeclarationsStillForward() {
        String out = CompatShaderTransformer.generatePassthroughVertexShader(
                "in vec4 glsm_FrontColor;\n"
                        + "in vec4 glsm_TexCoord0;\n"
                        + "in vec4 glsm_TexCoord2;\n"
                        + "in vec4 glsm_TexCoord2;\n"
                        + "in float glsm_FogFragCoord;\n");
        assertTrue(out.contains("layout(location = 1) in vec4 a_Color;"));
        assertTrue(out.contains("out vec4 glsm_FrontColor;"));
        assertTrue(out.contains("layout(location = 2) in vec4 a_TexCoord0;"));
        assertTrue(out.contains("layout(location = 5) in vec4 a_TexCoord2;"));
        assertTrue(out.contains("out float glsm_FogFragCoord;"));
        // The duplicate texcoord declaration forwards only once.
        assertTrue(out.indexOf("in vec4 a_TexCoord2") == out.lastIndexOf("in vec4 a_TexCoord2"));
    }

    @Test
    void presentLiteralButNoPatternMatchForwardsNothing() {
        // Longer identifiers, a texcoord with no unit digit, and a non-in
        // declaration all contain a literal but fail the original patterns.
        String out = CompatShaderTransformer.generatePassthroughVertexShader(
                "in vec4 glsm_FrontColorExtra;\n"
                        + "uniform vec4 glsm_FrontColor;\n"
                        + "in vec4 glsm_TexCoord;\n"
                        + "in float glsm_FogFragCoordExtra;\n");
        assertFalse(out.contains("a_Color"));
        assertFalse(out.contains("a_TexCoord"));
        assertFalse(out.contains("out float glsm_FogFragCoord;"));
    }
}
