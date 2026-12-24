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
 * 1.12.2 has a single wooden_pressure_plate; the species pressure plates
 * arrived with the flattening. Only oak_pressure_plate had a rename and
 * no plate had a powered state row, so a pack naming spruce_pressure_plate
 * mapped nothing at all and a powered predicate on any plate widened to
 * both metadata values. Every species name must collapse onto
 * wooden_pressure_plate, like the species buttons. Each entry gets its
 * own settings instance because all species resolve to the same legacy
 * block.
 */
class FlatteningPressurePlateSpeciesContractTest {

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
    void plainSpeciesPressurePlatesResolveToWoodenPressurePlate(@TempDir Path tempDir)
            throws IOException {
        for (String wood : new String[]{"spruce", "birch", "jungle", "acacia", "dark_oak"}) {
            BlockRenderingSettings settings = settings(tempDir,
                    "block.100=minecraft:" + wood + "_pressure_plate\n");
            assertEquals(100, settings.resolveBlockId(id("wooden_pressure_plate"), 0), wood);
            assertEquals(100, settings.resolveBlockId(id("wooden_pressure_plate"), 1), wood);
            assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                    settings.resolveBlockId(id("stone_pressure_plate"), 0), wood);
        }
    }

    @Test
    void pressurePlatePoweredPredicatesNarrowToTheirMetadata(@TempDir Path tempDir)
            throws IOException {
        // Pressure plate metadata is just the powered bit: 0 off, 1 on.
        BlockRenderingSettings powered = settings(tempDir,
                "block.100=minecraft:birch_pressure_plate:powered=true\n");
        assertEquals(100, powered.resolveBlockId(id("wooden_pressure_plate"), 1));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                powered.resolveBlockId(id("wooden_pressure_plate"), 0));

        BlockRenderingSettings unpowered = settings(tempDir,
                "block.100=minecraft:jungle_pressure_plate:powered=false\n");
        assertEquals(100, unpowered.resolveBlockId(id("wooden_pressure_plate"), 0));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                unpowered.resolveBlockId(id("wooden_pressure_plate"), 1));
    }

    @Test
    void oakAndStonePressurePlatesNarrowAndStaySeparate(@TempDir Path tempDir)
            throws IOException {
        BlockRenderingSettings oak = settings(tempDir,
                "block.100=minecraft:oak_pressure_plate:powered=true\n");
        assertEquals(100, oak.resolveBlockId(id("wooden_pressure_plate"), 1));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                oak.resolveBlockId(id("wooden_pressure_plate"), 0));

        BlockRenderingSettings stone = settings(tempDir,
                "block.101=minecraft:stone_pressure_plate:powered=false\n");
        assertEquals(101, stone.resolveBlockId(id("stone_pressure_plate"), 0));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                stone.resolveBlockId(id("stone_pressure_plate"), 1));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                stone.resolveBlockId(id("wooden_pressure_plate"), 0));
    }
}
