package org.soutalab.facet.shader.shaderpack.preprocessor;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.shaderpack.StringPair;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Whitespace between {@code #} and the directive name is legal GLSL
 * preprocessor spelling ({@code # version 330}), and jcpp accepts it
 * for the directives it knows ({@code # ifdef} / {@code # else} /
 * {@code # endif}). {@code #version} and {@code #extension} are the
 * two directives Facet rewrites to {@code #warning} markers before
 * jcpp runs, and that rewrite only matched the glued spelling, so a
 * spaced {@code # version} reached jcpp raw, counted as an unknown
 * directive, and failed the whole source. These pins resolve the
 * spaced forms through the real preprocessor, including the hoist
 * to the top of the output; a longer unknown name that merely starts
 * with the directive ({@code # versionX}) stays refused.
 */
class JcppProcessorSpacedDirectiveContractTest {

    private static String preprocess(String source) {
        return JcppProcessor.glslPreprocessSource(source, List.<StringPair>of());
    }

    @Test
    void spacedVersionHoistsLikeTheGluedForm() {
        String result = preprocess("""
                # version 330
                void main() {}
                """);
        assertTrue(result.contains("#version"), result);
        assertTrue(result.contains("330"), result);
        assertTrue(result.contains("void main()"), result);
        assertTrue(result.indexOf("#version") < result.indexOf("void main()"), result);
    }

    @Test
    void spacedExtensionHoistsLikeTheGluedForm() {
        String result = preprocess("""
                #version 330
                # extension GL_ARB_separate_shader_objects : enable
                void main() {}
                """);
        assertTrue(result.contains("#extension"), result);
        assertTrue(result.contains("GL_ARB_separate_shader_objects : enable"), result);
        assertTrue(result.indexOf("#extension") < result.indexOf("void main()"), result);
    }

    @Test
    void tabAndRepeatedSpacesAndLeadingWhitespaceAreAccepted() {
        String result = preprocess("  #\tversion 330 core\n\t#  extension GL_ARB_x : warn\nvoid main() {}\n");
        assertTrue(result.contains("#version"), result);
        assertTrue(result.contains("330 core"), result);
        assertTrue(result.contains("#extension"), result);
        assertTrue(result.contains("GL_ARB_x : warn"), result);
    }

    @Test
    void spacedVersionInInactiveBranchIsNotHoisted() {
        String result = preprocess("""
                #if 0
                # version 120
                #endif
                #version 330
                void main() {}
                """);
        assertTrue(result.contains("330"), result);
        assertFalse(result.contains("120"), result);
    }

    @Test
    void gluedFormsStillWork() {
        String result = preprocess("""
                #version 450
                #extension GL_ARB_separate_shader_objects : enable
                void main() {}
                """);
        assertTrue(result.contains("#version"), result);
        assertTrue(result.contains("#extension"), result);
    }

    @Test
    void longerUnknownDirectiveNameStaysRefused() {
        assertThrows(RuntimeException.class, () -> preprocess("""
                # versionX 330
                void main() {}
                """));
        assertThrows(RuntimeException.class, () -> preprocess("""
                # extensionX GL_ARB_x : enable
                void main() {}
                """));
    }
}
