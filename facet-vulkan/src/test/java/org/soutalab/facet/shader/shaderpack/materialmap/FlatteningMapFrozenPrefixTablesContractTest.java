package org.soutalab.facet.shader.shaderpack.materialmap;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The colour/wood prefix tables {@link FlatteningMap} expands into
 * the wool, carpet, terracotta, planks, sapling and leaves families
 * are frozen lists in legacy meta order, not bare arrays a holder
 * could rewrite: the table index is the metadata value those
 * families register. The order is pinned twice: on the tables
 * themselves and through the public {@code toLegacy} entries.
 */
class FlatteningMapFrozenPrefixTablesContractTest {

    private static final List<String> COLORS = List.of(
            "white", "orange", "magenta", "light_blue", "yellow", "lime", "pink", "gray",
            "light_gray", "cyan", "purple", "blue", "brown", "green", "red", "black");

    private static final List<String> WOOD_TYPES = List.of(
            "oak", "spruce", "birch", "jungle", "acacia", "dark_oak");

    @SuppressWarnings("unchecked")
    private static List<String> table(String name) throws Exception {
        Field field = FlatteningMap.class.getDeclaredField(name);
        field.setAccessible(true);
        Object value = field.get(null);
        assertInstanceOf(List.class, value,
                name + " must be a frozen list, not a writable array");
        return (List<String>) value;
    }

    private static void assertLegacy(String modern, String legacy, Set<Integer> metas) {
        List<BlockEntry> entries = FlatteningMap.toLegacy(modern);
        assertEquals(1, entries.size(), modern);
        assertEquals(legacy, entries.get(0).getId().getName(), modern);
        assertEquals(metas, entries.get(0).getMetas(), modern);
    }

    @Test
    void prefixTablesAreFrozenInMetaOrder() throws Exception {
        List<String> colors = table("COLORS");
        List<String> woods = table("WOOD_TYPES");
        assertEquals(COLORS, colors);
        assertEquals(WOOD_TYPES, woods);
        assertThrows(UnsupportedOperationException.class, () -> colors.set(0, "black"));
        assertThrows(UnsupportedOperationException.class, () -> colors.add("white"));
        assertThrows(UnsupportedOperationException.class, () -> woods.remove(0));
    }

    @Test
    void expandedFamiliesKeepTableIndexAsMeta() {
        for (int i = 0; i < COLORS.size(); i++) {
            String color = COLORS.get(i);
            assertLegacy(color + "_wool", "wool", Set.of(i));
            assertLegacy(color + "_carpet", "carpet", Set.of(i));
            assertLegacy(color + "_terracotta", "stained_hardened_clay", Set.of(i));
            assertLegacy(color + "_bed", "bed", Set.of());
        }
        for (int i = 0; i < WOOD_TYPES.size(); i++) {
            String wood = WOOD_TYPES.get(i);
            assertLegacy(wood + "_planks", "planks", Set.of(i));
            assertLegacy(wood + "_sapling", "sapling", Set.of(i, i + 8));
            int offset = i % 4;
            assertLegacy(wood + "_leaves", i < 4 ? "leaves" : "leaves2",
                    Set.of(offset, offset + 4, offset + 8, offset + 12));
            assertLegacy(wood + "_pressure_plate", "wooden_pressure_plate", Set.of());
        }
        List<BlockEntry> sapling = FlatteningMap.toLegacy(
                "dark_oak_sapling", Map.of("stage", "1"));
        assertEquals(1, sapling.size());
        assertEquals("sapling", sapling.get(0).getId().getName());
        assertEquals(Set.of(13), sapling.get(0).getMetas());
        List<BlockEntry> leaves = FlatteningMap.toLegacy(
                "dark_oak_leaves", Map.of("persistent", "true"));
        assertEquals(1, leaves.size());
        assertEquals("leaves2", leaves.get(0).getId().getName());
        assertEquals(Set.of(5, 13), leaves.get(0).getMetas());
    }
}
