package org.soutalab.facet.vulkan.shader;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Contract for unsigned-suffix integer initializers on loose uniforms
 * lowered by {@link ModGlslTranslator}. The initializer seat already
 * strips a trailing {@code u}/{@code U} on both its decimal and hex
 * paths, but the literal pattern only admitted the {@code f} float
 * suffix, so a valid GLSL unsigned initializer
 * ({@code uniform uint mask = 1u;}, {@code 0x10u}) refused as
 * unevaluated before that stripping could run. The suffix is admitted
 * only after integer forms (hex or plain digits); float spellings
 * carrying it ({@code 1.0u}, {@code 1e3u}) still refuse.
 */
class ModGlslUnsignedSuffixInitializerContractTest {

    private static ModGlslTranslator.Result translate(String fragment) {
        return ModGlslTranslator.translate(
                "void main() { gl_Position = vec4(0.0); }", fragment);
    }

    @Test
    void carriesUnsignedSuffixInitializers() {
        String fragment = """
                #version 120
                uniform uint mask = 1u;
                uniform uint bits = 0x10u;
                uniform uvec2 pair = uvec2(2u, 3U);
                uniform int plain = 10;
                uniform float gain = 1.0f;
                void main() { gl_FragColor = vec4(float(mask + bits + pair.x + pair.y + uint(plain)) * gain); }
                """;
        ModGlslTranslator.Result result = translate(fragment);
        assertNull(result.failure(), () -> "unexpected failure: " + result.failure());
        assertArrayEquals(new float[] {1.0f}, result.uniformDefaults().get("mask"));
        assertArrayEquals(new float[] {16.0f}, result.uniformDefaults().get("bits"));
        assertArrayEquals(new float[] {2.0f, 3.0f}, result.uniformDefaults().get("pair"));
        assertArrayEquals(new float[] {10.0f}, result.uniformDefaults().get("plain"));
        assertArrayEquals(new float[] {1.0f}, result.uniformDefaults().get("gain"));
    }

    @Test
    void refusesUnsignedSuffixOnFloatSpellings() {
        for (String spelling : new String[] {"1.0u", "1e3u", ".5u", "1fu"}) {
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
