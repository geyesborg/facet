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
 * The nether brick wall was the {@code nether_brick_fence} in 1.12.2;
 * 1.14 renamed the fence to a wall when the other wall variants
 * arrived. Neither {@code FlatteningMap} nor {@code ItemFlatteningMap}
 * had a row for the modern name, so a pack naming
 * {@code minecraft:nether_brick_wall} in {@code block.properties} or
 * {@code item.properties} registered it by identity and the runtime
 * fence block / held item reported no material id. The other 1.14
 * walls have no 1.12.2 counterpart at all, so they stay unmapped
 * rather than collapsing onto a wall that is not theirs.
 */
class FlatteningNetherBrickWallContractTest {

    private static IdMap idMap(Path tempDir, String fileName, String properties)
            throws IOException {
        Files.writeString(tempDir.resolve(fileName), properties,
                StandardCharsets.UTF_8);
        return new IdMap(tempDir,
                new ShaderPackOptions(new IncludeGraph(tempDir, ImmutableList.of()), Map.of()),
                List.of(new StringPair("MC_VERSION", "11202")));
    }

    private static NamespacedId id(String name) {
        return new NamespacedId("minecraft", name);
    }

    @Test
    void modernWallNameResolvesToLegacyFenceBlock(@TempDir Path tempDir)
            throws IOException {
        IdMap idMap = idMap(tempDir, "block.properties",
                "block.10060=minecraft:nether_brick_wall\n");
        BlockRenderingSettings settings =
                BlockRenderingSettings.fromIdMap(idMap, 1.0f, false, true, true);

        assertEquals(10060, settings.resolveBlockId(id("nether_brick_fence"), 0));
        // Neighbours keep their own identities; naming the wall must
        // not claim the cobblestone wall, the brick block it is made
        // from, or the wooden fence.
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveBlockId(id("cobblestone_wall"), 0));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveBlockId(id("nether_brick"), 0));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveBlockId(id("fence"), 0));
    }

    @Test
    void modernWallNameResolvesToLegacyFenceItem(@TempDir Path tempDir)
            throws IOException {
        IdMap idMap = idMap(tempDir, "item.properties",
                "item.10061=minecraft:nether_brick_wall\n");

        assertEquals(10061,
                idMap.getItemIdMap().getInt(id("nether_brick_fence")));
        assertEquals(-1, idMap.getItemIdMap().getInt(id("cobblestone_wall")));
        assertEquals(-1, idMap.getItemIdMap().getInt(id("fence")));
    }

    @Test
    void otherModernWallsStayUnmapped(@TempDir Path tempDir) throws IOException {
        // brick_wall / stone_brick_wall / granite_wall arrived in
        // 1.14 with no 1.12.2 block or item behind them: collapsing
        // them onto cobblestone_wall or nether_brick_fence would be
        // a maintainer call, not a rename.
        IdMap blockMap = idMap(tempDir, "block.properties",
                "block.10062=minecraft:brick_wall minecraft:stone_brick_wall "
                        + "minecraft:granite_wall\n");
        BlockRenderingSettings settings =
                BlockRenderingSettings.fromIdMap(blockMap, 1.0f, false, true, true);

        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveBlockId(id("nether_brick_fence"), 0));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveBlockId(id("cobblestone_wall"), 0));

        IdMap itemMap = idMap(tempDir, "item.properties",
                "item.10063=minecraft:brick_wall minecraft:stone_brick_wall\n");

        assertEquals(-1, itemMap.getItemIdMap().getInt(id("nether_brick_fence")));
        assertEquals(-1, itemMap.getItemIdMap().getInt(id("cobblestone_wall")));
    }
}
