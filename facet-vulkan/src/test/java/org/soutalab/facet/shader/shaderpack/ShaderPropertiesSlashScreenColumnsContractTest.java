package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.shaderpack.include.IncludeGraph;
import org.soutalab.facet.shader.shaderpack.option.ShaderPackOptions;

import com.google.common.collect.ImmutableList;

/**
 * A slash in a screen.<name>.columns name
 * (screen.foo/bar.columns, screen./foo.columns) stored the whole
 * slash-bearing name as a phantom sub-screen column-count key no
 * menu entry can select, while empty and dotted names in the
 * affixed handler already refused. A sub-screen name has no
 * dimension-qualified form, so any slash is malformed. Named,
 * any-case and main screen.columns forms are unchanged.
 */
class ShaderPropertiesSlashScreenColumnsContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void slashScreenColumnsNamesRefuseLogAndDrop(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir,
                "screen.foo/bar.columns=2\n"
                        + "screen./foo.columns=2\n"
                        + "screen.foo/.columns=2\n");

        assertTrue(properties.getSubScreenColumnCount().isEmpty(),
                "slash sub-screen column names store nothing");
        assertEquals(List.of(), properties.getUnknownKeys(), "refused keys are claimed, not unknown");
    }

    @Test
    void namedAnyCaseAndMainFormsStillLand(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir,
                "screen.Sub.columns=2\n"
                        + "SCREEN.Other.COLUMNS=3\n"
                        + "screen.columns=4\n");

        assertEquals(2, properties.getSubScreenColumnCount().size(),
                "named and any-case sub-screen column forms land");
        assertEquals(Optional.of(4), properties.getMainScreenColumnCount(),
                "main screen columns form lands");
    }
}
