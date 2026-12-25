package org.soutalab.facet.shader.shaderpack;

import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.shaderpack.materialmap.BlockEntry;

import java.lang.reflect.Field;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The colour and wood prefix tables {@link LegacyIdMap} expands into the
 * wool, stained-glass, pane and leaves families are frozen lists in
 * metadata / registration order: index is the legacy meta value for the
 * colours, so the order is the contract, and no holder can rewrite a
 * family member for every later pack load.
 */
class LegacyIdMapFrozenPrefixTablesContractTest {

    private static final List<String> COLORS = List.of(
            "white", "orange", "magenta", "light_blue", "yellow", "lime", "pink", "gray",
            "light_gray", "cyan", "purple", "blue", "brown", "green", "red", "black");

    private static final List<String> WOOD_TYPES = List.of(
            "oak", "birch", "jungle", "spruce", "acacia", "dark_oak");

    @SuppressWarnings("unchecked")
    private static List<String> frozenTable(String fieldName) throws Exception {
        Field field = LegacyIdMap.class.getDeclaredField(fieldName);
        field.setAccessible(true);
        Object table = field.get(null);
        assertTrue(table instanceof List, fieldName + " is a frozen list, not a bare array");
        List<String> list = (List<String>) table;
        assertThrows(UnsupportedOperationException.class, () -> list.add("probe"));
        assertThrows(UnsupportedOperationException.class, () -> list.set(0, "probe"));
        return list;
    }

    private static List<String> familyNames(Int2ObjectMap<List<BlockEntry>> map, int id) {
        return map.get(id).stream().map(entry -> entry.getId().getName()).toList();
    }

    @Test
    void prefixTablesAreFrozenInMetaAndRegistrationOrder() throws Exception {
        assertEquals(COLORS, frozenTable("COLORS"));
        assertEquals(WOOD_TYPES, frozenTable("WOOD_TYPES"));
    }

    @Test
    void expandedFamiliesKeepTheirOrderAndMembers() {
        Int2ObjectMap<List<BlockEntry>> map = new Int2ObjectOpenHashMap<>();
        LegacyIdMap.addLegacyValues(map);

        assertEquals(COLORS.stream().map(color -> color + "_wool").toList(),
                familyNames(map, 35));
        assertEquals(COLORS.stream().map(color -> color + "_stained_glass").toList(),
                familyNames(map, 95));
        assertEquals(COLORS.stream().map(color -> color + "_stained_glass_pane").toList(),
                familyNames(map, 160));
        assertEquals(WOOD_TYPES.stream().map(wood -> wood + "_leaves").toList(),
                familyNames(map, 18));
    }
}
