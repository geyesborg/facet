package org.soutalab.facet.shader.shaderpack;

import com.google.common.collect.ImmutableList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.shaderpack.include.IncludeGraph;
import org.soutalab.facet.shader.shaderpack.materialmap.BlockRenderType;
import org.soutalab.facet.shader.shaderpack.materialmap.NamespacedId;
import org.soutalab.facet.shader.shaderpack.option.ShaderPackOptions;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * layer.* entries are block-id lists, so state/meta suffixes and %tag
 * entries must register the base block id. Registering the token verbatim
 * stored dead keys (oak_leaves:persistent=false, tallgrass:1,
 * %minecraft:leaves) that no registry name ever matches (#3413).
 */
class IdMapLayerEntryParsingContractTest {

    private static IdMap load(Path tempDir) {
        ShaderPackOptions options = new ShaderPackOptions(new IncludeGraph(tempDir, ImmutableList.of()), Map.of());
        return new IdMap(tempDir, options, List.of(new StringPair("MC_VERSION", "11202")));
    }

    private static NamespacedId id(String name) {
        return new NamespacedId("minecraft", name);
    }

    @Test
    void stateAndMetaSuffixesRegisterTheBaseId(@TempDir Path tempDir) throws IOException {
        Files.writeString(tempDir.resolve("block.properties"), """
                layer.translucent=minecraft:oak_leaves:persistent=false
                layer.cutout=tallgrass:1
                """, StandardCharsets.UTF_8);

        Map<NamespacedId, BlockRenderType> layers = load(tempDir).getBlockRenderTypeMap();

        assertEquals(BlockRenderType.TRANSLUCENT, layers.get(id("oak_leaves")));
        assertEquals(BlockRenderType.CUTOUT, layers.get(id("tallgrass")));
        assertFalse(layers.containsKey(new NamespacedId("minecraft:oak_leaves:persistent=false")));
        assertFalse(layers.containsKey(new NamespacedId("tallgrass:1")));
    }

    @Test
    void tagEntryExpandsToVanillaMembers(@TempDir Path tempDir) throws IOException {
        Files.writeString(tempDir.resolve("block.properties"), """
                layer.translucent=%minecraft:leaves
                """, StandardCharsets.UTF_8);

        Map<NamespacedId, BlockRenderType> layers = load(tempDir).getBlockRenderTypeMap();

        for (String leaf : List.of("oak_leaves", "spruce_leaves", "birch_leaves",
                "jungle_leaves", "acacia_leaves", "dark_oak_leaves")) {
            assertEquals(BlockRenderType.TRANSLUCENT, layers.get(id(leaf)), leaf);
        }
        assertFalse(layers.keySet().stream().anyMatch(k -> k.getName().contains("%")));
    }

    @Test
    void unknownTagAndPlainNeighbours(@TempDir Path tempDir) throws IOException {
        Files.writeString(tempDir.resolve("block.properties"), """
                layer.translucent=%minecraft:no_such_tag_xyz
                layer.solid=minecraft:stone
                layer.cutout=minecraft:stone
                """, StandardCharsets.UTF_8);

        Map<NamespacedId, BlockRenderType> layers = load(tempDir).getBlockRenderTypeMap();

        // The unknown tag registers nothing; the plain entry still works and
        // the duplicate keeps the later-wins rule.
        assertEquals(1, layers.size());
        assertEquals(BlockRenderType.CUTOUT, layers.get(id("stone")));
    }
}
