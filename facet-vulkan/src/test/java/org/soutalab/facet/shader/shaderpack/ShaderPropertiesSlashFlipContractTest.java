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
 * A slash-edged flip pass (flip./composite.colortex0,
 * flip.composite/.colortex0) or a slash in the flip buffer
 * (flip.composite.colortex0/foo, flip.composite./colortex0)
 * stored a phantom explicit flip no lookup can match, while
 * empty segments and dotted buffer names already refused. A
 * pass may be dimension-qualified (world0/composite, interior
 * slash) and a buffer name has no qualified form. Plain,
 * dimension-qualified and any-case forms are unchanged.
 */
class ShaderPropertiesSlashFlipContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void slashFlipNamesRefuseLogAndDrop(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir,
                "flip./composite.colortex0=true\n"
                        + "flip.composite/.colortex0=true\n"
                        + "flip.composite.colortex0/foo=true\n"
                        + "flip.composite./colortex0=true\n");

        assertTrue(properties.getExplicitFlips().isEmpty(),
                "slash flip pass/buffer names store nothing");
        assertEquals(List.of(), properties.getUnknownKeys(), "refused keys are claimed, not unknown");
    }

    @Test
    void plainDimensionQualifiedAndAnyCaseFormsStillLand(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir,
                "flip.composite.colortex0=true\n"
                        + "flip.world0/composite.colortex1=false\n"
                        + "FLIP.deferred.colortex2=true\n");

        assertEquals(3, properties.getExplicitFlips().size(),
                "plain, dimension-qualified and any-case flip forms land");
        assertTrue(properties.getExplicitFlips().get("world0/composite").getBoolean("colortex1") == false,
                "dimension-qualified flip keeps its value");
    }
}
