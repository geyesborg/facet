package org.soutalab.facet.shader.shaderpack.include;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import com.google.common.collect.ImmutableList;

/**
 * An {@code #include} at the head of a line inside a multi-line block
 * comment is commented out, not an include. FileNode recognised it
 * anyway, so disabling an include by wrapping it in {@code /* ... *}{@code /}
 * still expanded the file - or failed the pack load when the disabled
 * file no longer ships. The block-comment state is tracked across
 * lines; a {@code /*} inside a line comment or a quoted include path
 * opens no comment, and a {@code //} inside a block comment closes
 * none.
 */
class FileNodeBlockCommentIncludeContractTest {

    private static FileNode node(String... lines) {
        return new FileNode(AbsolutePackPath.fromAbsolutePath("/shaders/composite.fsh"),
                ImmutableList.copyOf(lines));
    }

    @Test
    void includeInsideBlockCommentIsNotExpanded() {
        FileNode node = node(
                "/*",
                "#include \"old.glsl\"",
                "*/",
                "#include \"a.glsl\"");
        assertEquals(1, node.getIncludes().size());
        assertEquals("/shaders/a.glsl", node.getIncludes().get(3).getPathString());
        assertEquals(0, node.getMalformedIncludeLines());
    }

    @Test
    void blockCommentOpenedAfterCodeStillCommentsOut() {
        FileNode node = node(
                "void f() { /*",
                "#include \"old.glsl\"",
                "*/ }",
                "#include \"a.glsl\"");
        assertEquals(1, node.getIncludes().size());
        assertEquals("/shaders/a.glsl", node.getIncludes().get(3).getPathString());
    }

    @Test
    void trailingBlockCommentAfterIncludeCommentsOutNextLines() {
        FileNode node = node(
                "#include \"a.glsl\" /* note",
                "#include \"old.glsl\"",
                "*/",
                "#include \"b.glsl\"");
        assertEquals(2, node.getIncludes().size());
        assertEquals("/shaders/a.glsl", node.getIncludes().get(0).getPathString());
        assertEquals("/shaders/b.glsl", node.getIncludes().get(3).getPathString());
    }

    @Test
    void blockOpenerInsideLineCommentOpensNothing() {
        FileNode node = node(
                "// /*",
                "#include \"a.glsl\"",
                "#include \"b.glsl\" // /*",
                "#include \"c.glsl\"");
        assertEquals(3, node.getIncludes().size());
        assertEquals(0, node.getMalformedIncludeLines());
    }

    @Test
    void lineCommentInsideBlockCommentClosesNothing() {
        FileNode node = node(
                "/* //",
                "#include \"old.glsl\"",
                "*/",
                "#include \"a.glsl\"");
        assertEquals(1, node.getIncludes().size());
        assertEquals("/shaders/a.glsl", node.getIncludes().get(3).getPathString());
    }

    @Test
    void blockOpenerInsideQuotedPathOpensNothing() {
        FileNode node = node(
                "#include \"lib/*x.glsl\"",
                "#include \"b.glsl\"");
        assertEquals(2, node.getIncludes().size());
        assertEquals("/shaders/lib/*x.glsl", node.getIncludes().get(0).getPathString());
        assertEquals("/shaders/b.glsl", node.getIncludes().get(1).getPathString());
    }

    @Test
    void malformedIncludeInsideBlockCommentIsNotCounted() {
        FileNode node = node(
                "/*",
                "#include",
                "*/");
        assertTrue(node.getIncludes().isEmpty());
        assertEquals(0, node.getMalformedIncludeLines());
    }

    @Test
    void unterminatedBlockCommentCommentsOutTheRest() {
        FileNode node = node(
                "#include \"a.glsl\"",
                "/* unterminated",
                "#include \"old.glsl\"");
        assertEquals(1, node.getIncludes().size());
        assertEquals("/shaders/a.glsl", node.getIncludes().get(0).getPathString());
    }
}
