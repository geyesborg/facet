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
 * The vanilla tags {@code %minecraft:wart_blocks} and
 * {@code %minecraft:soul_speed_blocks} were missing from the tag
 * table, so a pack naming either hit the unknown-tag path and
 * mapped nothing. Their only 1.12.2 members are
 * {@code nether_wart_block} and {@code soul_sand} (modern vanilla
 * also carries {@code warped_wart_block} / {@code soul_soil},
 * both 1.16 blocks with no 1.12.2 equivalent). Neighbouring
 * nether blocks are not members and must stay unmapped.
 */
class WartSoulTagsContractTest {

    private static BlockRenderingSettings load(Path tempDir) throws IOException {
        Files.writeString(tempDir.resolve("block.properties"), """
                block.21=%minecraft:wart_blocks
                block.22=%minecraft:soul_speed_blocks
                """, StandardCharsets.UTF_8);
        ShaderPackOptions options = new ShaderPackOptions(
                new IncludeGraph(tempDir, ImmutableList.of()), Map.of());
        IdMap idMap = new IdMap(tempDir, options,
                List.of(new StringPair("MC_VERSION", "11202")));
        return BlockRenderingSettings.fromIdMap(idMap, 1.0f, false, true, true);
    }

    @Test
    void wartAndSoulTagsResolveTheir112Members(@TempDir Path tempDir)
            throws IOException {
        BlockRenderingSettings settings = load(tempDir);

        assertEquals(21, settings.resolveBlockId(
                new NamespacedId("minecraft", "nether_wart_block"), 0));
        assertEquals(22, settings.resolveBlockId(
                new NamespacedId("minecraft", "soul_sand"), 0));
    }

    @Test
    void neighbouringNetherBlocksStayUnmapped(@TempDir Path tempDir)
            throws IOException {
        BlockRenderingSettings settings = load(tempDir);

        assertEquals(BlockRenderingSettings.UNMAPPED_ID, settings.resolveBlockId(
                new NamespacedId("minecraft", "netherrack"), 0));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID, settings.resolveBlockId(
                new NamespacedId("minecraft", "magma_block"), 0));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID, settings.resolveBlockId(
                new NamespacedId("minecraft", "gravel"), 0));
    }
}
