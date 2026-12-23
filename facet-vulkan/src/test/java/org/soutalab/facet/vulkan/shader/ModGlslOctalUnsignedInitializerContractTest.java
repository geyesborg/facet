package org.soutalab.facet.vulkan.shader;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Contract for octal unsigned integer initializers on loose uniforms
 * lowered by {@link ModGlslTranslator}. The octal seat checks for a pure
 * leading-zero digit string before the unsigned suffix is stripped, so a
 * valid GLSL octal unsigned initializer ({@code uniform uint mask = 010u;})
 * missed the octal read and bare {@code Double.parseDouble} carried its
 * decimal spelling 10 instead of 8, while the invalid octal spellings
 * {@code 08u}/{@code 019u} carried 8/19 instead of refusing like their
 * suffix-less forms. Plain octal, decimal unsigned, hex unsigned and
 * float forms keep their existing reads.
 */
class ModGlslOctalUnsignedInitializerContractTest {

    private static ModGlslTranslator.Result translate(String fragment) {
        return ModGlslTranslator.translate(
                "void main() { gl_Position = vec4(0.0); }", fragment);
    }

    @Test
    void carriesOctalUnsignedInitializersAtTheirOctalValue() {
        String fragment = """
                #version 120
                uniform uint mask = 010u;
                uniform uint bits = 077U;
                uniform uvec2 pair = uvec2(010u, 07u);
                uniform int plainOctal = 010;
                uniform uint plainUnsigned = 10u;
                uniform uint hex = 0x10u;
                uniform float gain = 01.0;
                void main() { gl_FragColor = vec4(float(mask + bits + pair.x + pair.y + uint(plainOctal) + plainUnsigned + hex) * gain); }
                """;
        ModGlslTranslator.Result result = translate(fragment);
        assertNull(result.failure(), () -> "unexpected failure: " + result.failure());
        assertArrayEquals(new float[] {8.0f}, result.uniformDefaults().get("mask"));
        assertArrayEquals(new float[] {63.0f}, result.uniformDefaults().get("bits"));
        assertArrayEquals(new float[] {8.0f, 7.0f}, result.uniformDefaults().get("pair"));
        assertArrayEquals(new float[] {8.0f}, result.uniformDefaults().get("plainOctal"));
        assertArrayEquals(new float[] {10.0f}, result.uniformDefaults().get("plainUnsigned"));
        assertArrayEquals(new float[] {16.0f}, result.uniformDefaults().get("hex"));
        assertArrayEquals(new float[] {1.0f}, result.uniformDefaults().get("gain"));
    }

    @Test
    void refusesInvalidOctalUnsignedInitializers() {
        for (String spelling : new String[] {"08u", "019u", "09U"}) {
            String fragment = """
                    #version 120
                    uniform uint mask = %s;
                    void main() { gl_FragColor = vec4(float(mask)); }
                    """.formatted(spelling);
            ModGlslTranslator.Result result = translate(fragment);
            assertNotNull(result.failure(), spelling);
            assertTrue(result.failure().contains("initializer this lowering does not evaluate"),
                    result.failure());
        }
    }
}
