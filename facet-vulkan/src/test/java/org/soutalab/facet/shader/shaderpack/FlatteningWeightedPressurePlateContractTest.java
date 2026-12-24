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
 * Weighted pressure plates kept their names in 1.12.2 and their metadata
 * is the power level itself (0-15), so a plain modern entry resolves by
 * identity. No power state row existed, so a predicate entry such as
 * light_weighted_pressure_plate:power=5 fell back to that identity entry
 * and silently widened to all 16 metadata values instead of narrowing
 * to meta 5.
 */
class FlatteningWeightedPressurePlateContractTest {

    private static BlockRenderingSettings settings(Path tempDir, String blockProperties)
            throws IOException {
        Files.writeString(tempDir.resolve("block.properties"), blockProperties,
                StandardCharsets.UTF_8);
        IdMap idMap = new IdMap(tempDir,
                new ShaderPackOptions(new IncludeGraph(tempDir, ImmutableList.of()), Map.of()),
                List.of(new StringPair("MC_VERSION", "11202")));
        return BlockRenderingSettings.fromIdMap(idMap, 1.0f, false, true, true);
    }

    private static NamespacedId id(String name) {
        return new NamespacedId("minecraft", name);
    }

    @Test
    void lightWeightedPowerPredicateNarrowsToItsMetadata(@TempDir Path tempDir)
            throws IOException {
        BlockRenderingSettings settings = settings(tempDir,
                "block.100=minecraft:light_weighted_pressure_plate:power=5\n");
        assertEquals(100, settings.resolveBlockId(id("light_weighted_pressure_plate"), 5));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveBlockId(id("light_weighted_pressure_plate"), 0));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveBlockId(id("light_weighted_pressure_plate"), 15));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveBlockId(id("heavy_weighted_pressure_plate"), 5));
    }

    @Test
    void heavyWeightedPowerPredicateNarrowsToItsMetadata(@TempDir Path tempDir)
            throws IOException {
        BlockRenderingSettings settings = settings(tempDir,
                "block.101=minecraft:heavy_weighted_pressure_plate:power=15\n");
        assertEquals(101, settings.resolveBlockId(id("heavy_weighted_pressure_plate"), 15));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveBlockId(id("heavy_weighted_pressure_plate"), 14));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveBlockId(id("light_weighted_pressure_plate"), 15));
    }

    @Test
    void plainWeightedPlatesStillCoverEveryPowerLevel(@TempDir Path tempDir)
            throws IOException {
        BlockRenderingSettings light = settings(tempDir,
                "block.100=minecraft:light_weighted_pressure_plate\n");
        assertEquals(100, light.resolveBlockId(id("light_weighted_pressure_plate"), 0));
        assertEquals(100, light.resolveBlockId(id("light_weighted_pressure_plate"), 15));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                light.resolveBlockId(id("stone_pressure_plate"), 0));

        BlockRenderingSettings heavy = settings(tempDir,
                "block.101=minecraft:heavy_weighted_pressure_plate:power=0\n");
        assertEquals(101, heavy.resolveBlockId(id("heavy_weighted_pressure_plate"), 0));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                heavy.resolveBlockId(id("heavy_weighted_pressure_plate"), 1));
    }
}
