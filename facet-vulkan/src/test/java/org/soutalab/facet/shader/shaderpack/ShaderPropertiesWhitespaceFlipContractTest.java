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
 * A whitespace-bearing flip. pass or buffer name
 * (flip.foo\ bar.colortex0, flip.composite.colortex0\ foo - an
 * escaped space in the properties key) stored a phantom explicit
 * flip no lookup can match, while this handler already refuses
 * dotted buffer and slash-edged pass/buffer names. Plain,
 * dimension-qualified (world0/composite) and any-case prefix
 * forms are unchanged.
 */
class ShaderPropertiesWhitespaceFlipContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void whitespaceFlipNamesRefuseLogAndDrop(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir,
                "flip.foo\\ bar.colortex0=true\n"
                        + "flip.foo\\tbar.colortex0=true\n"
                        + "flip.composite.colortex0\\ foo=true\n"
                        + "flip.composite.colortex0\\tfoo=true\n"
                        + "FLIP.foo\\ bar.colortex0=true\n");

        assertTrue(properties.getExplicitFlips().isEmpty(),
                "whitespace flip name stores nothing");
        assertEquals(List.of(), properties.getUnknownKeys(), "refused keys are claimed, not unknown");
    }

    @Test
    void plainDimensionQualifiedAndAnyCaseFormsStillLand(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir,
                "flip.composite.colortex0=true\n"
                        + "flip.world0/composite1.colortex1=false\n"
                        + "FLIP.composite2.colortex2=true\n");

        assertTrue(properties.getExplicitFlips().containsKey("composite"),
                "plain flip form lands");
        assertTrue(properties.getExplicitFlips().containsKey("world0/composite1"),
                "dimension-qualified flip form lands");
        assertTrue(properties.getExplicitFlips().containsKey("composite2"),
                "any-case prefix flip form lands");
    }
}
