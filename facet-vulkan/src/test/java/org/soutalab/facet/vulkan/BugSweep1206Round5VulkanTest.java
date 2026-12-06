package org.soutalab.facet.vulkan;

import com.google.common.collect.ImmutableList;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.shaderpack.include.AbsolutePackPath;
import org.soutalab.facet.shader.shaderpack.include.FileNode;
import org.soutalab.facet.shader.shaderpack.materialmap.PropertiesTokenizer;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BugSweep1206Round5VulkanTest {

    @Test
    void absolutePackPathParentOfRootFileReturnsSlashNotEmptyString() {
        AbsolutePackPath rootFile = AbsolutePackPath.fromAbsolutePath("/final.fsh");
        AbsolutePackPath parent = rootFile.parent().orElseThrow();
        assertEquals("/", parent.getPathString());
        assertEquals(AbsolutePackPath.fromAbsolutePath("/"), parent);
        assertTrue(parent.parent().isEmpty());
        Path root = Path.of("/tmp/pack");
        assertEquals(root, parent.resolved(root));
    }

    @Test
    void fileNodeAcceptsIncludeWithTrailingLineOrBlockComment() {
        FileNode node = new FileNode(
                AbsolutePackPath.fromAbsolutePath("/composite.fsh"),
                ImmutableList.of(
                        "#include \"lib/common.glsl\" // shared helpers",
                        "#include \"lib/lighting.glsl\" /* PBR */"
                ));
        assertEquals(0, node.getMalformedIncludeLines());
        assertEquals(2, node.getIncludes().size());
        assertEquals("/lib/common.glsl", node.getIncludes().get(0).getPathString());
        assertEquals("/lib/lighting.glsl", node.getIncludes().get(1).getPathString());
    }

    @Test
    void propertiesTokenizerHandlesRegexMetacharacterDelimiters() {
        assertEquals(List.of("a", "b", "c"), PropertiesTokenizer.tokenizeValues("a|b|c", '|'));
        assertEquals(List.of("foo", "bar"), PropertiesTokenizer.tokenizeValues("foo.bar", '.'));
        assertEquals(List.of("x", "y"), PropertiesTokenizer.tokenizeValues("x+y", '+'));
    }
}
