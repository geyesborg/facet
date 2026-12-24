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
 * The wooden-family tags {@code %minecraft:wooden_slabs},
 * {@code %minecraft:wooden_buttons} and
 * {@code %minecraft:wooden_pressure_plates} were missing from the vanilla
 * tag table while their neighbours {@code wooden_stairs},
 * {@code wooden_doors} and {@code wooden_trapdoors} were present, so a pack
 * naming any of the three mapped nothing. Every member already flattens:
 * the six slab names land on {@code wooden_slab} metadata, and the oak
 * button/pressure-plate rows cover the single 1.12.2 wooden button and
 * pressure plate. The stone neighbours must stay unmapped.
 */
class WoodenFamilyTagsContractTest {

    private static BlockRenderingSettings load(Path tempDir) throws IOException {
        Files.writeString(tempDir.resolve("block.properties"), """
                block.11=%minecraft:wooden_slabs
                block.12=%minecraft:wooden_buttons
                block.13=%minecraft:wooden_pressure_plates
                """, StandardCharsets.UTF_8);
        ShaderPackOptions options = new ShaderPackOptions(
                new IncludeGraph(tempDir, ImmutableList.of()), Map.of());
        IdMap idMap = new IdMap(tempDir, options,
                List.of(new StringPair("MC_VERSION", "11202")));
        return BlockRenderingSettings.fromIdMap(idMap, 1.0f, false, true, true);
    }

    @Test
    void woodenSlabsTagCoversEveryWoodMeta(@TempDir Path tempDir) throws IOException {
        BlockRenderingSettings settings = load(tempDir);

        assertEquals(11, settings.resolveBlockId(
                new NamespacedId("minecraft", "wooden_slab"), 0));
        assertEquals(11, settings.resolveBlockId(
                new NamespacedId("minecraft", "wooden_slab"), 5));
        assertEquals(11, settings.resolveBlockId(
                new NamespacedId("minecraft", "wooden_slab"), 13));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID, settings.resolveBlockId(
                new NamespacedId("minecraft", "stone_slab"), 0));
    }

    @Test
    void woodenButtonsTagCoversTheWoodenButtonOnly(@TempDir Path tempDir)
            throws IOException {
        BlockRenderingSettings settings = load(tempDir);

        assertEquals(12, settings.resolveBlockId(
                new NamespacedId("minecraft", "wooden_button"), 0));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID, settings.resolveBlockId(
                new NamespacedId("minecraft", "stone_button"), 0));
    }

    @Test
    void woodenPressurePlatesTagCoversTheWoodenPlateOnly(@TempDir Path tempDir)
            throws IOException {
        BlockRenderingSettings settings = load(tempDir);

        assertEquals(13, settings.resolveBlockId(
                new NamespacedId("minecraft", "wooden_pressure_plate"), 0));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID, settings.resolveBlockId(
                new NamespacedId("minecraft", "stone_pressure_plate"), 0));
    }
}
