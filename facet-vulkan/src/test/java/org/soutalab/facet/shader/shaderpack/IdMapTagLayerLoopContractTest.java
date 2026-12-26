package org.soutalab.facet.shader.shaderpack;

import com.google.common.collect.ImmutableList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.shaderpack.include.IncludeGraph;
import org.soutalab.facet.shader.shaderpack.materialmap.BlockEntry;
import org.soutalab.facet.shader.shaderpack.materialmap.BlockRenderType;
import org.soutalab.facet.shader.shaderpack.materialmap.NamespacedId;
import org.soutalab.facet.shader.shaderpack.materialmap.TagEntry;
import org.soutalab.facet.shader.shaderpack.materialmap.VanillaBlockTags;
import org.soutalab.facet.shader.shaderpack.option.ShaderPackOptions;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * A %tag layer entry registers each distinct member id once, in
 * first-encounter order. The plain loop that replaced the
 * stream/distinct/toList pipeline in parseRenderTypeMap must keep that
 * order and dedupe (an extra-leaves entry can repeat a vanilla leaf),
 * with the stream pipeline as the oracle.
 */
class IdMapTagLayerLoopContractTest {

    private static IdMap load(Path tempDir) {
        ShaderPackOptions options = new ShaderPackOptions(new IncludeGraph(tempDir, ImmutableList.of()), Map.of());
        return new IdMap(tempDir, options, List.of(new StringPair("MC_VERSION", "11202")));
    }

    private static NamespacedId id(String name) {
        return new NamespacedId("minecraft", name);
    }

    /** The distinct member ids the old stream pipeline produced, in order. */
    private static List<NamespacedId> oracleIds() {
        List<BlockEntry> members = VanillaBlockTags.expand(TagEntry.parse("%minecraft:leaves"), false);
        return members.stream().map(BlockEntry::getId).distinct().toList();
    }

    @Test
    void tagEntryRegistersDistinctMembersInEncounterOrder(@TempDir Path tempDir) throws IOException {
        Files.writeString(tempDir.resolve("block.properties"), """
                layer.translucent=%minecraft:leaves
                """, StandardCharsets.UTF_8);

        Map<NamespacedId, BlockRenderType> layers = load(tempDir).getBlockRenderTypeMap();

        List<NamespacedId> expected = oracleIds();
        assertEquals(expected, new ArrayList<>(layers.keySet()));
        for (NamespacedId leaf : expected) {
            assertEquals(BlockRenderType.TRANSLUCENT, layers.get(leaf), leaf.getName());
        }
    }

    @Test
    void extraLeavesDuplicateIsDedupedAndNewLeafRegisteredOnce(@TempDir Path tempDir) throws IOException {
        Files.writeString(tempDir.resolve("block.properties"), """
                layer.translucent=%minecraft:leaves
                """, StandardCharsets.UTF_8);
        NamespacedId modded = new NamespacedId("examplemod", "pine_leaves");
        IdMap.setExtraLeavesSupplier(() -> List.of(id("oak_leaves"), modded, modded));
        try {
            Map<NamespacedId, BlockRenderType> layers = load(tempDir).getBlockRenderTypeMap();

            List<NamespacedId> expected = oracleIds();
            assertEquals(expected, new ArrayList<>(layers.keySet()));
            assertEquals(BlockRenderType.TRANSLUCENT, layers.get(modded));
            assertEquals(1, layers.keySet().stream().filter(id("oak_leaves")::equals).count());
        } finally {
            IdMap.setExtraLeavesSupplier(null);
        }
    }

    @Test
    void plainDuplicateAfterTagDoesNotGrowTheMap(@TempDir Path tempDir) throws IOException {
        Files.writeString(tempDir.resolve("block.properties"), """
                layer.translucent=%minecraft:leaves minecraft:oak_leaves
                """, StandardCharsets.UTF_8);

        Map<NamespacedId, BlockRenderType> layers = load(tempDir).getBlockRenderTypeMap();

        assertEquals(oracleIds(), new ArrayList<>(layers.keySet()));
        assertEquals(BlockRenderType.TRANSLUCENT, layers.get(id("oak_leaves")));
    }

    @Test
    void unknownTagAndEmptyValueRegisterNothing(@TempDir Path tempDir) throws IOException {
        Files.writeString(tempDir.resolve("block.properties"), """
                layer.translucent=%minecraft:no_such_tag_xyz
                layer.cutout=
                layer.solid=minecraft:stone
                """, StandardCharsets.UTF_8);

        Map<NamespacedId, BlockRenderType> layers = load(tempDir).getBlockRenderTypeMap();

        assertEquals(1, layers.size());
        assertEquals(BlockRenderType.SOLID, layers.get(id("stone")));
        assertFalse(layers.keySet().stream().anyMatch(k -> k.getName().contains("%")));
    }
}
