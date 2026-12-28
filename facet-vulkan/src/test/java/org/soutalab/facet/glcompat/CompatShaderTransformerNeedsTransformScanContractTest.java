package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Perf seat 511 (#1822): {@code needsTransformation} decided whether a mod
 * shader needs compat transformation with a 25-way alternation regex the
 * engine retries at every character, so a shader mentioning none of the
 * triggers paid that full scan on every {@code transform} call. One pass
 * dispatching on the first character now compares names only where their
 * group's common prefix already matches, stopping at the first trigger as
 * {@code find()} did. The rulings are the pattern's: compat builtins match
 * as substrings anywhere, {@code attribute}/{@code varying} only standalone,
 * and a qualifier with a non-ASCII flank keeps the pattern's word-boundary
 * ruling (a trailing combining mark rejects).
 */
class CompatShaderTransformerNeedsTransformScanContractTest {

    @Test
    void everyCompatBuiltinTriggersWhereverItAppears() {
        String[] builtins = {
            "gl_ModelView", "gl_Projection", "gl_NormalMatrix", "gl_TextureMatrix", "gl_FragColor",
            "gl_Fog", "gl_FrontColor", "gl_Color", "gl_Vertex", "gl_MultiTexCoord",
            "gl_TexCoord", "gl_Normal", "ftransform", "texture2D", "texture3D",
            "texelFetch2D", "texelFetch3D", "textureSize2D", "shadow2D", "texture1D",
            "textureCube", "shadow1D", "gl_FrontLightModelProduct", "gl_LightSource", "gl_FrontMaterial"
        };
        for (String builtin : builtins) {
            assertTrue(CompatShaderTransformer.needsTransformation("#version 120\n" + builtin + ";\n"),
                    builtin);
            // Substring ruling: glued inside a longer identifier still triggers.
            assertTrue(CompatShaderTransformer.needsTransformation("x" + builtin + "x;\n"), builtin);
        }
    }

    @Test
    void standaloneQualifiersTriggerAndLongerNamesDoNot() {
        assertTrue(CompatShaderTransformer.needsTransformation("attribute vec3 p;\n"));
        assertTrue(CompatShaderTransformer.needsTransformation("varying vec2 uv;\n"));
        assertTrue(CompatShaderTransformer.needsTransformation("void main() { varying; }"));
        assertFalse(CompatShaderTransformer.needsTransformation("attributes varyings;\n"));
        assertFalse(CompatShaderTransformer.needsTransformation("xattribute _varying attribute1 varying_;\n"));
    }

    @Test
    void partialAndModernSpellingsDoNotTrigger() {
        assertFalse(CompatShaderTransformer.needsTransformation(""));
        assertFalse(CompatShaderTransformer.needsTransformation(
                "#version 120\nvoid main() { gl_Position = vec4(0.0); }\n"));
        assertFalse(CompatShaderTransformer.needsTransformation(
                "uniform sampler2D tex; vec4 c = texture(tex, uv);\n"));
        assertFalse(CompatShaderTransformer.needsTransformation(
                "gl_FragColo gl_Norma texture shadow texelFetch ftransfor;\n"));
    }

    @Test
    void nonAsciiQualifierFlanksKeepThePatternRuling() {
        // A leading non-ASCII letter is still a word boundary for the pattern.
        assertTrue(CompatShaderTransformer.needsTransformation("éattribute vec3 p;\n"));
        // A trailing combining mark is not: the pattern rejects this spelling.
        assertFalse(CompatShaderTransformer.needsTransformation("attributé vec3 p;\n"));
    }

    @Test
    void core330GateStillShortCircuits() {
        assertFalse(CompatShaderTransformer.needsTransformation(
                "#version 330 core\ngl_FragColor = vec4(1.0);\n"));
        assertTrue(CompatShaderTransformer.needsTransformation(
                "#version 330 compatibility\ngl_FragColor = vec4(1.0);\n"));
        assertTrue(CompatShaderTransformer.needsTransformation(
                "#version 120\ngl_FragColor = vec4(1.0);\n"));
    }
}
