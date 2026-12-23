package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.shaderpack.ConstDirectiveParser.ConstDirective;

/**
 * Block comments are whitespace in GLSL: a const directive after one is
 * live, and a directive wrapped in a multi-line block comment to disable
 * it is not. Line comments and non-directive content still hide what
 * follows them, exactly as before.
 */
class ConstDirectiveBlockCommentContractTest {

    private static List<String> keys(String source) {
        return ConstDirectiveParser.findDirectives(source).stream().map(ConstDirective::getKey).toList();
    }

    @Test
    void directiveAfterABlockCommentIsFound() {
        assertEquals(List.of("shadowMapResolution"), keys(
                "/* note */ const int shadowMapResolution = 1024;\n"));
        assertEquals(List.of("a"), keys("/*note*/const int a = 1;\n"));
        assertEquals(List.of("a"), keys("/* note\n*/ const int a = 1;\n"));
        assertEquals(List.of("a", "b"), keys(
                "const int a = 1; /* note */ const int b = 2;\n"));
        assertEquals(List.of("b"), keys("/* const int a = 1; */ const int b = 2;\n"));
    }

    @Test
    void directiveWrappedInABlockCommentStaysHidden() {
        assertEquals(List.of("b"), keys(
                "/*\nconst int a = 1;\n*/\nconst int b = 2;\n"));
        assertEquals(List.of("a"), keys("const int a = 1; /* const int b = 2; */\n"));
        assertEquals(List.of(), keys("/* unterminated\nconst int a = 1;\n"));
    }

    @Test
    void lineCommentsAndOtherContentStillHideWhatFollows() {
        assertEquals(List.of(), keys("// const int a = 1;\n"));
        assertEquals(List.of("a"), keys("// /*\nconst int a = 1;\n"));
        assertEquals(List.of("a"), keys("/* // */ const int a = 1;\n"));
        assertEquals(List.of(), keys("float x = 1.0; const int a = 1;\n"));
        assertEquals(List.of("a"), keys("/* DRAWBUFFERS:012 */\nconst int a = 1;\n"));
    }

    @Test
    void commentInsideAValueIsWhitespace() {
        List<ConstDirective> directives = ConstDirectiveParser.findDirectives(
                "const int shadowMapResolution = /* texels */ 1024;\n");
        assertEquals(1, directives.size());
        assertEquals("1024", directives.get(0).getValue());
    }
}
