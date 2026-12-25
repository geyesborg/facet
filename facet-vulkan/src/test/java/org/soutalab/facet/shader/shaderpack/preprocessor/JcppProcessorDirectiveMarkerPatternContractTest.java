package org.soutalab.facet.shader.shaderpack.preprocessor;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.shaderpack.StringPair;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The three directive-marker rewrites in {@link JcppProcessor} used to be
 * inline {@code String.replaceAll} calls, so every GLSL source preprocessed
 * (one per cache-miss shader source in a pack load) recompiled the same
 * three constant patterns. They are {@code static final} patterns now, run
 * through {@code markVersionAndExtensionDirectives} in the same order with
 * the same regex texts and replacements. These pins hold the ruling exactly
 * where the inline calls left it: spaced forms normalise only at line start
 * and then mark, glued forms mark only at a word boundary, longer names and
 * glued numbers stay raw for jcpp to refuse, and repeated calls over the
 * shared patterns answer identically.
 */
class JcppProcessorDirectiveMarkerPatternContractTest {

    private static String mark(String source) {
        return JcppProcessor.markVersionAndExtensionDirectives(source);
    }

    @Test
    void spacedAndGluedDirectivesMarkExactlyAsBefore() {
        assertEquals("#warning IRIS_JCPP_GLSL_VERSION 330\nvoid main() {}\n",
                mark("#version 330\nvoid main() {}\n"));
        assertEquals("  #warning IRIS_JCPP_GLSL_VERSION 330 core\n"
                        + "\t#warning IRIS_JCPP_GLSL_EXTENSION GL_ARB_x : warn\n",
                mark("  #\tversion 330 core\n\t#  extension GL_ARB_x : warn\n"));
        assertEquals("#warning IRIS_JCPP_GLSL_EXTENSION GL_ARB_x : enable\n",
                mark("#extension GL_ARB_x : enable\n"));
        // Comment and end-of-source boundaries mark, as the inline calls ruled.
        assertEquals("#warning IRIS_JCPP_GLSL_VERSION/*c*/ 330\n",
                mark("#version/*c*/ 330\n"));
        assertEquals("#warning IRIS_JCPP_GLSL_VERSION//c\n",
                mark("#version//c\n"));
        assertEquals("#warning IRIS_JCPP_GLSL_VERSION", mark("#version"));
        assertEquals("#warning IRIS_JCPP_GLSL_EXTENSION", mark("# extension"));
    }

    @Test
    void longerNamesAndMidLineSpacedFormsStayRaw() {
        String raw = "#versionX 330\n#version330\n#extensions GL_ARB_x : enable\n"
                + "# versionX 330\nx # version 330\n";
        assertEquals(raw, mark(raw));
    }

    @Test
    void sharedPatternsAnswerIdenticallyOnRepeatedCallsAndStillHoist() {
        String source = "# version 450\n#extension GL_ARB_x : enable\nvoid main() {}\n";
        String marked = "#warning IRIS_JCPP_GLSL_VERSION 450\n"
                + "#warning IRIS_JCPP_GLSL_EXTENSION GL_ARB_x : enable\nvoid main() {}\n";
        assertEquals(marked, mark(source));
        assertEquals(marked, mark(source));

        String result = JcppProcessor.glslPreprocessSource(source, List.<StringPair>of());
        assertTrue(result.contains("#version"), result);
        assertTrue(result.contains("450"), result);
        assertTrue(result.contains("#extension"), result);
        assertTrue(result.indexOf("#version") < result.indexOf("void main()"), result);
    }
}
