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
 * Door state rows existed only for oak (renamed to wooden_door) and iron.
 * The other wooden doors kept their species name in 1.12.2, so a plain
 * entry resolved by identity, but a predicate entry such as
 * spruce_door:facing=north had no state row, fell back to that identity
 * entry, and silently widened to every metadata value.
 */
class FlatteningDoorSpeciesContractTest {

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
    void speciesDoorPredicatesNarrowToTheirMetadata(@TempDir Path tempDir) throws IOException {
        BlockRenderingSettings settings = settings(tempDir, """
                block.100=minecraft:spruce_door:facing=north
                block.101=minecraft:birch_door:facing=south
                block.102=minecraft:jungle_door:facing=west
                block.103=minecraft:acacia_door:facing=east
                block.104=minecraft:dark_oak_door:half=upper
                """);

        // Lower half facing bits: east 0, south 1, west 2, north 3, +4 open.
        assertEquals(100, settings.resolveBlockId(id("spruce_door"), 3));
        assertEquals(100, settings.resolveBlockId(id("spruce_door"), 7));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveBlockId(id("spruce_door"), 1));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveBlockId(id("spruce_door"), 8));
        assertEquals(101, settings.resolveBlockId(id("birch_door"), 1));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveBlockId(id("birch_door"), 3));
        assertEquals(102, settings.resolveBlockId(id("jungle_door"), 2));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveBlockId(id("jungle_door"), 0));
        assertEquals(103, settings.resolveBlockId(id("acacia_door"), 0));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveBlockId(id("acacia_door"), 2));
        assertEquals(104, settings.resolveBlockId(id("dark_oak_door"), 8));
        assertEquals(104, settings.resolveBlockId(id("dark_oak_door"), 11));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveBlockId(id("dark_oak_door"), 0));
    }

    @Test
    void plainSpeciesDoorAndOakPredicateAreUnchanged(@TempDir Path tempDir) throws IOException {
        BlockRenderingSettings settings = settings(tempDir, """
                block.100=minecraft:spruce_door
                block.101=minecraft:oak_door:facing=north
                block.102=minecraft:iron_door:open=true
                """);

        assertEquals(100, settings.resolveBlockId(id("spruce_door"), 0));
        assertEquals(100, settings.resolveBlockId(id("spruce_door"), 11));
        assertEquals(101, settings.resolveBlockId(id("wooden_door"), 3));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveBlockId(id("wooden_door"), 1));
        assertEquals(102, settings.resolveBlockId(id("iron_door"), 4));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveBlockId(id("iron_door"), 0));
    }
}
