package org.soutalab.facet.vulkan.shader;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Contract for octal integer initializers on loose uniforms lowered by
 * {@link ModGlslTranslator}. A pure leading-zero digit string is a GLSL
 * octal integer ({@code 010} is 8), as the condition evaluator in the same
 * file already reads it, but the initializer seat fell through to bare
 * {@code Double.parseDouble}, so {@code uniform int mask = 010;} carried
 * the default 10 and the invalid octal spellings {@code 08}/{@code 019}
 * carried 8/19 instead of refusing like other garbled initializers. Float
 * forms ({@code 01.0}, {@code 0.5}, exponents, the {@code f} suffix), hex
 * and plain decimal keep their existing reads.
 */
class ModGlslOctalInitializerContractTest {

    private static ModGlslTranslator.Result translate(String fragment) {
        return ModGlslTranslator.translate(
                "void main() { gl_Position = vec4(0.0); }", fragment);
    }

    @Test
    void carriesOctalInitializersAtTheirOctalValue() {
        String fragment = """
                #version 120
                uniform int mask = 010;
                uniform int bits = 077;
                uniform ivec2 pair = ivec2(010, 07);
                uniform int plain = 10;
                uniform int hex = 0x10;
                uniform float gain = 01.0;
                void main() { gl_FragColor = vec4(float(mask + bits + pair.x + pair.y + plain + hex) * gain); }
                """;
        ModGlslTranslator.Result result = translate(fragment);
        assertNull(result.failure(), () -> "unexpected failure: " + result.failure());
        assertArrayEquals(new float[] {8.0f}, result.uniformDefaults().get("mask"));
        assertArrayEquals(new float[] {63.0f}, result.uniformDefaults().get("bits"));
        assertArrayEquals(new float[] {8.0f, 7.0f}, result.uniformDefaults().get("pair"));
        assertArrayEquals(new float[] {10.0f}, result.uniformDefaults().get("plain"));
        assertArrayEquals(new float[] {16.0f}, result.uniformDefaults().get("hex"));
        assertArrayEquals(new float[] {1.0f}, result.uniformDefaults().get("gain"));
    }

    @Test
    void refusesInvalidOctalInitializers() {
        for (String spelling : new String[] {"08", "019", "09"}) {
            String fragment = """
                    #version 120
                    uniform int mask = %s;
                    void main() { gl_FragColor = vec4(float(mask)); }
                    """.formatted(spelling);
            ModGlslTranslator.Result result = translate(fragment);
            assertNotNull(result.failure(), spelling);
            assertTrue(result.failure().contains("initializer this lowering does not evaluate"),
                    result.failure());
        }
    }
}
