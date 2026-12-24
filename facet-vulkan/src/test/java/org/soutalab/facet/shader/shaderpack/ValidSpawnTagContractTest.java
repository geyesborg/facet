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
 * The vanilla tag {@code %minecraft:valid_spawn} was missing from the
 * tag table, so a pack naming it hit the unknown-tag path and mapped
 * nothing, even though the neighbouring {@code dirt} tag resolves.
 * Vanilla valid_spawn is only grass_block and podzol; plain dirt,
 * coarse_dirt and mycelium are dirt-tag members but not valid_spawn
 * members. Podzol is dirt meta 2 in 1.12.2, so the tag must cover
 * that meta only and not widen onto every dirt meta.
 */
class ValidSpawnTagContractTest {

    private static BlockRenderingSettings load(Path tempDir) throws IOException {
        Files.writeString(tempDir.resolve("block.properties"), """
                block.21=%minecraft:valid_spawn
                """, StandardCharsets.UTF_8);
        ShaderPackOptions options = new ShaderPackOptions(
                new IncludeGraph(tempDir, ImmutableList.of()), Map.of());
        IdMap idMap = new IdMap(tempDir, options,
                List.of(new StringPair("MC_VERSION", "11202")));
        return BlockRenderingSettings.fromIdMap(idMap, 1.0f, false, true, true);
    }

    @Test
    void validSpawnTagCoversGrassAndPodzol(@TempDir Path tempDir)
            throws IOException {
        BlockRenderingSettings settings = load(tempDir);

        // grass_block flattens to the 1.12.2 grass block; podzol is
        // dirt meta 2.
        assertEquals(21, settings.resolveBlockId(
                new NamespacedId("minecraft", "grass"), 0));
        assertEquals(21, settings.resolveBlockId(
                new NamespacedId("minecraft", "dirt"), 2));
    }

    @Test
    void otherDirtFamilyBlocksStayUnmapped(@TempDir Path tempDir)
            throws IOException {
        BlockRenderingSettings settings = load(tempDir);

        // Plain dirt (meta 0) and coarse dirt (meta 1) share the
        // dirt block with podzol but are not valid_spawn members.
        assertEquals(BlockRenderingSettings.UNMAPPED_ID, settings.resolveBlockId(
                new NamespacedId("minecraft", "dirt"), 0));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID, settings.resolveBlockId(
                new NamespacedId("minecraft", "dirt"), 1));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID, settings.resolveBlockId(
                new NamespacedId("minecraft", "mycelium"), 0));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID, settings.resolveBlockId(
                new NamespacedId("minecraft", "farmland"), 0));
    }
}
