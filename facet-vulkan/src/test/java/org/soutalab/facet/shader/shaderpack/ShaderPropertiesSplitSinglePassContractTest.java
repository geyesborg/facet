package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

import org.junit.jupiter.api.Test;

// Second-round perf seat 411: the ShaderProperties split helpers
// collect tokens in one presize-grow pass instead of counting,
// then rescanning to cut (asciiSplit also judged padding in a
// third scan). These rows pin every ruling the one-pass shape
// must keep, including growth past the presize estimate.
class ShaderPropertiesSplitSinglePassContractTest {
    @Test
    void asciiSplitKeepsTokensAndPaddingRefusal() {
        assertArrayEquals(new String[] {"1.0"},
                ShaderProperties.asciiSplit("1.0"));
        assertArrayEquals(new String[] {"a", "b", "c", "d", "e", "f", "g", "h"},
                ShaderProperties.asciiSplit("a b\tc\nd\re\rf\u000bg  h"));
        assertArrayEquals(new String[] {""},
                ShaderProperties.asciiSplit(" \t "));
        // U+1680 is the first Unicode whitespace above space; it
        // refuses, while NBSP (not Character.isWhitespace) stays.
        assertArrayEquals(new String[0],
                ShaderProperties.asciiSplit("a\u1680b c"));
        assertArrayEquals(new String[] {"a\u00a0b", "c"},
                ShaderProperties.asciiSplit("a\u00a0b c"));
        assertArrayEquals(new String[0],
                ShaderProperties.asciiSplit("ok bad\u0001token"));
    }

    @Test
    void splitWhitespaceKeepsLeadingEmptyAndDropsTrailing() {
        assertArrayEquals(new String[] {""},
                ShaderProperties.splitWhitespace(""));
        assertArrayEquals(new String[] {"clear"},
                ShaderProperties.splitWhitespace("clear"));
        assertArrayEquals(new String[] {"", "clear", "weatherParticles"},
                ShaderProperties.splitWhitespace(" clear  weatherParticles "));
        assertArrayEquals(new String[0],
                ShaderProperties.splitWhitespace(" \t\r\n"));
        assertArrayEquals(new String[] {"a", "b", "c", "d", "e", "f"},
                ShaderProperties.splitWhitespace("a b c d e f"));
    }

    @Test
    void splitDotKeepTrailingKeepsEveryEmptySegment() {
        assertArrayEquals(new String[] {"variable"},
                ShaderProperties.splitDotKeepTrailing("variable"));
        assertArrayEquals(new String[] {"variable", "float", "foo", ""},
                ShaderProperties.splitDotKeepTrailing("variable.float.foo."));
        assertArrayEquals(new String[] {"", "", ""},
                ShaderProperties.splitDotKeepTrailing(".."));
        assertArrayEquals(new String[] {"a", "b", "c", "d", "e", "f", "g"},
                ShaderProperties.splitDotKeepTrailing("a.b.c.d.e.f.g"));
    }
}
