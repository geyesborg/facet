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
 * The vanilla tag {@code %minecraft:beacon_base_blocks} was missing from
 * the tag table, so a pack naming it hit the unknown-tag path and mapped
 * nothing. Its 1.12.2 members are the four metal storage blocks a beacon
 * pyramid accepts (iron, gold, emerald, diamond); netherite block has no
 * 1.12.2 equivalent. The other storage blocks (lapis, redstone, coal,
 * quartz) are not beacon bases and must stay unmapped.
 */
class BeaconBaseBlocksTagContractTest {

    private static BlockRenderingSettings load(Path tempDir) throws IOException {
        Files.writeString(tempDir.resolve("block.properties"), """
                block.21=%minecraft:beacon_base_blocks
                """, StandardCharsets.UTF_8);
        ShaderPackOptions options = new ShaderPackOptions(
                new IncludeGraph(tempDir, ImmutableList.of()), Map.of());
        IdMap idMap = new IdMap(tempDir, options,
                List.of(new StringPair("MC_VERSION", "11202")));
        return BlockRenderingSettings.fromIdMap(idMap, 1.0f, false, true, true);
    }

    @Test
    void beaconBaseBlocksTagCoversTheFourMetalBlocks(@TempDir Path tempDir)
            throws IOException {
        BlockRenderingSettings settings = load(tempDir);

        assertEquals(21, settings.resolveBlockId(
                new NamespacedId("minecraft", "iron_block"), 0));
        assertEquals(21, settings.resolveBlockId(
                new NamespacedId("minecraft", "gold_block"), 0));
        assertEquals(21, settings.resolveBlockId(
                new NamespacedId("minecraft", "emerald_block"), 0));
        assertEquals(21, settings.resolveBlockId(
                new NamespacedId("minecraft", "diamond_block"), 0));
    }

    @Test
    void nonBeaconStorageBlocksStayUnmapped(@TempDir Path tempDir)
            throws IOException {
        BlockRenderingSettings settings = load(tempDir);

        assertEquals(BlockRenderingSettings.UNMAPPED_ID, settings.resolveBlockId(
                new NamespacedId("minecraft", "lapis_block"), 0));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID, settings.resolveBlockId(
                new NamespacedId("minecraft", "redstone_block"), 0));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID, settings.resolveBlockId(
                new NamespacedId("minecraft", "coal_block"), 0));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID, settings.resolveBlockId(
                new NamespacedId("minecraft", "quartz_block"), 0));
    }
}
