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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IdMapFlatteningTest {

    private static ShaderPackOptions emptyOptions(Path root) {
        return new ShaderPackOptions(new IncludeGraph(root, ImmutableList.of()), Map.of());
    }

    @Test
    void detects10800LegacySectionAndSelectsLegacyBranch(@TempDir Path tempDir) throws IOException {
        Files.writeString(tempDir.resolve("block.properties"), """
                #if MC_VERSION >= 11300
                block.10000=minecraft:grass minecraft:short_grass minecraft:fern
                block.10500=minecraft:oak_leaves
                #elif MC_VERSION >= 10800
                block.10000=minecraft:tallgrass
                block.10100=minecraft:red_flower minecraft:yellow_flower
                block.10500=minecraft:leaves minecraft:leaves2
                #else
                block.10000=minecraft:tallgrass
                #endif
                """, StandardCharsets.UTF_8);

        List<StringPair> env = List.of(new StringPair("MC_VERSION", "11202"));
        IdMap idMap = new IdMap(tempDir, emptyOptions(tempDir), env);
        assertTrue(idMap.hasLegacySection());

        BlockRenderingSettings settings = BlockRenderingSettings.fromIdMap(
                idMap, 1.0f, false, true, true);
        assertEquals(10000, settings.resolveBlockId(new NamespacedId("minecraft", "tallgrass"), 1));
        assertEquals(10100, settings.resolveBlockId(new NamespacedId("minecraft", "red_flower"), 0));
        assertEquals(10500, settings.resolveBlockId(new NamespacedId("minecraft", "leaves"), 0));
        assertEquals((short) ((10000 + 1) << 1),
                settings.packMcEntityShort(new NamespacedId("minecraft", "tallgrass"), 1, false));
    }

    @Test
    void flattensModernIdsWhenNoLegacySectionExists(@TempDir Path tempDir) throws IOException {
        Files.writeString(tempDir.resolve("block.properties"), """
                #if MC_VERSION >= 11300
                block.10005=minecraft:grass minecraft:short_grass minecraft:fern
                block.10009=minecraft:oak_leaves
                block.10132=minecraft:grass_block:snowy=false
                #endif
                """, StandardCharsets.UTF_8);

        List<StringPair> env = List.of(new StringPair("MC_VERSION", "11202"));
        IdMap idMap = new IdMap(tempDir, emptyOptions(tempDir), env);
        assertFalse(idMap.hasLegacySection());

        BlockRenderingSettings settings = BlockRenderingSettings.fromIdMap(
                idMap, 1.0f, false, true, true);
        assertEquals(10005, settings.resolveBlockId(new NamespacedId("minecraft", "tallgrass"), 1));
        assertEquals(10005, settings.resolveBlockId(new NamespacedId("minecraft", "tallgrass"), 2));
        assertEquals(10009, settings.resolveBlockId(new NamespacedId("minecraft", "leaves"), 0));
        assertEquals(10132, settings.resolveBlockId(new NamespacedId("minecraft", "grass"), 0));
    }
}
