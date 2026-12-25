package org.soutalab.facet.vulkan.shader;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * A leading-zero initializer's pure-digit check runs over the decimal-digits
 * pattern the translator already compiled for condition numbers instead of
 * recompiling the same constant regex through {@code String.matches} for
 * every such literal. The ruling is unchanged: valid octal spellings carry
 * their octal value (signed and unsigned included), invalid octal spellings
 * refuse, and float, decimal and hex forms keep their existing reads.
 */
class ModGlslTranslatorOctalDigitsPatternContractTest {

    private static ModGlslTranslator.Result translate(String fragment) {
        return ModGlslTranslator.translate(
                "void main() { gl_Position = vec4(0.0); }", fragment);
    }

    @Test
    void validOctalSpellingsStillCarryTheirOctalValue() {
        String fragment = """
                #version 120
                uniform int mask = 010;
                uniform int negative = -010;
                uniform uint bits = 077U;
                uniform ivec2 pair = ivec2(010, 07);
                void main() { gl_FragColor = vec4(float(mask + negative + pair.x + pair.y) + float(bits)); }
                """;
        ModGlslTranslator.Result result = translate(fragment);
        assertNull(result.failure(), () -> "unexpected failure: " + result.failure());
        assertArrayEquals(new float[] {8.0f}, result.uniformDefaults().get("mask"));
        assertArrayEquals(new float[] {-8.0f}, result.uniformDefaults().get("negative"));
        assertArrayEquals(new float[] {63.0f}, result.uniformDefaults().get("bits"));
        assertArrayEquals(new float[] {8.0f, 7.0f}, result.uniformDefaults().get("pair"));
    }

    @Test
    void invalidOctalSpellingsStillRefuse() {
        for (String spelling : new String[] {"08", "019", "08u", "-09"}) {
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

    @Test
    void floatDecimalAndHexFormsKeepTheirReadsAndRepeatIdentically() {
        String fragment = """
                #version 120
                uniform float gain = 01.0;
                uniform float half = 0.5;
                uniform int plain = 10;
                uniform int hex = 0x10;
                uniform int zero = 0;
                void main() { gl_FragColor = vec4((gain + half) * float(plain + hex + zero)); }
                """;
        ModGlslTranslator.Result first = translate(fragment);
        ModGlslTranslator.Result second = translate(fragment);
        assertNull(first.failure(), () -> "unexpected failure: " + first.failure());
        assertArrayEquals(new float[] {1.0f}, first.uniformDefaults().get("gain"));
        assertArrayEquals(new float[] {0.5f}, first.uniformDefaults().get("half"));
        assertArrayEquals(new float[] {10.0f}, first.uniformDefaults().get("plain"));
        assertArrayEquals(new float[] {16.0f}, first.uniformDefaults().get("hex"));
        assertArrayEquals(new float[] {0.0f}, first.uniformDefaults().get("zero"));
        assertEquals(first.fragment(), second.fragment());
        assertEquals(first.uniformDefaults().keySet(), second.uniformDefaults().keySet());
    }
}
