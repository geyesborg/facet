package org.soutalab.facet.shader.shaderpack.preprocessor;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * The spaced {@code # version} / {@code # extension} normalisation is a
 * literal {@code indexOf} splice instead of a full-source regex
 * {@code replaceAll} scan. The ruling is exactly the old pattern: a
 * {@code #} at a line start (only spaces/tabs before it on the line),
 * spaces/tabs, then {@code version} or {@code extension}, then a
 * space/tab, a line terminator or the end of the source. Only the
 * spaces/tabs between {@code #} and the name are removed, so a
 * normalised directive is then marked by the glued splice after it;
 * a mid-line directive, a longer name, and a form feed, vertical tab
 * or non-breaking space in any slot stay verbatim so jcpp still
 * refuses them. A source mentioning the words with no qualifying
 * directive is returned as the same instance.
 */
class JcppProcessorSpacedDirectiveSpliceContractTest {

    private static String mark(String source) {
        return JcppProcessor.markVersionAndExtensionDirectives(source);
    }

    @Test
    void spacedDirectivesNormaliseThenMark() {
        assertEquals("#warning IRIS_JCPP_GLSL_VERSION 330\n"
                        + "\t#warning IRIS_JCPP_GLSL_EXTENSION GL_ARB_x : warn\n",
                mark("# version 330\n\t# extension GL_ARB_x : warn\n"));
        // Leading whitespace is kept; only the gap after '#' goes.
        assertEquals("  #warning IRIS_JCPP_GLSL_VERSION 450 core\n",
                mark("  # \t version 450 core\n"));
        // Both orders, repeated.
        assertEquals("#warning IRIS_JCPP_GLSL_EXTENSION A : enable\n"
                        + "#warning IRIS_JCPP_GLSL_VERSION 330\n"
                        + "#warning IRIS_JCPP_GLSL_EXTENSION B : warn\n",
                mark("# extension A : enable\n# version 330\n# extension B : warn\n"));
    }

    @Test
    void everyLineTerminatorStartsALine() {
        for (String terminator : new String[] {"\n", "\r", "\r\n", "\u0085", "\u2028", "\u2029"}) {
            assertEquals("x" + terminator + "#warning IRIS_JCPP_GLSL_VERSION 330\n",
                    mark("x" + terminator + "# version 330\n"));
            assertEquals("#warning IRIS_JCPP_GLSL_VERSION" + terminator,
                    mark("# version" + terminator));
        }
        assertEquals("#warning IRIS_JCPP_GLSL_VERSION", mark("# version"));
        assertEquals("#warning IRIS_JCPP_GLSL_EXTENSION\t", mark("# extension\t"));
    }

    @Test
    void midLineAndLongerNamesStayVerbatim() {
        String source = "x # version 330\n# versionX 330\n# extensionX GL_ARB_x : enable\n"
                + "# version330\n# extensions GL_ARB_x : enable\n";
        assertEquals(source, mark(source));
        // The first directive on a line normalises; a second one after
        // it on the same line is mid-line and stays verbatim.
        assertEquals("#warning IRIS_JCPP_GLSL_VERSION 330 # extension GL_ARB_x : enable\n",
                mark("# version 330 # extension GL_ARB_x : enable\n"));
    }

    @Test
    void otherWhitespaceSpellingsStayVerbatim() {
        String source = "#\fversion 330\n#\u000Bversion 330\n#\u00A0version 330\n"
                + "# version\f330\n# version\u000B330\n# version\u00A0330\n"
                + "\f# version 330\n\u00A0# version 330\n";
        assertEquals(source, mark(source));
    }

    @Test
    void mentionWithoutDirectiveIsSameInstance() {
        String source = "float version;\nfloat extension;\nvoid main() {}\n";
        assertSame(source, mark(source));
    }
}
