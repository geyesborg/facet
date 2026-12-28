package org.soutalab.facet.shader.transform;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Contract for the in-place extension scan in {@link ShaderTransformer}:
 * removing the first {@code #version} directive from the formatted
 * pre-tree and trimming the remainder must keep the old regex
 * {@code replaceFirst} plus {@link String#trim()} rulings exactly -
 * regex whitespace and ASCII digits/word characters only, an
 * unconsumed profile group, first match only, and Unicode space pads
 * surviving the trim.
 */
class ShaderTransformerExtensionsScanContractTest {

    @Test
    void versionAndProfileRemoved() {
        assertEquals("#extension GL_ARB_x : enable",
                ShaderTransformer.extensionsWithoutVersion(
                        "#version 450 core\n#extension GL_ARB_x : enable\n"));
        assertEquals("#extension GL_ARB_x : enable",
                ShaderTransformer.extensionsWithoutVersion(
                        "#version 130\n#extension GL_ARB_x : enable"));
        assertEquals("", ShaderTransformer.extensionsWithoutVersion("#version 450 core\n"));
        assertEquals("", ShaderTransformer.extensionsWithoutVersion("#version 450"));
        assertEquals("", ShaderTransformer.extensionsWithoutVersion(""));
        assertEquals("#extension GL_ARB_x : enable",
                ShaderTransformer.extensionsWithoutVersion(
                        "#version\t450\ncore\n#extension GL_ARB_x : enable"));
    }

    @Test
    void profileGroupRulingsUnchanged() {
        // Whitespace with no word after it is not part of the match;
        // the trim then removes it either way.
        assertEquals("#extension GL_ARB_x : enable",
                ShaderTransformer.extensionsWithoutVersion(
                        "#version 450 \n#extension GL_ARB_x : enable"));
        // The profile word is consumed whole, digits and underscore too.
        assertEquals("rest",
                ShaderTransformer.extensionsWithoutVersion("#version 450 core2_x rest"));
        // A non-ASCII space cannot open the profile group, so the
        // profile spelling survives as extension text.
        assertEquals("\u00A0core",
                ShaderTransformer.extensionsWithoutVersion("#version 450\u00A0core"));
    }

    @Test
    void nonMatchingVersionSpellingsSurvive() {
        assertEquals("#version", ShaderTransformer.extensionsWithoutVersion("#version"));
        assertEquals("#version abc", ShaderTransformer.extensionsWithoutVersion("#version abc"));
        // Non-ASCII space/digits never matched the regex.
        assertEquals("#version\u00A0450 core",
                ShaderTransformer.extensionsWithoutVersion("#version\u00A0450 core"));
        assertEquals("#version \uFF14\uFF15\uFF10 core",
                ShaderTransformer.extensionsWithoutVersion("#version \uFF14\uFF15\uFF10 core"));
        // A failed first spelling does not hide a later real directive.
        assertEquals("#version abc\n\n#extension GL_ARB_x : enable",
                ShaderTransformer.extensionsWithoutVersion(
                        "#version abc\n#version 450 core\n#extension GL_ARB_x : enable"));
    }

    @Test
    void firstMatchOnlyAndTrimRuling() {
        assertEquals("#version 330 core",
                ShaderTransformer.extensionsWithoutVersion(
                        "#version 450 core\n#version 330 core\n"));
        // The profile word is greedy: "coreafter" is one word.
        assertEquals("before",
                ShaderTransformer.extensionsWithoutVersion("before#version 450 coreafter"));
        assertEquals("before\n#after",
                ShaderTransformer.extensionsWithoutVersion("before#version 450\n#after"));
        assertEquals("before  after",
                ShaderTransformer.extensionsWithoutVersion("  before #version 450 core after  "));
        // Trim removes characters <= ' ' only: a Unicode space pad stays.
        assertEquals("\u2003\n#extension GL_ARB_x : enable\u2003",
                ShaderTransformer.extensionsWithoutVersion(
                        "\u2003#version 450 core\n#extension GL_ARB_x : enable\u2003"));
        assertEquals("#extension GL_ARB_x : enable",
                ShaderTransformer.extensionsWithoutVersion(
                        "\u0000\u001F #extension GL_ARB_x : enable \u0000"));
    }
}
