package org.soutalab.facet.shader.shaderpack;

import com.google.common.collect.ImmutableList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.block_rendering.BlockRenderingSettings;
import org.soutalab.facet.shader.shaderpack.include.IncludeGraph;
import org.soutalab.facet.shader.shaderpack.materialmap.NamespacedId;
import org.soutalab.facet.shader.shaderpack.option.ShaderPackOptions;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Duplicate layer.* entries resolve later-wins, as the duplicate warning
 * in the parser states. Two modern names flattening to one legacy block
 * (oak_leaves/spruce_leaves both land on leaves) instead kept whichever
 * the hash map iterated first, so the later declaration could lose.
 */
class LayerDuplicateFlattenedContractTest {

    private static BlockRenderingSettings settings(Path tempDir, Map<String, String> files)
            throws IOException {
        for (var file : files.entrySet()) {
            Files.writeString(tempDir.resolve(file.getKey()), file.getValue(),
                    StandardCharsets.UTF_8);
        }
        IdMap idMap = new IdMap(tempDir,
                new ShaderPackOptions(new IncludeGraph(tempDir, ImmutableList.of()), Map.of()),
                List.of(new StringPair("MC_VERSION", "11202")));
        return BlockRenderingSettings.fromIdMap(idMap, 1.0f, false, true, true);
    }

    private static NamespacedId id(String name) {
        return new NamespacedId("minecraft", name);
    }

    @Test
    void laterLayerWinsForFlattenedNames(@TempDir Path tempDir) throws IOException {
        BlockRenderingSettings settings = settings(tempDir, Map.of("block.properties", """
                layer.solid=minecraft:oak_leaves
                layer.cutout=minecraft:spruce_leaves
                """));

        assertEquals(org.soutalab.facet.core.shader.TerrainPassKind.MAIN_CUTOUT,
                settings.resolvePassOverride(id("leaves")));
    }

    @Test
    void laterLayerWinsInTheOtherOrderToo(@TempDir Path tempDir) throws IOException {
        BlockRenderingSettings settings = settings(tempDir, Map.of("block.properties", """
                layer.cutout=minecraft:spruce_leaves
                layer.solid=minecraft:oak_leaves
                """));

        assertEquals(org.soutalab.facet.core.shader.TerrainPassKind.MAIN_SOLID,
                settings.resolvePassOverride(id("leaves")));
    }

    @Test
    void singleLayerEntryIsUnchanged(@TempDir Path tempDir) throws IOException {
        BlockRenderingSettings settings = settings(tempDir, Map.of("block.properties", """
                layer.translucent=minecraft:ice
                """));

        assertEquals(org.soutalab.facet.core.shader.TerrainPassKind.MAIN_TRANSLUCENT,
                settings.resolvePassOverride(id("ice")));
    }
}
