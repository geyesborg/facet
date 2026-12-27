package org.soutalab.facet.shader.shaderpack.preprocessor;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The glued {@code #version} / {@code #extension} marker rewrites are
 * literal {@code indexOf} splices instead of full-source regex
 * {@code replaceAll} scans. The ruling is exactly the old patterns: the
 * literal directive name followed by space, tab, CR, LF, form feed or
 * vertical tab, by a comment opener, or by the end of the source
 * (including a lone final line terminator, where the old lookahead's
 * {@code $} matched). Longer names and a non-breaking space after the
 * name stay verbatim so jcpp still refuses them as unknown directives,
 * every qualifying occurrence is rewritten without rescanning the
 * marker, and a spaced directive normalised by the first scan is still
 * marked by the splice after it.
 */
class JcppProcessorGluedDirectiveSpliceContractTest {

    private static String mark(String source) {
        return JcppProcessor.markVersionAndExtensionDirectives(source);
    }

    @Test
    void gluedDirectivesBecomeMarkers() {
        assertEquals("#warning IRIS_JCPP_GLSL_VERSION 450 core\n"
                        + "#warning IRIS_JCPP_GLSL_EXTENSION GL_ARB_x : enable\n"
                        + "void main() {}\n",
                mark("#version 450 core\n#extension GL_ARB_x : enable\nvoid main() {}\n"));
        assertEquals("  #warning IRIS_JCPP_GLSL_VERSION\t330\n",
                mark("  #version\t330\n"));
    }

    @Test
    void spacedDirectivesAreNormalisedThenMarked() {
        assertEquals("#warning IRIS_JCPP_GLSL_VERSION 330\n"
                        + "\t#warning IRIS_JCPP_GLSL_EXTENSION GL_ARB_x : warn\n",
                mark("# version 330\n\t# extension GL_ARB_x : warn\n"));
    }

    @Test
    void everyBoundarySpellingQualifies() {
        for (String follower : new String[] {" ", "\t", "\r", "\n", "\f", "\u000B", "\r\n"}) {
            assertEquals("#warning IRIS_JCPP_GLSL_VERSION" + follower + "330",
                    mark("#version" + follower + "330"));
        }
        assertEquals("#warning IRIS_JCPP_GLSL_VERSION/*c*/ 330", mark("#version/*c*/ 330"));
        assertEquals("#warning IRIS_JCPP_GLSL_EXTENSION//c\n", mark("#extension//c\n"));
        assertEquals("#warning IRIS_JCPP_GLSL_VERSION", mark("#version"));
        assertEquals("#warning IRIS_JCPP_GLSL_VERSION\u2028", mark("#version\u2028"));
        assertEquals("#warning IRIS_JCPP_GLSL_EXTENSION\u0085", mark("#extension\u0085"));
    }

    @Test
    void longerNamesAndOtherFollowersStayVerbatim() {
        String source = "#versionX 330\n#version330\n#extensions GL_ARB_x : enable\n"
                + "#version\u00A0330\n#version/\n#version/x\n#version\u2028x\n";
        assertEquals(source, mark(source));
    }

    @Test
    void everyQualifyingOccurrenceIsRewritten() {
        assertEquals("#warning IRIS_JCPP_GLSL_EXTENSION A : enable\n"
                        + "#warning IRIS_JCPP_GLSL_EXTENSION B : warn\n"
                        + "#extensionX C : enable\n",
                mark("#extension A : enable\n#extension B : warn\n#extensionX C : enable\n"));
        // A non-qualifying occurrence does not hide a later qualifying one.
        assertEquals("#versionX\n#warning IRIS_JCPP_GLSL_VERSION 450\n",
                mark("#versionX\n#version 450\n"));
        // Dollar and backslash text after a directive is copied verbatim.
        assertEquals("#warning IRIS_JCPP_GLSL_VERSION 450 // $1 \\ $& \n",
                mark("#version 450 // $1 \\ $& \n"));
    }
}
