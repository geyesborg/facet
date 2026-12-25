package org.soutalab.facet.shader.shaderpack.preprocessor;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * {@link JcppProcessor#markVersionAndExtensionDirectives} ran all three
 * directive-marker regex scans over the whole GLSL source on every
 * preprocess, including the extension scan on the common source with no
 * extension directive at all. Each scan now runs only when the literal its
 * pattern cannot match without is present: the word {@code version} or
 * {@code extension} for the spaced-directive scan, {@code #version} and
 * {@code #extension} for the glued scans. The guards are exact necessary
 * conditions checked in the original order on the updated source, so a
 * spaced directive normalised by the first scan is still marked by the
 * glued scan after it, and present-literal sources are decided by the
 * original patterns exactly as before.
 */
class JcppProcessorAbsentDirectiveScanContractTest {

    private static String mark(String source) {
        return JcppProcessor.markVersionAndExtensionDirectives(source);
    }

    @Test
    void sourceWithNeitherWordIsReturnedUntouched() {
        String source = "void main() { gl_FragColor = vec4(1.0); }\n";
        assertSame(source, mark(source));
        // Capitalised near-misses contain neither required literal.
        String capitalised = "#Version 330\n#Extension GL_ARB_x : enable\n";
        assertSame(capitalised, mark(capitalised));
    }

    @Test
    void versionOnlyAndExtensionOnlySourcesMarkAsBefore() {
        assertEquals("#warning IRIS_JCPP_GLSL_VERSION 330\nvoid main() {}\n",
                mark("#version 330\nvoid main() {}\n"));
        // The spaced form still normalises and then marks: the glued
        // guard sees the updated source, not the original.
        assertEquals("#warning IRIS_JCPP_GLSL_VERSION 450\n",
                mark("#  version 450\n"));
        assertEquals("#warning IRIS_JCPP_GLSL_EXTENSION GL_ARB_x : enable\n",
                mark("#extension GL_ARB_x : enable\n"));
        assertEquals("\t#warning IRIS_JCPP_GLSL_EXTENSION GL_ARB_x : warn\n",
                mark("\t#\t extension GL_ARB_x : warn\n"));
    }

    @Test
    void presentWordWithoutDirectiveAndLongerNamesStayRaw() {
        String words = "float version;\nfloat extension;\n";
        assertEquals(words, mark(words));
        String raw = "#versionX 330\n#version330\n#extensions GL_ARB_x : enable\n"
                + "# versionX 330\nx # version 330\n";
        assertEquals(raw, mark(raw));
    }
}
