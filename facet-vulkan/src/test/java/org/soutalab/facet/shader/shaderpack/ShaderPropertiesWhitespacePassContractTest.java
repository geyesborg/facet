package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.shaderpack.include.IncludeGraph;
import org.soutalab.facet.shader.shaderpack.option.ShaderPackOptions;

import com.google.common.collect.ImmutableList;

/**
 * A whitespace-bearing scale. / size.buffer. / alphaTest. /
 * indirect. name (scale.foo\ bar, an escaped space in the
 * properties key) stored a phantom override key no program or
 * buffer lookup can match, while these four handlers already
 * refuse empty, dotted and slash-edged names. Plain,
 * dimension-qualified (world0/composite) and any-case prefix
 * forms are unchanged.
 */
class ShaderPropertiesWhitespacePassContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void whitespacePassNamesRefuseLogAndDrop(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir,
                "scale.foo\\ bar=0.5\n"
                        + "size.buffer.foo\\ bar=1.0 1.0\n"
                        + "alphaTest.foo\\tbar=off\n"
                        + "indirect.foo\\ bar=0 0\n"
                        + "SCALE.foo\\ bar=0.5\n");

        assertTrue(properties.getViewportScaleOverrides().isEmpty(),
                "whitespace scale name stores nothing");
        assertTrue(properties.getTextureScaleOverrides().isEmpty(),
                "whitespace size.buffer name stores nothing");
        assertTrue(properties.getAlphaTestOverrides().isEmpty(),
                "whitespace alphaTest name stores nothing");
        assertTrue(properties.getIndirectPointers().isEmpty(),
                "whitespace indirect name stores nothing");
        assertEquals(List.of(), properties.getUnknownKeys(), "refused keys are claimed, not unknown");
    }

    @Test
    void plainDimensionQualifiedAndAnyCaseFormsStillLand(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir,
                "scale.composite=0.5\n"
                        + "scale.world0/composite=0.25\n"
                        + "size.buffer.colortex0=1.0 1.0\n"
                        + "alphaTest.composite=off\n"
                        + "INDIRECT.composite1=0 0\n");

        assertTrue(properties.getViewportScaleOverrides().containsKey("composite"),
                "plain scale form lands");
        assertTrue(properties.getViewportScaleOverrides().containsKey("world0/composite"),
                "dimension-qualified scale form lands");
        assertTrue(properties.getTextureScaleOverrides().containsKey("colortex0"),
                "plain size.buffer form lands");
        assertTrue(properties.getAlphaTestOverrides().containsKey("composite"),
                "plain alphaTest form lands");
        assertTrue(properties.getIndirectPointers().containsKey("composite1"),
                "any-case prefix indirect form lands");
    }
}
