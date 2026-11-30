package org.soutalab.facet.shader.transform;

import org.junit.jupiter.api.Test;
import org.taumc.glsl.ShaderParser;
import org.taumc.glsl.Transformer;

import java.util.EnumMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SamplerAliasDeduplicatorTest {

    private static String transformFragment(String glsl) {
        Map<PatchShaderType, Transformer> trees = new EnumMap<>(PatchShaderType.class);
        trees.put(PatchShaderType.FRAGMENT,
                new Transformer(ShaderParser.parseShader(glsl).full()));
        // The Parameters argument is unused by the alias deduplicator.
        SamplerAliasDeduplicator.transformGrouped(trees, null);
        StringBuilder out = new StringBuilder();
        trees.get(PatchShaderType.FRAGMENT).mutateTree(tree ->
                out.append(GlslTransformHelpers.getFormattedShader(tree, "")));
        return out.toString();
    }

    @Test
    void legacyShadowSamplerSpellingsFoldToTheirCanonicalAttachments() {
        // Complementary audit INT-19: "shadow" is the classic spelling of
        // shadowtex0 and "shadowcolor" of shadowcolor0. Both canonical names
        // are real attachments, so the declarations fold onto them.
        String formatted = transformFragment("""
                #version 120
                uniform sampler2D shadow;
                uniform sampler2D shadowcolor;
                void main() {
                    vec4 a = texture2D(shadow, vec2(0.5));
                    vec4 b = texture2D(shadowcolor, vec2(0.5));
                    gl_FragColor = a + b;
                }
                """);
        assertTrue(formatted.contains("shadowtex0"), formatted);
        assertTrue(formatted.contains("shadowcolor0"), formatted);
        assertFalse(formatted.contains("sampler2D shadow;"), formatted);
        assertFalse(formatted.contains("sampler2D shadowcolor;"), formatted);
    }

    @Test
    void hardwareSamplerSpellingsAreNotFolded() {
        // The HW spellings stay untouched: there is no hardware-sampler
        // entity behind them and SEPARATE_HARDWARE_SAMPLERS is not
        // engine-supported (INT-06), so no alias is registered for them.
        String formatted = transformFragment("""
                #version 120
                uniform sampler2D shadowtex0HW;
                void main() {
                    gl_FragColor = texture2D(shadowtex0HW, vec2(0.5));
                }
                """);
        assertTrue(formatted.contains("shadowtex0HW"), formatted);
    }
}
