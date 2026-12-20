package org.soutalab.facet.shader.shaderpack;

import com.google.common.collect.ImmutableList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.shaderpack.include.IncludeGraph;
import org.soutalab.facet.shader.shaderpack.materialmap.BlockRenderType;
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

class IdMapNegativeDuplicateContractTest {

    private static ShaderPackOptions emptyOptions(Path root) {
        return new ShaderPackOptions(new IncludeGraph(root, ImmutableList.of()), Map.of());
    }

    private static IdMap load(Path tempDir) {
        return new IdMap(tempDir, emptyOptions(tempDir),
                List.of(new StringPair("MC_VERSION", "11202")));
    }

    @Test
    void negativeMaterialIdsAreRefused(@TempDir Path tempDir) throws IOException {
        Files.writeString(tempDir.resolve("block.properties"), """
                block.-1=minecraft:stone
                block.-5=minecraft:dirt
                block.100=minecraft:gravel
                """, StandardCharsets.UTF_8);
        Files.writeString(tempDir.resolve("item.properties"), """
                item.-1=minecraft:apple
                item.5=minecraft:golden_apple
                """, StandardCharsets.UTF_8);
        Files.writeString(tempDir.resolve("entity.properties"), """
                entity.-2=minecraft:zombie
                entity.7=minecraft:skeleton
                """, StandardCharsets.UTF_8);

        IdMap idMap = load(tempDir);

        assertFalse(idMap.getBlockProperties().containsKey(-1));
        assertFalse(idMap.getBlockProperties().containsKey(-5));
        assertTrue(idMap.getBlockProperties().containsKey(100));

        assertFalse(idMap.getItemIdMap().containsKey(new NamespacedId("minecraft", "apple")));
        assertEquals(-1, idMap.getItemIdMap().getInt(new NamespacedId("minecraft", "apple")));
        assertEquals(5, idMap.getItemIdMap().getInt(new NamespacedId("minecraft", "golden_apple")));

        assertFalse(idMap.getEntityIdMap().containsKey(new NamespacedId("minecraft", "zombie")));
        assertEquals(7, idMap.getEntityIdMap().getInt(new NamespacedId("minecraft", "skeleton")));
    }

    @Test
    void duplicateIdentifiersKeepLastWinsResolution(@TempDir Path tempDir) throws IOException {
        Files.writeString(tempDir.resolve("block.properties"), """
                block.100=minecraft:stone
                layer.solid=minecraft:stone
                layer.translucent=minecraft:stone
                """, StandardCharsets.UTF_8);
        Files.writeString(tempDir.resolve("item.properties"), """
                item.1=minecraft:apple
                item.2=minecraft:apple
                """, StandardCharsets.UTF_8);
        Files.writeString(tempDir.resolve("entity.properties"), """
                entity.3=minecraft:zombie
                entity.4=minecraft:zombie
                """, StandardCharsets.UTF_8);

        IdMap idMap = load(tempDir);

        // The duplicate is warned about in the log; resolution itself is
        // unchanged from before, so existing packs map exactly as they did.
        assertEquals(2, idMap.getItemIdMap().getInt(new NamespacedId("minecraft", "apple")));
        assertEquals(4, idMap.getEntityIdMap().getInt(new NamespacedId("minecraft", "zombie")));
        assertEquals(BlockRenderType.TRANSLUCENT,
                idMap.getBlockRenderTypeMap().get(new NamespacedId("minecraft", "stone")));
    }

    @Test
    void layerOverridesResolveThroughTheBuiltSettings(@TempDir Path tempDir) throws IOException {
        Files.writeString(tempDir.resolve("block.properties"), """
                layer.translucent=minecraft:ice
                layer.cutout_mipped=minecraft:leaves
                """, StandardCharsets.UTF_8);

        var settings = org.soutalab.facet.shader.block_rendering.BlockRenderingSettings.fromIdMap(
                load(tempDir), 1.0f, false, true, true);

        assertEquals(org.soutalab.facet.core.shader.TerrainPassKind.MAIN_TRANSLUCENT,
                settings.resolvePassOverride(new NamespacedId("minecraft", "ice")));
        assertEquals(org.soutalab.facet.core.shader.TerrainPassKind.MAIN_CUTOUT,
                settings.resolvePassOverride(new NamespacedId("minecraft", "leaves")));
        assertEquals(null, settings.resolvePassOverride(new NamespacedId("minecraft", "stone")));
    }

    @Test
    void zeroAndRepeatedSameIdAreAccepted(@TempDir Path tempDir) throws IOException {
        Files.writeString(tempDir.resolve("item.properties"), """
                item.0=minecraft:apple minecraft:apple
                item.5=minecraft:golden_apple
                """, StandardCharsets.UTF_8);

        IdMap idMap = load(tempDir);

        assertEquals(0, idMap.getItemIdMap().getInt(new NamespacedId("minecraft", "apple")));
        assertEquals(5, idMap.getItemIdMap().getInt(new NamespacedId("minecraft", "golden_apple")));
    }
}
