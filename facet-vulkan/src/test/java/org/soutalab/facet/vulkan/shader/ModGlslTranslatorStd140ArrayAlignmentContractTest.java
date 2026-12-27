package org.soutalab.facet.vulkan.shader;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.shader.ModGlslTranslator.Result;
import org.soutalab.facet.vulkan.shader.ModGlslTranslator.UniformMember;

/**
 * std140 array alignment: an array's base alignment is its element's base alignment
 * rounded up to the vec4 alignment (16), so double-precision arrays align to 32 instead
 * of 16 and a preceding float pad seats them on the 32-byte boundary.
 */
final class ModGlslTranslatorStd140ArrayAlignmentContractTest {

    private static final String EMPTY_VERTEX = """
            #version 120
            void main() { gl_Position = vec4(0.0); }
            """;

    @Test
    void arraysAlignToTheirElementAlignmentRoundedUpToSixteen() {
        assertArrayEquals(new int[] {16, 32}, ModGlslTranslator.std140("float", 2));
        assertArrayEquals(new int[] {16, 32}, ModGlslTranslator.std140("double", 2));
        assertArrayEquals(new int[] {16, 32}, ModGlslTranslator.std140("vec2", 2));
        assertArrayEquals(new int[] {16, 32}, ModGlslTranslator.std140("vec3", 2));
        assertArrayEquals(new int[] {16, 32}, ModGlslTranslator.std140("vec4", 2));
        assertArrayEquals(new int[] {16, 64}, ModGlslTranslator.std140("mat2", 2));
        assertArrayEquals(new int[] {16, 96}, ModGlslTranslator.std140("mat3", 2));
        assertArrayEquals(new int[] {16, 128}, ModGlslTranslator.std140("mat4", 2));
        assertArrayEquals(new int[] {16, 32}, ModGlslTranslator.std140("dvec2", 2));
        assertArrayEquals(new int[] {16, 64}, ModGlslTranslator.std140("dmat2", 2));
        assertArrayEquals(new int[] {32, 64}, ModGlslTranslator.std140("dvec3", 2));
        assertArrayEquals(new int[] {32, 64}, ModGlslTranslator.std140("dvec4", 2));
        assertArrayEquals(new int[] {32, 192}, ModGlslTranslator.std140("dmat3", 2));
        assertArrayEquals(new int[] {32, 256}, ModGlslTranslator.std140("dmat4", 2));
        assertArrayEquals(new int[] {32, 128}, ModGlslTranslator.std140("dmat2x3", 2));
        assertArrayEquals(new int[] {16, 96}, ModGlslTranslator.std140("dmat3x2", 2));
    }

    @Test
    void doublePrecisionArraysAfterAFloatPadSeatAtThirtyTwo() {
        Result result = ModGlslTranslator.translateDirect(EMPTY_VERTEX, """
                #version 120
                uniform float lead;
                uniform dvec3 anchors[2];
                uniform dvec4 points[2];
                uniform dmat3 frames[2];
                void main() {
                    gl_FragColor = vec4(float(lead) + float(anchors[1].x) + float(points[1].x)
                            + float(frames[1][0][0]), 0.0, 0.0, 1.0);
                }
                """);
        assertTrue(result.ok(), () -> "translation refused: " + result.failure());
        assertEquals(List.of(
                new UniformMember("lead", "float", 0, 0, 4),
                new UniformMember("anchors", "dvec3", 2, 32, 64),
                new UniformMember("points", "dvec4", 2, 96, 64),
                new UniformMember("frames", "dmat3", 2, 160, 192)), result.uniforms());
        assertEquals(352, result.uniformBlockSize());
    }

    @Test
    void structArraysAndNestedDoubleArraysAlignToThirtyTwo() {
        Result result = ModGlslTranslator.translateDirect(EMPTY_VERTEX, """
                #version 120
                struct Holder {
                    float lead;
                    dvec3 anchors[2];
                    float tail;
                };
                uniform float pad;
                uniform Holder holders[2];
                void main() {
                    gl_FragColor = vec4(pad + holders[1].tail + float(holders[1].anchors[1].x),
                            holders[0].lead, 0.0, 1.0);
                }
                """);
        assertTrue(result.ok(), () -> "translation refused: " + result.failure());
        Map<String, UniformMember> byName = result.uniforms().stream()
                .collect(Collectors.toMap(UniformMember::name, Function.identity()));
        assertEquals(7, result.uniforms().size());
        assertEquals(new UniformMember("pad", "float", 0, 0, 4), byName.get("pad"));
        assertEquals(new UniformMember("holders[0].lead", "float", 0, 32, 4),
                byName.get("holders[0].lead"));
        assertEquals(new UniformMember("holders[0].anchors", "dvec3", 2, 64, 64),
                byName.get("holders[0].anchors"));
        assertEquals(new UniformMember("holders[0].tail", "float", 0, 128, 4),
                byName.get("holders[0].tail"));
        assertEquals(new UniformMember("holders[1].lead", "float", 0, 160, 4),
                byName.get("holders[1].lead"));
        assertEquals(new UniformMember("holders[1].anchors", "dvec3", 2, 192, 64),
                byName.get("holders[1].anchors"));
        assertEquals(new UniformMember("holders[1].tail", "float", 0, 256, 4),
                byName.get("holders[1].tail"));
        assertEquals(288, result.uniformBlockSize());
    }
}
