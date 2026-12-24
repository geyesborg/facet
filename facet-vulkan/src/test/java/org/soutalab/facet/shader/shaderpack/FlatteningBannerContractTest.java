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
 * Modern banner names resolve through block.properties: the flattening
 * table had no banner rows, so every coloured member of
 * {@code %minecraft:banners} (and a literal {@code minecraft:red_banner}
 * entry) stayed a name no 1.12.2 block carries and mapped nothing. The
 * runtime blocks are {@code standing_banner}/{@code wall_banner}; banner
 * colour lives in tile-entity NBT, not metadata, so colours collapse
 * onto the one runtime block the way bed colours already do.
 */
class FlatteningBannerContractTest {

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
    void bannersTagResolvesBothRuntimeBlocks(@TempDir Path tempDir) throws IOException {
        BlockRenderingSettings settings = settings(tempDir, """
                block.10=%minecraft:banners
                """);

        assertEquals(10, settings.resolveBlockId(id("standing_banner"), 0));
        assertEquals(10, settings.resolveBlockId(id("standing_banner"), 15));
        assertEquals(10, settings.resolveBlockId(id("wall_banner"), 2));
        assertEquals(10, settings.resolveBlockId(id("wall_banner"), 5));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveBlockId(id("stone"), 0));
    }

    @Test
    void literalBannerNamesResolveAndNeighboursUnchanged(@TempDir Path tempDir)
            throws IOException {
        BlockRenderingSettings settings = settings(tempDir, """
                block.11=minecraft:red_banner
                block.12=minecraft:blue_wall_banner
                block.13=minecraft:white_bed
                block.14=minecraft:red_wool
                """);

        assertEquals(11, settings.resolveBlockId(id("standing_banner"), 0));
        assertEquals(12, settings.resolveBlockId(id("wall_banner"), 3));
        assertEquals(13, settings.resolveBlockId(id("bed"), 0));
        assertEquals(14, settings.resolveBlockId(id("wool"), 14));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveBlockId(id("wool"), 0));
    }
}
