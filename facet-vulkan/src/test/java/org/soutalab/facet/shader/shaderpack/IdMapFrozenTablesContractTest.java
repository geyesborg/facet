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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Every table {@link IdMap} hands out is frozen, like its item/entity id maps
 * already were: the tag entries, the item/entity NBT entries (map and lists),
 * the layer overrides and the legacy-fallback block map used to be the live
 * working tables, so one caller could rewrite the conditional ids the
 * settings built from the same IdMap alias. Contents and declaration order
 * are unchanged.
 */
class IdMapFrozenTablesContractTest {

    private static IdMap load(Path tempDir) {
        return new IdMap(tempDir,
                new ShaderPackOptions(new IncludeGraph(tempDir, ImmutableList.of()), Map.of()),
                List.of(new StringPair("MC_VERSION", "11202")));
    }

    private static IdMap loadPack(Path tempDir) throws IOException {
        Files.writeString(tempDir.resolve("block.properties"), """
                block.7=%minecraft:leaves
                block.9=minecraft:stone
                layer.translucent=minecraft:oak_leaves
                layer.cutout=minecraft:tallgrass
                """, StandardCharsets.UTF_8);
        Files.writeString(tempDir.resolve("item.properties"), """
                item.5=minecraft:stick[nbt.ench.0.id=16]
                item.7=minecraft:stick
                """, StandardCharsets.UTF_8);
        Files.writeString(tempDir.resolve("entity.properties"), """
                entity.3=minecraft:zombie[nbt.CustomName='Herald']
                entity.4=minecraft:zombie
                """, StandardCharsets.UTF_8);
        return load(tempDir);
    }

    @Test
    void handedOutTablesRefuseWrites(@TempDir Path tempDir) throws IOException {
        IdMap idMap = loadPack(tempDir);

        assertThrows(UnsupportedOperationException.class,
                () -> idMap.getBlockProperties().put(1, List.of()));
        assertThrows(UnsupportedOperationException.class,
                () -> idMap.getBlockProperties().get(9).add(null));
        assertThrows(UnsupportedOperationException.class,
                () -> idMap.getTagEntries().put(1, List.of()));
        assertThrows(UnsupportedOperationException.class,
                () -> idMap.getTagEntries().get(7).add(null));
        assertThrows(UnsupportedOperationException.class,
                () -> idMap.getItemNbtEntries().put(1, List.of()));
        assertThrows(UnsupportedOperationException.class,
                () -> idMap.getItemNbtEntries().get(5).add(null));
        assertThrows(UnsupportedOperationException.class,
                () -> idMap.getEntityNbtEntries().put(1, List.of()));
        assertThrows(UnsupportedOperationException.class,
                () -> idMap.getEntityNbtEntries().get(3).add(null));
        assertThrows(UnsupportedOperationException.class,
                () -> idMap.getBlockRenderTypeMap()
                        .put(new NamespacedId("minecraft", "stone"), BlockRenderType.SOLID));
        assertThrows(UnsupportedOperationException.class,
                () -> idMap.getBlockRenderTypeMap().clear());
    }

    @Test
    void contentsAndDeclarationOrderAreUnchanged(@TempDir Path tempDir) throws IOException {
        IdMap idMap = loadPack(tempDir);

        assertEquals(1, idMap.getBlockProperties().get(9).size());
        assertEquals("stone", idMap.getBlockProperties().get(9).get(0).getId().getName());
        assertEquals(1, idMap.getTagEntries().get(7).size());
        assertEquals(1, idMap.getItemNbtEntries().get(5).size());
        assertEquals(1, idMap.getEntityNbtEntries().get(3).size());
        assertEquals(BlockRenderType.TRANSLUCENT,
                idMap.getBlockRenderTypeMap().get(new NamespacedId("minecraft", "oak_leaves")));
        assertEquals(List.of("oak_leaves", "tallgrass"),
                new ArrayList<>(idMap.getBlockRenderTypeMap().keySet()).stream()
                        .map(NamespacedId::getName).toList());
        // A second load of the same pack reads back the same contents
        // (fastutil's unmodifiable wrappers compare by identity, as the
        // block/id maps already did, so compare the entries themselves).
        IdMap again = load(tempDir);
        assertEquals(idMap.getBlockProperties().toString(),
                again.getBlockProperties().toString());
        assertEquals(idMap.getBlockRenderTypeMap(), again.getBlockRenderTypeMap());
        assertEquals(idMap.getItemNbtEntries().toString(),
                again.getItemNbtEntries().toString());
        assertEquals(idMap.getEntityNbtEntries().toString(),
                again.getEntityNbtEntries().toString());
    }

    @Test
    void legacyFallbackAndEmptyTablesAreFrozen(@TempDir Path tempDir) {
        // No block.properties: the legacy default table is the handout.
        IdMap legacy = load(tempDir);
        assertTrue(legacy.getBlockProperties().containsKey(1));
        assertThrows(UnsupportedOperationException.class,
                () -> legacy.getBlockProperties().put(1, List.of()));
        assertThrows(UnsupportedOperationException.class,
                () -> legacy.getTagEntries().put(1, List.of()));
        assertThrows(UnsupportedOperationException.class,
                () -> legacy.getItemNbtEntries().put(1, List.of()));
        assertThrows(UnsupportedOperationException.class,
                () -> legacy.getEntityNbtEntries().put(1, List.of()));
        assertTrue(legacy.getBlockRenderTypeMap().isEmpty());

        assertFalse(IdMap.EMPTY.getBlockProperties().containsKey(1));
        assertThrows(UnsupportedOperationException.class,
                () -> IdMap.EMPTY.getBlockProperties().put(1, List.of()));
        assertThrows(UnsupportedOperationException.class,
                () -> IdMap.EMPTY.getTagEntries().put(1, List.of()));
        assertThrows(UnsupportedOperationException.class,
                () -> IdMap.EMPTY.getItemNbtEntries().put(1, List.of()));
        assertThrows(UnsupportedOperationException.class,
                () -> IdMap.EMPTY.getEntityNbtEntries().put(1, List.of()));
    }
}
