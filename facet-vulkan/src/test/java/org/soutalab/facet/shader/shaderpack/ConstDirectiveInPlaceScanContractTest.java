package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.shaderpack.ConstDirectiveParser.ConstDirective;
import org.soutalab.facet.shader.shaderpack.ConstDirectiveParser.Type;

/**
 * Const directives are scanned by bounds where the line sits in the
 * shader source, instead of copying the line, a rest substring per
 * statement, and a trim/substring per keyword, type, key and value.
 * Every ruling is the old one: several directives per line in order,
 * non-directive content hides what follows, ASCII whitespace only
 * separates, and only an ASCII word mints a key.
 */
class ConstDirectiveInPlaceScanContractTest {

    private static List<String> describe(String source) {
        return ConstDirectiveParser.findDirectives(source).stream()
                .map(d -> d.getType() + " " + d.getKey() + "=" + d.getValue()).toList();
    }

    @Test
    void directivesAreFoundInPlaceInOrder() {
        assertEquals(List.of("INT a=1", "FLOAT b=2.0", "BOOL c=true", "VEC4 d=vec4(1.0)"), describe(
                "  const int a = 1;const float b = 2.0;\tconst bool c = true; // tail\n"
                        + "const vec4 d = vec4(1.0);\n"));
        assertEquals(List.of("INT a=1", "INT b=2"), describe(
                "const int a = 1;; const int b = 2;\n"));
        assertEquals(List.of("VEC2 workGroupsRender=vec2(0.5)"), describe(
                "const vec2 workGroupsRender = vec2(0.5);\n"));
        assertEquals(List.of("IVEC3 workGroups=ivec3(8, 8, 12)"), describe(
                "const ivec3 workGroups = ivec3(8, 8, 12);\n"));
    }

    @Test
    void nonDirectiveContentStillHidesWhatFollows() {
        assertEquals(List.of(), describe("// const int a = 1;\n"));
        assertEquals(List.of("INT a=1"), describe("const int a = 1; // const int b = 2;\n"));
        assertEquals(List.of(), describe("float x = 1.0; const int a = 1;\n"));
        assertEquals(List.of("INT b=2"), describe(
                "const vec3 sunColor = vec3(1.0); const int b = 2;\n"));
        assertEquals(List.of(), describe("const int a = 1\n"));
        assertEquals(List.of(), describe("const\n"));
        assertEquals(List.of(), describe("constx int a = 1;\n"));
    }

    @Test
    void singleLineFormKeepsItsRulings() {
        ConstDirective directive = ConstDirectiveParser
                .findDirectiveInLine("  const int shadowMapResolution = 1024; trailing").orElseThrow();
        assertEquals(Type.INT, directive.getType());
        assertEquals("shadowMapResolution", directive.getKey());
        assertEquals("1024", directive.getValue());
        assertTrue(ConstDirectiveParser.findDirectiveInLine("const int a = 1").isEmpty());
        assertTrue(ConstDirectiveParser.findDirectiveInLine("const int = 1;").isEmpty());
        assertTrue(ConstDirectiveParser.findDirectiveInLine("const int a b = 1;").isEmpty());
        assertTrue(ConstDirectiveParser.findDirectiveInLine("constint a = 1;").isEmpty());
        assertTrue(ConstDirectiveParser.findDirectiveInLine("const inta = 1;").isEmpty());
        assertTrue(ConstDirectiveParser.findDirectiveInLine("").isEmpty());
    }

    @Test
    void unicodeSeparatorsAndKeysStillRefuse() {
        assertEquals(List.of(), describe("const\u2003int a = 1;\n"));
        assertEquals(List.of(), describe("const int\u2003a = 1;\n"));
        assertEquals(List.of(), describe("const int \u00e4 = 1;\n"));
        assertEquals(List.of(), describe("const int a = \u20031;\n"));
        assertEquals(List.of(), describe("const int a = 1\u2003;\n"));
    }
}
