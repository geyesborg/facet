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
 * The head rows in {@code FlatteningMap} stopped at creeper (skull
 * type 4). The dragon head is skull type 5 in 1.12.2, so a pack
 * naming {@code minecraft:dragon_head} or
 * {@code minecraft:dragon_wall_head} registered those modern names
 * by identity and the runtime {@code skull} block reported no
 * material id, while every other head resolved.
 */
class FlatteningDragonHeadContractTest {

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
    void dragonHeadsResolveToSkull(@TempDir Path tempDir) throws IOException {
        BlockRenderingSettings settings = settings(tempDir,
                "block.10010=minecraft:dragon_head minecraft:dragon_wall_head\n");

        // Standing skull is meta 1, wall skull metas 2-5; the head
        // rows register the skull block itself, like the other heads.
        assertEquals(10010, settings.resolveBlockId(id("skull"), 1));
        assertEquals(10010, settings.resolveBlockId(id("skull"), 2));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveBlockId(id("stone"), 0));
    }

    @Test
    void dragonWallHeadFacingNarrowsToThatMeta(@TempDir Path tempDir) throws IOException {
        BlockRenderingSettings settings = settings(tempDir,
                "block.10011=minecraft:dragon_wall_head:facing=north\n");

        assertEquals(10011, settings.resolveBlockId(id("skull"), 2));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveBlockId(id("skull"), 1));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveBlockId(id("skull"), 3));
    }
}
