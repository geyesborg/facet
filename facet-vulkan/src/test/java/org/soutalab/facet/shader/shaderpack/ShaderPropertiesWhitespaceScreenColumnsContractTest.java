package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.shaderpack.include.IncludeGraph;
import org.soutalab.facet.shader.shaderpack.option.ShaderPackOptions;

import com.google.common.collect.ImmutableList;

/**
 * A whitespace-bearing screen.<name>.columns name
 * (screen.foo\ bar.columns - an escaped space in the
 * properties key) stored a phantom column-count key no menu
 * entry can select, while dotted/slash names already refuse
 * in that affixed handler. Named and any-case prefix/suffix
 * forms are unchanged.
 */
class ShaderPropertiesWhitespaceScreenColumnsContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void whitespaceScreenColumnsNamesRefuseLogAndDrop(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir,
                "screen.foo\\ bar.columns=3\n"
                        + "screen.foo\\tbar.columns=3\n"
                        + "SCREEN.foo\\ bar.COLUMNS=3\n");

        assertEquals(Map.of(), properties.getSubScreenColumnCount(),
                "whitespace sub-screen names land no column-count entry");
        assertEquals(List.of(), properties.getUnknownKeys(), "refused keys are claimed, not unknown");
    }

    @Test
    void namedAndAnyCaseFormsStillLand(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir,
                "screen.sub.columns=3\n"
                        + "SCREEN.Other.COLUMNS=2\n");

        assertEquals(Map.of("sub", 3, "Other", 2), properties.getSubScreenColumnCount(),
                "named and any-case prefix/suffix forms land");
    }
}
