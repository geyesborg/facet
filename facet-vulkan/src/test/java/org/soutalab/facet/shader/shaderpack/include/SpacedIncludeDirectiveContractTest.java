package org.soutalab.facet.shader.shaderpack.include;

import com.google.common.collect.ImmutableList;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Whitespace between '#' and the directive name is legal preprocessor
 * spelling. Include discovery only recognised the glued "#include",
 * so "# include \"/lib/common.glsl\"" was neither expanded nor
 * counted malformed: the line reached the compiler as a stray
 * directive and everything the included file declares was missing.
 * These pins run the spaced forms through FileNode; lookalikes and
 * commented-out forms stay non-includes, and spaced malformed forms
 * are counted like the glued ones.
 */
class SpacedIncludeDirectiveContractTest {

    private static FileNode node(String... lines) {
        return new FileNode(AbsolutePackPath.fromAbsolutePath("/shaders/composite.fsh"),
                ImmutableList.copyOf(lines));
    }

    @Test
    void spacedQuotedAndBareIncludesResolve() {
        FileNode node = node(
                "# include \"/lib/a.glsl\"",
                "#  include \"b.glsl\"",
                "#\tinclude /lib/c.glsl",
                "#include \"/lib/d.glsl\"");
        assertEquals(4, node.getIncludes().size());
        assertEquals("/lib/a.glsl", node.getIncludes().get(0).getPathString());
        assertEquals("/shaders/b.glsl", node.getIncludes().get(1).getPathString());
        assertEquals("/lib/c.glsl", node.getIncludes().get(2).getPathString());
        assertEquals("/lib/d.glsl", node.getIncludes().get(3).getPathString());
        assertEquals(0, node.getMalformedIncludeLines());
    }

    @Test
    void lookalikesAndCommentedFormsStayNonIncludes() {
        FileNode node = node(
                "#included \"/lib/a.glsl\"",
                "# included \"/lib/b.glsl\"",
                "//# include \"/lib/c.glsl\"",
                "#version 330");
        assertTrue(node.getIncludes().isEmpty());
        assertEquals(0, node.getMalformedIncludeLines());
    }

    @Test
    void spacedMalformedFormsAreCounted() {
        FileNode node = node(
                "# include",
                "# include \"\"",
                "# include \"/lib/a.glsl",
                "# include \"/lib/b.glsl\" // trailing comment is fine");
        assertEquals(1, node.getIncludes().size());
        assertEquals("/lib/b.glsl", node.getIncludes().get(3).getPathString());
        assertEquals(3, node.getMalformedIncludeLines());
        assertFalse(node.getIncludes().containsKey(0));
    }
}
