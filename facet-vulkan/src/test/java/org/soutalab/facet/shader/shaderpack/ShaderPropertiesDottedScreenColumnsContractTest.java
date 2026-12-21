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
 * A dotted name in screen.&lt;name&gt;.columns
 * (screen.foo.bar.columns) stored the whole dotted name as a
 * phantom sub-screen column-count key no menu entry can select,
 * while the empty name (screen..columns) in the same affixed
 * handler already refused. The affixed handler claims the key
 * before the screen. list handler can judge it. Named and
 * any-case forms are unchanged.
 */
class ShaderPropertiesDottedScreenColumnsContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void dottedScreenColumnsNameRefusesLogAndDrop(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir,
                "screen.foo.bar.columns=3\n"
                        + "SCREEN.foo.bar.COLUMNS=2\n");

        assertTrue(properties.getSubScreenColumnCount().isEmpty(),
                "dotted screen columns names store nothing");
        assertEquals(List.of(), properties.getUnknownKeys(), "refused keys are claimed, not unknown");
    }

    @Test
    void namedAndAnyCaseColumnsFormsStillLand(@TempDir Path tempDir) {
        ShaderProperties properties = properties(tempDir,
                "screen.Sub.columns=3\n"
                        + "SCREEN.Other.COLUMNS=2\n"
                        + "screen.columns=4\n");

        assertEquals(3, properties.getSubScreenColumnCount().get("Sub"),
                "named screen columns form lands");
        assertEquals(2, properties.getSubScreenColumnCount().get("Other"),
                "any-case screen columns form lands");
        assertEquals(4, properties.getMainScreenColumnCount().orElseThrow(),
                "main screen columns form is untouched");
    }
}
