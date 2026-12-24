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
 * Fence-gate state rows existed only for oak (renamed to fence_gate). The
 * other wooden fence gates kept their species name in 1.12.2, so a plain
 * entry resolved by identity, but a predicate entry such as
 * spruce_fence_gate:facing=north had no state row, fell back to that
 * identity entry, and silently widened to every metadata value.
 */
class FlatteningFenceGateSpeciesContractTest {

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
    void speciesFenceGatePredicatesNarrowToTheirMetadata(@TempDir Path tempDir)
            throws IOException {
        BlockRenderingSettings settings = settings(tempDir, """
                block.100=minecraft:spruce_fence_gate:facing=north
                block.101=minecraft:birch_fence_gate:open=true
                block.102=minecraft:jungle_fence_gate:facing=east
                block.103=minecraft:acacia_fence_gate:facing=west
                block.104=minecraft:dark_oak_fence_gate:open=false
                """);

        // Facing bits: south 0, west 1, north 2, east 3, +4 open.
        assertEquals(100, settings.resolveBlockId(id("spruce_fence_gate"), 2));
        assertEquals(100, settings.resolveBlockId(id("spruce_fence_gate"), 6));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveBlockId(id("spruce_fence_gate"), 0));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveBlockId(id("spruce_fence_gate"), 4));
        assertEquals(101, settings.resolveBlockId(id("birch_fence_gate"), 4));
        assertEquals(101, settings.resolveBlockId(id("birch_fence_gate"), 7));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveBlockId(id("birch_fence_gate"), 0));
        assertEquals(102, settings.resolveBlockId(id("jungle_fence_gate"), 3));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveBlockId(id("jungle_fence_gate"), 1));
        assertEquals(103, settings.resolveBlockId(id("acacia_fence_gate"), 1));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveBlockId(id("acacia_fence_gate"), 3));
        assertEquals(104, settings.resolveBlockId(id("dark_oak_fence_gate"), 0));
        assertEquals(104, settings.resolveBlockId(id("dark_oak_fence_gate"), 3));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveBlockId(id("dark_oak_fence_gate"), 4));
    }

    @Test
    void plainSpeciesFenceGateAndOakPredicateAreUnchanged(@TempDir Path tempDir)
            throws IOException {
        BlockRenderingSettings settings = settings(tempDir, """
                block.100=minecraft:spruce_fence_gate
                block.101=minecraft:oak_fence_gate:facing=south
                """);

        assertEquals(100, settings.resolveBlockId(id("spruce_fence_gate"), 0));
        assertEquals(100, settings.resolveBlockId(id("spruce_fence_gate"), 7));
        assertEquals(101, settings.resolveBlockId(id("fence_gate"), 0));
        assertEquals(101, settings.resolveBlockId(id("fence_gate"), 4));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveBlockId(id("fence_gate"), 1));
    }

    @Test
    void poweredFenceGatesKeepTheirFacingAndOpenPredicates(@TempDir Path tempDir)
            throws IOException {
        BlockRenderingSettings settings = settings(tempDir, """
                block.100=minecraft:oak_fence_gate:facing=north
                block.101=minecraft:spruce_fence_gate:open=true
                block.102=minecraft:birch_fence_gate:powered=true
                block.103=minecraft:jungle_fence_gate:powered=false
                block.104=minecraft:dark_oak_fence_gate:facing=east:open=true:powered=true
                """);

        // Facing bits 0-1 (south 0, west 1, north 2, east 3), +4 open,
        // +8 powered: a powered north gate is meta 10 closed, 14 open.
        assertEquals(100, settings.resolveBlockId(id("fence_gate"), 2));
        assertEquals(100, settings.resolveBlockId(id("fence_gate"), 6));
        assertEquals(100, settings.resolveBlockId(id("fence_gate"), 10));
        assertEquals(100, settings.resolveBlockId(id("fence_gate"), 14));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveBlockId(id("fence_gate"), 8));
        assertEquals(101, settings.resolveBlockId(id("spruce_fence_gate"), 4));
        assertEquals(101, settings.resolveBlockId(id("spruce_fence_gate"), 12));
        assertEquals(101, settings.resolveBlockId(id("spruce_fence_gate"), 15));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveBlockId(id("spruce_fence_gate"), 11));
        assertEquals(102, settings.resolveBlockId(id("birch_fence_gate"), 8));
        assertEquals(102, settings.resolveBlockId(id("birch_fence_gate"), 15));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveBlockId(id("birch_fence_gate"), 7));
        assertEquals(103, settings.resolveBlockId(id("jungle_fence_gate"), 0));
        assertEquals(103, settings.resolveBlockId(id("jungle_fence_gate"), 7));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveBlockId(id("jungle_fence_gate"), 8));
        // All three predicates intersect to the single meta 15.
        assertEquals(104, settings.resolveBlockId(id("dark_oak_fence_gate"), 15));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveBlockId(id("dark_oak_fence_gate"), 7));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveBlockId(id("dark_oak_fence_gate"), 14));
    }
}
