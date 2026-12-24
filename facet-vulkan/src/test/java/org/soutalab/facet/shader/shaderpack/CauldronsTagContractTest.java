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
 * The vanilla tag {@code %minecraft:cauldrons} was missing from
 * the tag table, so a pack naming it hit the unknown-tag path and
 * mapped nothing. Its 1.12.2 members are the empty cauldron
 * (meta 0) and the water levels (metas 1-3, reached through the
 * {@code water_cauldron} flattening rows); lava and powder-snow
 * cauldrons have no 1.12.2 equivalent. Neighbouring container
 * blocks are not members and must stay unmapped.
 */
class CauldronsTagContractTest {

    private static BlockRenderingSettings load(Path tempDir) throws IOException {
        Files.writeString(tempDir.resolve("block.properties"), """
                block.21=%minecraft:cauldrons
                """, StandardCharsets.UTF_8);
        ShaderPackOptions options = new ShaderPackOptions(
                new IncludeGraph(tempDir, ImmutableList.of()), Map.of());
        IdMap idMap = new IdMap(tempDir, options,
                List.of(new StringPair("MC_VERSION", "11202")));
        return BlockRenderingSettings.fromIdMap(idMap, 1.0f, false, true, true);
    }

    @Test
    void cauldronsTagCoversEmptyAndWaterLevels(@TempDir Path tempDir)
            throws IOException {
        BlockRenderingSettings settings = load(tempDir);

        // Metadata is the water level: 0 empty, 1-3 filled.
        for (int meta = 0; meta <= 3; meta++) {
            assertEquals(21, settings.resolveBlockId(
                    new NamespacedId("minecraft", "cauldron"), meta));
        }
    }

    @Test
    void neighbouringContainersStayUnmapped(@TempDir Path tempDir)
            throws IOException {
        BlockRenderingSettings settings = load(tempDir);

        assertEquals(BlockRenderingSettings.UNMAPPED_ID, settings.resolveBlockId(
                new NamespacedId("minecraft", "brewing_stand"), 0));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID, settings.resolveBlockId(
                new NamespacedId("minecraft", "hopper"), 0));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID, settings.resolveBlockId(
                new NamespacedId("minecraft", "flower_pot"), 0));
    }
}
