package org.soutalab.facet.shader.shaderpack.include;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import com.google.common.collect.ImmutableList;

/**
 * A block comment before an {@code #include} is whitespace before the
 * directive, not code: {@code /* note *}{@code / #include "x"} and a
 * multi-line comment closing before the directive on its last line are
 * live includes. FileNode only recognised a directive at the trimmed
 * head of a line (and skipped a line starting inside a block comment
 * whole), so both spellings silently dropped the include and the
 * shader compiled without the file's contents. Code or a line comment
 * before the {@code #} still makes it no directive, and a directive
 * inside the comment stays commented out.
 */
class FileNodeLeadingBlockCommentIncludeContractTest {

    private static FileNode node(String... lines) {
        return new FileNode(AbsolutePackPath.fromAbsolutePath("/shaders/composite.fsh"),
                ImmutableList.copyOf(lines));
    }

    @Test
    void includeAfterSameLineBlockCommentIsExpanded() {
        FileNode node = node(
                "/* note */ #include \"a.glsl\"",
                "/*note*/#include \"b.glsl\"",
                "/* one */ /* two */ # include \"c.glsl\"",
                "/* note */ #include lib.glsl");
        assertEquals(4, node.getIncludes().size());
        assertEquals("/shaders/a.glsl", node.getIncludes().get(0).getPathString());
        assertEquals("/shaders/b.glsl", node.getIncludes().get(1).getPathString());
        assertEquals("/shaders/c.glsl", node.getIncludes().get(2).getPathString());
        assertEquals("/shaders/lib.glsl", node.getIncludes().get(3).getPathString());
        assertEquals(0, node.getMalformedIncludeLines());
    }

    @Test
    void includeAfterMultiLineCommentClosesIsExpanded() {
        FileNode node = node(
                "/*",
                "#include \"old.glsl\"",
                "note */ #include \"a.glsl\"",
                "#include \"b.glsl\"");
        assertEquals(2, node.getIncludes().size());
        assertEquals("/shaders/a.glsl", node.getIncludes().get(2).getPathString());
        assertEquals("/shaders/b.glsl", node.getIncludes().get(3).getPathString());
        assertEquals(0, node.getMalformedIncludeLines());
    }

    @Test
    void includeInsideLeadingBlockCommentStaysCommentedOut() {
        FileNode node = node(
                "/* #include \"old.glsl\" */",
                "/*",
                "#include \"old.glsl\"",
                "*/",
                "#include \"a.glsl\"");
        assertEquals(1, node.getIncludes().size());
        assertEquals("/shaders/a.glsl", node.getIncludes().get(4).getPathString());
        assertEquals(0, node.getMalformedIncludeLines());
    }

    @Test
    void codeOrLineCommentBeforeTheHashIsNoDirective() {
        FileNode node = node(
                "int x; /* note */ #include \"old.glsl\"",
                "/* note */ int x; #include \"old.glsl\"",
                "/* note */ // #include \"old.glsl\"",
                "// /* note */ #include \"old.glsl\"",
                "#include \"a.glsl\"");
        assertEquals(1, node.getIncludes().size());
        assertEquals("/shaders/a.glsl", node.getIncludes().get(4).getPathString());
        assertEquals(0, node.getMalformedIncludeLines());
    }

    @Test
    void unterminatedLeadingBlockCommentCommentsOutUntilItCloses() {
        FileNode node = node(
                "/* note #include \"old.glsl\"",
                "#include \"old.glsl\"",
                "*/ #include \"a.glsl\"");
        assertEquals(1, node.getIncludes().size());
        assertEquals("/shaders/a.glsl", node.getIncludes().get(2).getPathString());
        assertEquals(0, node.getMalformedIncludeLines());
    }

    @Test
    void malformedIncludeAfterBlockCommentIsCounted() {
        FileNode node = node(
                "/* note */ #include",
                "/* #include */");
        assertTrue(node.getIncludes().isEmpty());
        assertEquals(1, node.getMalformedIncludeLines());
    }
}
