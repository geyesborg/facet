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
 * 1.12.2 has a single wooden_button; the species buttons arrived with the
 * flattening. Only oak_button had a rename/state row, so a pack naming
 * spruce_button (plain or with a predicate) mapped nothing at all, while
 * the same pack on a modern loader matches the spruce button. Every
 * species name must collapse onto wooden_button, like the species signs.
 * Each entry gets its own settings instance because all species resolve
 * to the same legacy block.
 */
class FlatteningButtonSpeciesContractTest {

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
    void plainSpeciesButtonsResolveToWoodenButton(@TempDir Path tempDir)
            throws IOException {
        for (String wood : new String[]{"spruce", "birch", "jungle", "acacia", "dark_oak"}) {
            BlockRenderingSettings settings = settings(tempDir,
                    "block.100=minecraft:" + wood + "_button\n");
            assertEquals(100, settings.resolveBlockId(id("wooden_button"), 0), wood);
            assertEquals(100, settings.resolveBlockId(id("wooden_button"), 5), wood);
            assertEquals(100, settings.resolveBlockId(id("wooden_button"), 13), wood);
            assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                    settings.resolveBlockId(id("stone_button"), 5), wood);
        }
    }

    @Test
    void speciesButtonPredicatesNarrowToTheirMetadata(@TempDir Path tempDir)
            throws IOException {
        // Button metadata: facing east 1, west 2, south 3, north 4,
        // floor 5, ceiling 0, +8 powered.
        BlockRenderingSettings powered = settings(tempDir,
                "block.100=minecraft:birch_button:powered=true\n");
        assertEquals(100, powered.resolveBlockId(id("wooden_button"), 8));
        assertEquals(100, powered.resolveBlockId(id("wooden_button"), 13));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                powered.resolveBlockId(id("wooden_button"), 0));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                powered.resolveBlockId(id("wooden_button"), 5));

        BlockRenderingSettings east = settings(tempDir,
                "block.100=minecraft:jungle_button:facing=east\n");
        assertEquals(100, east.resolveBlockId(id("wooden_button"), 1));
        assertEquals(100, east.resolveBlockId(id("wooden_button"), 9));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                east.resolveBlockId(id("wooden_button"), 2));

        BlockRenderingSettings floor = settings(tempDir,
                "block.100=minecraft:acacia_button:face=floor\n");
        assertEquals(100, floor.resolveBlockId(id("wooden_button"), 5));
        assertEquals(100, floor.resolveBlockId(id("wooden_button"), 13));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                floor.resolveBlockId(id("wooden_button"), 1));

        BlockRenderingSettings ceiling = settings(tempDir,
                "block.100=minecraft:dark_oak_button:face=ceiling\n");
        assertEquals(100, ceiling.resolveBlockId(id("wooden_button"), 0));
        assertEquals(100, ceiling.resolveBlockId(id("wooden_button"), 8));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                ceiling.resolveBlockId(id("wooden_button"), 5));
    }

    @Test
    void oakAndStoneButtonsAreUnchanged(@TempDir Path tempDir) throws IOException {
        BlockRenderingSettings oak = settings(tempDir,
                "block.100=minecraft:oak_button:powered=false\n");
        assertEquals(100, oak.resolveBlockId(id("wooden_button"), 5));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                oak.resolveBlockId(id("wooden_button"), 13));

        BlockRenderingSettings stone = settings(tempDir,
                "block.101=minecraft:stone_button:powered=false\n");
        assertEquals(101, stone.resolveBlockId(id("stone_button"), 5));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                stone.resolveBlockId(id("stone_button"), 13));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                stone.resolveBlockId(id("wooden_button"), 5));
    }
}
