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
 * {@code voxelizeLightBlocks} parses and is carried on PackDirectives, but
 * nothing consumes it: an explicit {@code =true} read as applied while doing
 * nothing. Like the neighbouring inert toggles it now warns by declaration;
 * {@code =false} matches the fixed state and stays silent.
 */
class ShaderPropertiesVoxelizeInertContractTest {

    private static ShaderProperties properties(Path tempDir, String contents) {
        IncludeGraph graph = new IncludeGraph(tempDir, ImmutableList.of());
        return new ShaderProperties(contents, new ShaderPackOptions(graph, Map.of()), List.of(), () -> true);
    }

    @Test
    void explicitTrueWarnsAsInert(@TempDir Path tempDir) {
        assertEquals(List.of("voxelizeLightBlocks=true"),
                properties(tempDir, "voxelizeLightBlocks=true\n").getInertDirectives());
    }

    @Test
    void falseAndUndeclaredStaySilent(@TempDir Path tempDir) {
        assertTrue(properties(tempDir, "voxelizeLightBlocks=false\n").getInertDirectives().isEmpty());
        assertTrue(properties(tempDir, "").getInertDirectives().isEmpty());
    }
}
