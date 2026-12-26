package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.shaderpack.ConstDirectiveParser.ConstDirective;

/**
 * {@code maskBlockComments} copies the shader source only when a
 * character is actually blanked. A source whose only {@code /*}
 * sits in a line comment, or opens an unterminated comment, masks
 * nothing and must read exactly as before; a comment that does
 * mask, including one after a no-mask comment, must still mask.
 */
class ConstDirectiveMaskLazyCopyContractTest {

    private static List<String> keys(String source) {
        return ConstDirectiveParser.findDirectives(source).stream().map(ConstDirective::getKey).toList();
    }

    @Test
    void noMaskSourcesReadAsBefore() {
        // The only "/*" is inside a line comment: it opens nothing.
        assertEquals(List.of("a"), keys("// /* note\nconst int a = 1;\n"));
        assertEquals(List.of("a", "b"), keys(
                "const int a = 1; // /*\nconst int b = 2;\n"));
        // Unterminated comment: the directive inside it stays honoured,
        // the one on its opening line stays ignored.
        assertEquals(List.of("a"), keys("/* unterminated\nconst int a = 1;\n"));
        assertEquals(List.of(), keys("/* const int a = 1;"));
        assertEquals(List.of(), keys("/* const int a = 1;\n"));
        // No comment at all.
        assertEquals(List.of("a"), keys("const int a = 1;\n"));
    }

    @Test
    void maskingStillAppliesAfterANoMaskComment() {
        assertEquals(List.of("a"), keys("// /*\n/* note */ const int a = 1;\n"));
        assertEquals(List.of("b"), keys("// /*\n/* note\n*/ const int b = 2;\n"));
        assertEquals(List.of("b"), keys(
                "// /*\n/* const int a = 1; */ const int b = 2;\n"));
        assertEquals(List.of("a", "b"), keys(
                "/*\nconst int a = 1;\n*/\nconst int b = 2;\n"));
    }

    @Test
    void directiveFieldsSurviveBothPaths() {
        List<ConstDirective> noMask = ConstDirectiveParser.findDirectives(
                "// /*\nconst int shadowMapResolution = 1024;\n");
        assertEquals(1, noMask.size());
        assertEquals(ConstDirectiveParser.Type.INT, noMask.get(0).getType());
        assertEquals("shadowMapResolution", noMask.get(0).getKey());
        assertEquals("1024", noMask.get(0).getValue());

        List<ConstDirective> masked = ConstDirectiveParser.findDirectives(
                "/* note */ const float centerDepthHalflife = 1.0;\n");
        assertEquals(1, masked.size());
        assertEquals(ConstDirectiveParser.Type.FLOAT, masked.get(0).getType());
        assertEquals("centerDepthHalflife", masked.get(0).getKey());
        assertEquals("1.0", masked.get(0).getValue());
    }
}
