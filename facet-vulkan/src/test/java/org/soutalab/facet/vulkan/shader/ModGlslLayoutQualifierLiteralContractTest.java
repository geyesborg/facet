package org.soutalab.facet.vulkan.shader;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Contract for GLSL integer-constant spellings in layout qualifiers lowered
 * by {@link ModGlslTranslator}. A layout value may be written in hex
 * ({@code location = 0x2}), octal ({@code binding = 010} is 8) or with a
 * {@code u} suffix, but every layout pattern captured only {@code \d+} and
 * read it with bare {@code Integer.parseInt}: hex seated the declaration at
 * 0 (the capture stopped at the {@code x}) and octal at its decimal reading,
 * silently binding a different attribute, output or descriptor than the
 * source named. Decimal spellings keep their existing seats, and the
 * invalid octal spellings {@code 08}/{@code 09} refuse instead of seating
 * at 8/9.
 */
class ModGlslLayoutQualifierLiteralContractTest {

    @Test
    void seatsHexOctalAndSuffixedLayoutValuesAtTheirWrittenValue() {
        String vertex = """
                #version 330
                layout(location = 0x2) in vec3 pos;
                layout(location = 010) in vec2 uv;
                layout(location = 3u) in vec3 nrm;
                out vec2 vUv;
                void main() {
                    vUv = uv;
                    gl_Position = vec4(pos + nrm, 1.0);
                }
                """;
        String fragment = """
                #version 330
                layout(binding = 0x5) uniform sampler2D tex;
                layout(std140, binding = 010) uniform Tint {
                    vec4 tint;
                };
                in vec2 vUv;
                layout(location = 0x1) out vec4 colour;
                void main() {
                    colour = texture(tex, vUv) * tint;
                }
                """;
        ModGlslTranslator.Result result = ModGlslTranslator.translate(vertex, fragment);
        assertNull(result.failure(), () -> "unexpected failure: " + result.failure());
        assertEquals(2, attributeLocation(result, "pos"));
        assertEquals(8, attributeLocation(result, "uv"));
        assertEquals(3, attributeLocation(result, "nrm"));
        assertTrue(result.fragment().contains("layout(location = 1) out vec4 colour;"),
                result.fragment());
        assertEquals(1, result.samplers().size());
        assertEquals(5, result.samplers().get(0).initialUnit());
        assertEquals(1, result.blocks().size());
        assertEquals(8, result.blocks().get(0).declaredPoint());
    }

    @Test
    void refusesInvalidOctalLayoutValues() {
        for (String spelling : new String[] {"08", "09"}) {
            String vertex = """
                    #version 330
                    layout(location = %s) in vec3 pos;
                    void main() { gl_Position = vec4(pos, 1.0); }
                    """.formatted(spelling);
            String fragment = """
                    #version 330
                    layout(location = 0) out vec4 colour;
                    void main() { colour = vec4(1.0); }
                    """;
            ModGlslTranslator.Result result = ModGlslTranslator.translate(vertex, fragment);
            assertNotNull(result.failure(), spelling);
        }
    }

    private static int attributeLocation(ModGlslTranslator.Result result, String name) {
        return result.attributes().stream()
                .filter(attribute -> attribute.name().equals(name))
                .findFirst()
                .orElseThrow(() -> new AssertionError("no attribute " + name + " in " + result.attributes()))
                .location();
    }
}
