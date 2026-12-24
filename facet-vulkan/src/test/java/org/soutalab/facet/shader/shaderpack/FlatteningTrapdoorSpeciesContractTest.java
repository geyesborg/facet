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
 * 1.12.2 has a single wooden trapdoor; the species trapdoors arrived
 * with the flattening, unlike the species doors and fence gates which
 * already existed. Only oak_trapdoor had a rename row, and the species
 * state rows pointed at species legacy names that never existed, so a
 * pack naming spruce_trapdoor (plain or with a predicate) mapped
 * nothing at all. Every species name must collapse onto trapdoor,
 * like the species buttons. Each entry gets its own settings instance
 * because all species resolve to the same legacy block.
 */
class FlatteningTrapdoorSpeciesContractTest {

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
    void plainSpeciesTrapdoorsResolveToTrapdoor(@TempDir Path tempDir)
            throws IOException {
        for (String wood : new String[]{"spruce", "birch", "jungle", "acacia", "dark_oak"}) {
            BlockRenderingSettings settings = settings(tempDir,
                    "block.100=minecraft:" + wood + "_trapdoor\n");
            assertEquals(100, settings.resolveBlockId(id("trapdoor"), 0), wood);
            assertEquals(100, settings.resolveBlockId(id("trapdoor"), 5), wood);
            assertEquals(100, settings.resolveBlockId(id("trapdoor"), 13), wood);
            assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                    settings.resolveBlockId(id("iron_trapdoor"), 5), wood);
        }
    }

    @Test
    void speciesTrapdoorPredicatesNarrowToTheirMetadata(@TempDir Path tempDir)
            throws IOException {
        // Trapdoor metadata: facing south 0, north 1, east 2, west 3,
        // +4 open, +8 top half.
        BlockRenderingSettings east = settings(tempDir,
                "block.100=minecraft:spruce_trapdoor:facing=east\n");
        assertEquals(100, east.resolveBlockId(id("trapdoor"), 2));
        assertEquals(100, east.resolveBlockId(id("trapdoor"), 14));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                east.resolveBlockId(id("trapdoor"), 0));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                east.resolveBlockId(id("trapdoor"), 1));

        BlockRenderingSettings open = settings(tempDir,
                "block.100=minecraft:birch_trapdoor:open=true\n");
        assertEquals(100, open.resolveBlockId(id("trapdoor"), 4));
        assertEquals(100, open.resolveBlockId(id("trapdoor"), 15));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                open.resolveBlockId(id("trapdoor"), 0));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                open.resolveBlockId(id("trapdoor"), 8));

        BlockRenderingSettings top = settings(tempDir,
                "block.100=minecraft:jungle_trapdoor:half=top\n");
        assertEquals(100, top.resolveBlockId(id("trapdoor"), 8));
        assertEquals(100, top.resolveBlockId(id("trapdoor"), 15));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                top.resolveBlockId(id("trapdoor"), 0));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                top.resolveBlockId(id("trapdoor"), 7));
    }

    @Test
    void oakAndIronTrapdoorsAreUnchanged(@TempDir Path tempDir) throws IOException {
        BlockRenderingSettings oak = settings(tempDir,
                "block.100=minecraft:oak_trapdoor:open=false\n");
        assertEquals(100, oak.resolveBlockId(id("trapdoor"), 0));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                oak.resolveBlockId(id("trapdoor"), 4));

        BlockRenderingSettings iron = settings(tempDir,
                "block.101=minecraft:iron_trapdoor:open=false\n");
        assertEquals(101, iron.resolveBlockId(id("iron_trapdoor"), 0));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                iron.resolveBlockId(id("iron_trapdoor"), 4));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                iron.resolveBlockId(id("trapdoor"), 0));
    }
}
