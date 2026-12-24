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
 * The vanilla tag {@code %minecraft:stone_pressure_plates} was missing
 * from the tag table, so a pack naming it hit the unknown-tag path and
 * mapped nothing, even though the neighbouring {@code pressure_plates}
 * and {@code wooden_pressure_plates} tags resolve. Its only 1.12.2
 * member is {@code stone_pressure_plate} (polished blackstone has no
 * 1.12.2 equivalent); the wooden and weighted plates are not members
 * and must stay unmapped.
 */
class StonePressurePlatesTagContractTest {

    private static BlockRenderingSettings load(Path tempDir) throws IOException {
        Files.writeString(tempDir.resolve("block.properties"), """
                block.21=%minecraft:stone_pressure_plates
                """, StandardCharsets.UTF_8);
        ShaderPackOptions options = new ShaderPackOptions(
                new IncludeGraph(tempDir, ImmutableList.of()), Map.of());
        IdMap idMap = new IdMap(tempDir, options,
                List.of(new StringPair("MC_VERSION", "11202")));
        return BlockRenderingSettings.fromIdMap(idMap, 1.0f, false, true, true);
    }

    @Test
    void stonePressurePlatesTagCoversTheStonePlate(@TempDir Path tempDir)
            throws IOException {
        BlockRenderingSettings settings = load(tempDir);

        // Metadata is just the powered bit; both states are the plate.
        assertEquals(21, settings.resolveBlockId(
                new NamespacedId("minecraft", "stone_pressure_plate"), 0));
        assertEquals(21, settings.resolveBlockId(
                new NamespacedId("minecraft", "stone_pressure_plate"), 1));
    }

    @Test
    void woodenAndWeightedPlatesStayUnmapped(@TempDir Path tempDir)
            throws IOException {
        BlockRenderingSettings settings = load(tempDir);

        assertEquals(BlockRenderingSettings.UNMAPPED_ID, settings.resolveBlockId(
                new NamespacedId("minecraft", "wooden_pressure_plate"), 0));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID, settings.resolveBlockId(
                new NamespacedId("minecraft", "light_weighted_pressure_plate"), 0));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID, settings.resolveBlockId(
                new NamespacedId("minecraft", "heavy_weighted_pressure_plate"), 0));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID, settings.resolveBlockId(
                new NamespacedId("minecraft", "stone_button"), 0));
    }
}
