package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.shaderpack.ConstDirectiveParser.ConstDirective;

/**
 * A block comment before a const directive on the same line, or a
 * directive after the closing delimiter of a multi-line comment, is
 * live and must be found. Directives declared inside a multi-line
 * block comment - the form packs use so the GLSL compiler never sees
 * them - must keep being honoured, exactly as before, while one on
 * the opening line of the comment stays ignored, also as before.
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
    void directiveDeclaredInsideAMultiLineBlockCommentStaysHonoured() {
        assertEquals(List.of("shadowMapResolution"), keys(
                "/*\nconst int shadowMapResolution = 1024;\n*/\n"));
        assertEquals(List.of("a", "b"), keys(
                "/*\nconst int a = 1;\n*/\nconst int b = 2;\n"));
        assertEquals(List.of("a"), keys("const int a = 1; /* const int b = 2; */\n"));
        assertEquals(List.of("a"), keys("/* unterminated\nconst int a = 1;\n"));
        assertEquals(List.of("shadowDistanceRenderMul", "colortex0MipmapEnabled",
                "centerDepthHalflife"), keys(
                "/*\nconst float shadowDistanceRenderMul = 0.5;\n"
                        + "const bool colortex0MipmapEnabled = true;\n"
                        + "const float centerDepthHalflife = 1.0;\n*/\n"));
        assertEquals(List.of("a", "b"), keys(
                "/*\nconst int a = 1; */ const int b = 2;\n"));
    }

    @Test
    void directiveOnTheOpeningLineStaysIgnored() {
        assertEquals(List.of(), keys("/* const int a = 1;\n*/\n"));
        assertEquals(List.of(), keys("/*const int a = 1;\n*/\n"));
        assertEquals(List.of("c"), keys(
                "/* const int a = 1; const int b = 2;\nmore\n*/\nconst int c = 3;\n"));
        assertEquals(List.of("b"), keys(
                "/* const int a = 1;\nconst int b = 2;\n*/\n"));
        assertEquals(List.of(), keys("/* const int a = 1;\n"));
        assertEquals(List.of(), keys("/*const int a = 1;"));
        assertEquals(List.of("b"), keys(
                "/* const int a = 1;\r\nconst int b = 2;\r\n*/\r\n"));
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
