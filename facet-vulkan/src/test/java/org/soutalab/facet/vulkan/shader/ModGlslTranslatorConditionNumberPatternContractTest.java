package org.soutalab.facet.vulkan.shader;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * A {@code #if} condition number is read over patterns compiled once
 * instead of recompiling the suffix and digit patterns on every literal.
 * The ruling is unchanged: hex, octal and decimal spellings keep their
 * values with the integer suffix dropped, and a spelling outside those
 * shapes stays undecidable rather than being read as a nearer number.
 */
class ModGlslTranslatorConditionNumberPatternContractTest {

    private static final String QUAD_VERTEX = """
            #version 120
            attribute vec2 position;
            varying vec2 uv;
            void main(void) {
                gl_Position = vec4(position, 0.0, 1.0);
                uv = position * 0.5 + 0.5;
            }
            """;

    /** The type of {@code gain} the condition selects: float when it holds, int when it does not. */
    private static String selectedType(String condition) {
        String fragment = "#version 120\n"
                + "#if " + condition + "\n"
                + "uniform float gain;\n"
                + "#else\n"
                + "uniform int gain;\n"
                + "#endif\n"
                + "void main() { gl_FragColor = vec4(gain); }\n";
        ModGlslTranslator.Result result = ModGlslTranslator.translate(QUAD_VERTEX, fragment);
        assertNull(result.failure(), () -> "unexpected failure: " + result.failure());
        assertEquals(1, result.uniforms().size());
        assertEquals("gain", result.uniforms().get(0).name());
        return result.uniforms().get(0).type();
    }

    @Test
    void hexOctalDecimalAndSuffixSpellingsKeepTheirValues() {
        assertEquals("float", selectedType("0x1F == 31"));
        assertEquals("float", selectedType("0X1fU == 31"));
        assertEquals("float", selectedType("010 == 8"));
        assertEquals("float", selectedType("07l == 7"));
        assertEquals("float", selectedType("42UL == 42"));
        assertEquals("float", selectedType("0 == 0"));
        // The same spellings read at their own radix, not the decimal one.
        assertEquals("int", selectedType("0x10 == 10"));
        assertEquals("int", selectedType("010 == 10"));
        assertEquals("int", selectedType("42u == 43"));
    }

    @Test
    void spellingsOutsideTheShapesStayUndecidable() {
        // 08 is not octal, 0x carries no digits, 12a is not decimal and
        // the last overflows: each condition is undecidable, so both
        // arms are extracted and the two gains collide as a refusal
        // instead of one arm being picked on a guessed value.
        for (String condition : List.of("08 == 8", "0x == 0", "12a == 12",
                "99999999999999999999999 == 1")) {
            String fragment = "#version 120\n"
                    + "#if " + condition + "\n"
                    + "uniform float gain;\n"
                    + "#else\n"
                    + "uniform int gain;\n"
                    + "#endif\n"
                    + "void main() { gl_FragColor = vec4(gain); }\n";
            ModGlslTranslator.Result result = ModGlslTranslator.translate(QUAD_VERTEX, fragment);
            assertNotNull(result.failure(), condition);
        }
    }

    @Test
    void repeatedCallsOverSharedPatternsAreIdentical() {
        for (int i = 0; i < 3; i++) {
            assertEquals("float", selectedType("0x2A == 052"));
            assertEquals("int", selectedType("0x2A == 42u + 1"));
        }
    }
}
