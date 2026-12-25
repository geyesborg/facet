package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

import org.junit.jupiter.api.Test;

// Perf seat 138: asciiSplit scans its tokens in place instead of
// split("\\s+") compiling the regex per multi-token directive.
// These rows pin the split ruling the scan must keep: ASCII
// whitespace runs separate, edge padding strips, an empty value is
// one empty token, and a token carrying Unicode/control padding
// refuses the whole value as an empty array.
class ShaderPropertiesAsciiSplitContractTest {
    @Test
    void canonicalTokensSplitOnAsciiWhitespaceRuns() {
        assertArrayEquals(new String[] {"1.0"},
                ShaderProperties.asciiSplit("1.0"));
        assertArrayEquals(new String[] {"composite", "0.5", "1.0"},
                ShaderProperties.asciiSplit("composite 0.5  1.0"));
        // Every ASCII whitespace character separates, in any run.
        assertArrayEquals(new String[] {"a", "b", "c", "d", "e", "f", "g"},
                ShaderProperties.asciiSplit("a\tb\rc\nd\u000be\ff \t g"));
        // Edge padding strips before the tokens are judged.
        assertArrayEquals(new String[] {"a", "b"},
                ShaderProperties.asciiSplit(" \t a \r\n b \u000b\f "));
    }

    @Test
    void emptyValueIsOneEmptyToken() {
        // "".split("\\s+") is [""], and an all-whitespace value
        // strips to the same empty string.
        assertArrayEquals(new String[] {""},
                ShaderProperties.asciiSplit(""));
        assertArrayEquals(new String[] {""},
                ShaderProperties.asciiSplit(" \t\r\n\u000b\f "));
    }

    @Test
    void unicodeOrControlPaddingRefusesTheWholeValue() {
        // Em space is Unicode whitespace the ASCII strip/split left
        // in the token, at an edge or in the interior alike.
        assertArrayEquals(new String[0],
                ShaderProperties.asciiSplit("\u2003a b"));
        assertArrayEquals(new String[0],
                ShaderProperties.asciiSplit("a b\u2003"));
        assertArrayEquals(new String[0],
                ShaderProperties.asciiSplit("a\u2003b c"));
        // Controls at or below space refuse too, FS included.
        assertArrayEquals(new String[0],
                ShaderProperties.asciiSplit("\u001ca b"));
        assertArrayEquals(new String[0],
                ShaderProperties.asciiSplit("a b\u0001c"));
        // A no-break space is not Character.isWhitespace and DEL is
        // above space, so both stay in their token as before.
        assertArrayEquals(new String[] {"a", "b\u00a0c"},
                ShaderProperties.asciiSplit("a b\u00a0c"));
        assertArrayEquals(new String[] {"a\u007fb"},
                ShaderProperties.asciiSplit("a\u007fb"));
    }
}
