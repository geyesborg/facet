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
 * The vanilla tags {@code %minecraft:soul_fire_base_blocks},
 * {@code %minecraft:wither_summon_base_blocks} and
 * {@code %minecraft:mushroom_grow_block} were missing from the tag
 * table, so a pack naming any of them hit the unknown-tag path and
 * mapped nothing. Modern vanilla carries soul_sand + soul_soil in
 * both soul tags and mycelium + podzol + crimson/warped nylium in
 * mushroom_grow_block; soul_soil and the nylium are 1.16 blocks
 * with no 1.12.2 equivalent, so the rows keep only soul_sand and
 * mycelium/podzol. Podzol is dirt meta 2 in 1.12.2, so the tag
 * must cover that meta only. Neighbouring blocks are not members
 * and must stay unmapped. The two soul tags share their only
 * member, so each is loaded on its own to pin it separately.
 */
class SoulMushroomTagsContractTest {

    private static BlockRenderingSettings load(Path tempDir, String blockProperties)
            throws IOException {
        Files.writeString(tempDir.resolve("block.properties"), blockProperties,
                StandardCharsets.UTF_8);
        ShaderPackOptions options = new ShaderPackOptions(
                new IncludeGraph(tempDir, ImmutableList.of()), Map.of());
        IdMap idMap = new IdMap(tempDir, options,
                List.of(new StringPair("MC_VERSION", "11202")));
        return BlockRenderingSettings.fromIdMap(idMap, 1.0f, false, true, true);
    }

    @Test
    void soulFireBaseBlocksResolvesSoulSand(@TempDir Path tempDir)
            throws IOException {
        BlockRenderingSettings settings = load(tempDir,
                "block.21=%minecraft:soul_fire_base_blocks\n");

        assertEquals(21, settings.resolveBlockId(
                new NamespacedId("minecraft", "soul_sand"), 0));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID, settings.resolveBlockId(
                new NamespacedId("minecraft", "netherrack"), 0));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID, settings.resolveBlockId(
                new NamespacedId("minecraft", "magma_block"), 0));
    }

    @Test
    void witherSummonBaseBlocksResolvesSoulSand(@TempDir Path tempDir)
            throws IOException {
        BlockRenderingSettings settings = load(tempDir,
                "block.22=%minecraft:wither_summon_base_blocks\n");

        assertEquals(22, settings.resolveBlockId(
                new NamespacedId("minecraft", "soul_sand"), 0));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID, settings.resolveBlockId(
                new NamespacedId("minecraft", "netherrack"), 0));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID, settings.resolveBlockId(
                new NamespacedId("minecraft", "gravel"), 0));
    }

    @Test
    void mushroomGrowBlockResolvesMyceliumAndPodzol(@TempDir Path tempDir)
            throws IOException {
        BlockRenderingSettings settings = load(tempDir,
                "block.23=%minecraft:mushroom_grow_block\n");

        assertEquals(23, settings.resolveBlockId(
                new NamespacedId("minecraft", "mycelium"), 0));
        // Podzol flattens to dirt meta 2 only; plain and coarse
        // dirt share the block but are not members.
        assertEquals(23, settings.resolveBlockId(
                new NamespacedId("minecraft", "dirt"), 2));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID, settings.resolveBlockId(
                new NamespacedId("minecraft", "dirt"), 0));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID, settings.resolveBlockId(
                new NamespacedId("minecraft", "dirt"), 1));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID, settings.resolveBlockId(
                new NamespacedId("minecraft", "grass"), 0));
    }
}
