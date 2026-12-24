package org.soutalab.facet.shader.shaderpack;

import com.google.common.collect.ImmutableList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.block_rendering.BlockRenderingSettings;
import org.soutalab.facet.shader.shaderpack.include.IncludeGraph;
import org.soutalab.facet.shader.shaderpack.materialmap.NamespacedId;
import org.soutalab.facet.shader.shaderpack.option.ShaderPackOptions;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The default numeric map used when a pack ships no block.properties
 * binds id 4 to cobblestone. Mossy cobblestone, the other
 * cobblestone-family block (its own legacy id was 48, as carrots and
 * potatoes were 141/142 beside wheat), was missing from that row, so
 * it reported no id at all while plain cobblestone reported 4. The
 * block name is {@code mossy_cobblestone} in both 1.12.2 and modern
 * versions, so it resolves by identity.
 */
class LegacyIdMapMossyCobblestoneContractTest {

    private static BlockRenderingSettings settings(Path tempDir) throws IOException {
        IdMap idMap = new IdMap(tempDir,
                new ShaderPackOptions(new IncludeGraph(tempDir, ImmutableList.of()), Map.of()),
                List.of(new StringPair("MC_VERSION", "11202")));
        return BlockRenderingSettings.fromIdMap(idMap, 1.0f, false, true, true);
    }

    private static NamespacedId id(String name) {
        return new NamespacedId("minecraft", name);
    }

    @Test
    void mossyCobblestoneReports4LikeCobblestone(@TempDir Path tempDir) throws IOException {
        BlockRenderingSettings settings = settings(tempDir);

        assertEquals(4, settings.resolveBlockId(id("cobblestone"), 0));
        assertEquals(4, settings.resolveBlockId(id("mossy_cobblestone"), 0));
    }

    @Test
    void neighbouringBlocksAreUnchanged(@TempDir Path tempDir) throws IOException {
        BlockRenderingSettings settings = settings(tempDir);

        // Other mossy/infested stone shapes are not cobblestone blocks
        // in this table: mossy cobblestone wall (cobblestone_wall
        // meta 1), infested cobblestone (monster_egg meta 1) and
        // mossy stone bricks (stonebrick meta 1) stay unmapped.
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveBlockId(id("cobblestone_wall"), 1));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveBlockId(id("monster_egg"), 1));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveBlockId(id("stonebrick"), 1));
        // Neighbouring legacy ids keep their own blocks.
        assertEquals(2, settings.resolveBlockId(id("grass"), 0));
        assertEquals(1, settings.resolveBlockId(id("stone"), 0));
    }
}
