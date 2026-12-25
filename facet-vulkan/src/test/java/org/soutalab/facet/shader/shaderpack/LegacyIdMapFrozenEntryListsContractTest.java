package org.soutalab.facet.shader.shaderpack;

import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.shaderpack.materialmap.BlockEntry;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Every entry list {@link LegacyIdMap} binds is frozen, like the parsed
 * block map's lists and the item/entity NBT tables already were:
 * {@code IdMap} hands the legacy fallback table out through
 * {@code getBlockProperties()} behind only an unmodifiable map, so a
 * settable {@code Arrays.asList} (explicit ids) or a live
 * {@code ArrayList} (expanded colour/wood families) would let one holder
 * rewrite a legacy id's blocks for every later reader of the same map.
 * Contents and order are unchanged.
 */
class LegacyIdMapFrozenEntryListsContractTest {

    private static Int2ObjectMap<List<BlockEntry>> legacyMap() {
        Int2ObjectMap<List<BlockEntry>> map = new Int2ObjectOpenHashMap<>();
        LegacyIdMap.addLegacyValues(map);
        return map;
    }

    private static List<String> names(Int2ObjectMap<List<BlockEntry>> map, int id) {
        return map.get(id).stream().map(entry -> entry.getId().getName()).toList();
    }

    @Test
    void everyLegacyEntryListRefusesWrites() {
        Int2ObjectMap<List<BlockEntry>> map = legacyMap();
        BlockEntry probe = map.get(2).get(0);

        assertTrue(map.size() > 20, "the whole legacy table is bound");
        for (Int2ObjectMap.Entry<List<BlockEntry>> entry : map.int2ObjectEntrySet()) {
            List<BlockEntry> entries = entry.getValue();
            assertThrows(UnsupportedOperationException.class,
                    () -> entries.add(probe), "add, id " + entry.getIntKey());
            assertThrows(UnsupportedOperationException.class,
                    () -> entries.set(0, probe), "set, id " + entry.getIntKey());
            assertThrows(UnsupportedOperationException.class,
                    () -> entries.remove(0), "remove, id " + entry.getIntKey());
            assertThrows(UnsupportedOperationException.class,
                    entries::clear, "clear, id " + entry.getIntKey());
        }
    }

    @Test
    void contentsAndOrderAreUnchanged() {
        Int2ObjectMap<List<BlockEntry>> map = legacyMap();

        // Explicit ids (the old Arrays.asList path).
        assertEquals(List.of("stone", "granite", "diorite", "andesite"), names(map, 1));
        assertEquals(List.of("cobblestone", "mossy_cobblestone"), names(map, 4));
        assertEquals(List.of("emerald_block"), names(map, -123));
        assertEquals(List.of("redstone_torch"), names(map, 76));
        assertEquals(List.of("grass", "fern", "seagrass", "sweet_berry_bush"), names(map, 31));

        // Expanded families (the old live-ArrayList path), in prefix order.
        assertEquals(16, map.get(35).size());
        assertEquals("white_wool", names(map, 35).get(0));
        assertEquals("black_wool", names(map, 35).get(15));
        assertEquals(List.of("oak_leaves", "birch_leaves", "jungle_leaves",
                "spruce_leaves", "acacia_leaves", "dark_oak_leaves"), names(map, 18));
    }
}
