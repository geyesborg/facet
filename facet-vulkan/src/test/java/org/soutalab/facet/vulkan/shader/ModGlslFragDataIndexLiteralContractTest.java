package org.soutalab.facet.vulkan.shader;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Contract for GLSL integer-constant spellings of the {@code gl_FragData}
 * draw-buffer index lowered by {@link ModGlslTranslator}. The index pattern
 * captured only {@code \d+} and echoed the capture into the lowered name
 * while the output declaration is emitted under the parsed index, so
 * {@code gl_FragData[01]} wrote an undeclared {@code facet_FragData01} and
 * {@code gl_FragData[00]} an undeclared {@code facet_FragData00} instead of
 * {@code facet_FragColor}; the constant spellings {@code gl_FragData[0x1]}
 * and {@code gl_FragData[1u]} refused as a non-constant index, and an
 * overflowing index escaped as a bare {@link NumberFormatException}. The
 * index now takes the same written-radix reading as a layout value, and the
 * lowered name is the parsed index.
 */
class ModGlslFragDataIndexLiteralContractTest {

    private static final String VERTEX = """
            #version 120
            attribute vec2 position;
            void main(void) {
                gl_Position = vec4(position, 0.0, 1.0);
            }
            """;

    @Test
    void lowersEveryConstantSpellingToTheDeclaredOutput() {
        String fragment = """
                #version 120
                void main() {
                    gl_FragData[00] = vec4(1.0, 0.0, 0.0, 1.0);
                    gl_FragData[01] = vec4(0.0, 1.0, 0.0, 1.0);
                    gl_FragData[0x2] = vec4(0.0, 0.0, 1.0, 1.0);
                    gl_FragData[3u] = vec4(1.0);
                }
                """;
        ModGlslTranslator.Result result = ModGlslTranslator.translate(VERTEX, fragment);
        assertNull(result.failure(), () -> "unexpected failure: " + result.failure());
        assertEquals(4, result.fragOutputCount());
        assertTrue(result.fragment().contains("facet_FragColor = vec4(1.0, 0.0, 0.0, 1.0);"),
                result.fragment());
        assertTrue(result.fragment().contains("layout(location = 1) out vec4 facet_FragData1;"),
                result.fragment());
        assertTrue(result.fragment().contains("facet_FragData1 = vec4(0.0, 1.0, 0.0, 1.0);"),
                result.fragment());
        assertTrue(result.fragment().contains("facet_FragData2 = vec4(0.0, 0.0, 1.0, 1.0);"),
                result.fragment());
        assertTrue(result.fragment().contains("facet_FragData3 = vec4(1.0);"), result.fragment());
        assertFalse(result.fragment().contains("facet_FragData00"), result.fragment());
        assertFalse(result.fragment().contains("facet_FragData01"), result.fragment());
        assertFalse(result.fragment().contains("gl_FragData"), result.fragment());
    }

    @Test
    void refusesPastCeilingInvalidOctalOverflowAndDynamicIndices() {
        // Octal 010 is draw buffer 8, past the lowered ceiling, exactly as decimal 8 already refused.
        ModGlslTranslator.Result octal = ModGlslTranslator.translate(VERTEX,
                "void main() { gl_FragData[010] = vec4(1.0); }");
        assertNotNull(octal.failure());
        assertTrue(octal.failure().contains("gl_FragData[8]"), octal.failure());

        ModGlslTranslator.Result hex = ModGlslTranslator.translate(VERTEX,
                "void main() { gl_FragData[0x8] = vec4(1.0); }");
        assertNotNull(hex.failure());
        assertTrue(hex.failure().contains("gl_FragData[8]"), hex.failure());

        for (String spelling : new String[] {"08", "9999999999"}) {
            ModGlslTranslator.Result result = ModGlslTranslator.translate(VERTEX,
                    "void main() { gl_FragData[" + spelling + "] = vec4(1.0); }");
            assertNotNull(result.failure(), spelling);
            assertTrue(result.failure().contains("gl_FragData[" + spelling + "]"),
                    result.failure());
        }

        ModGlslTranslator.Result dynamic = ModGlslTranslator.translate(VERTEX,
                "uniform int i;\nvoid main() { gl_FragData[i] = vec4(1.0); }");
        assertNotNull(dynamic.failure());
        assertTrue(dynamic.failure().contains("non-constant"), dynamic.failure());
    }
}
