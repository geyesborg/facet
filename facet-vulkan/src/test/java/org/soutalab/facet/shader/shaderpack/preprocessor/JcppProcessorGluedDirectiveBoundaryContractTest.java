package org.soutalab.facet.shader.shaderpack.preprocessor;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.shaderpack.StringPair;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The glued {@code #version} / {@code #extension} marker rewrite needs
 * the same word boundary the spaced normalisation already has. A plain
 * prefix replace turned a longer unknown directive into the marker
 * warning, so {@code #versionX 330} hoisted as {@code #version X 330}
 * and {@code #version330} silently repaired to {@code #version 330},
 * while the spaced {@code # versionX} stayed refused. Only a directive
 * name followed by whitespace, a comment, a line end or the end of the
 * source is rewritten now; a longer name reaches jcpp raw and is
 * refused as an unknown directive, like the spaced form.
 */
class JcppProcessorGluedDirectiveBoundaryContractTest {

    private static String preprocess(String source) {
        return JcppProcessor.glslPreprocessSource(source, List.<StringPair>of());
    }

    @Test
    void longerGluedDirectiveNameStaysRefused() {
        assertThrows(RuntimeException.class, () -> preprocess("""
                #versionX 330
                void main() {}
                """));
        assertThrows(RuntimeException.class, () -> preprocess("""
                #extensionX GL_ARB_x : enable
                void main() {}
                """));
        assertThrows(RuntimeException.class, () -> preprocess("""
                #extensions GL_ARB_x : enable
                void main() {}
                """));
    }

    @Test
    void gluedVersionNumberIsNotSilentlyRepaired() {
        assertThrows(RuntimeException.class, () -> preprocess("""
                #version330
                void main() {}
                """));
    }

    @Test
    void gluedFormsStillHoist() {
        String result = preprocess("""
                #version 450
                #extension GL_ARB_separate_shader_objects : enable
                void main() {}
                """);
        assertTrue(result.contains("#version"), result);
        assertTrue(result.contains("450"), result);
        assertTrue(result.contains("#extension"), result);
        assertTrue(result.contains("GL_ARB_separate_shader_objects : enable"), result);
        assertTrue(result.indexOf("#version") < result.indexOf("void main()"), result);
    }

    @Test
    void tabAndLeadingWhitespaceGluedFormsStillHoist() {
        String result = preprocess("  #version\t330 core\n\t#extension\tGL_ARB_x : warn\nvoid main() {}\n");
        assertTrue(result.contains("#version"), result);
        assertTrue(result.contains("330 core"), result);
        assertTrue(result.contains("#extension"), result);
        assertTrue(result.contains("GL_ARB_x : warn"), result);
    }
}
