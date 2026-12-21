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
 * A whitespace-bearing blend. name (blend.foo\ bar, an escaped
 * space in the properties key) stored a phantom override key no
 * program or buffer lookup can match, while this handler already
 * refuses empty and slash-edged names. Plain,
 * dimension-qualified (world0/composite), per-buffer and any-case
 * prefix forms are unchanged.
 */
class ShaderPropertiesWhitespaceBlendContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void whitespaceBlendNamesRefuseLogAndDrop(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir,
                "blend.foo\\ bar=off\n"
                        + "blend.foo\\tbar=off\n"
                        + "blend.foo\\ bar.colortex0=off\n"
                        + "blend.composite.colortex0\\ foo=off\n"
                        + "BLEND.foo\\ bar=off\n");

        assertTrue(properties.getBlendModeOverrides().isEmpty(),
                "whitespace blend name stores nothing");
        assertTrue(properties.getBufferBlendOverrides().isEmpty(),
                "whitespace per-buffer blend name stores nothing");
        assertEquals(List.of(), properties.getUnknownKeys(), "refused keys are claimed, not unknown");
    }

    @Test
    void plainDimensionQualifiedPerBufferAndAnyCaseFormsStillLand(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir,
                "blend.composite=off\n"
                        + "blend.world0/composite1=off\n"
                        + "BLEND.composite2=off\n"
                        + "blend.composite3.colortex0=off\n");

        assertTrue(properties.getBlendModeOverrides().containsKey("composite"),
                "plain blend form lands");
        assertTrue(properties.getBlendModeOverrides().containsKey("world0/composite1"),
                "dimension-qualified blend form lands");
        assertTrue(properties.getBlendModeOverrides().containsKey("composite2"),
                "any-case prefix blend form lands");
        assertTrue(properties.getBufferBlendOverrides().containsKey("composite3"),
                "per-buffer blend form lands");
    }
}
