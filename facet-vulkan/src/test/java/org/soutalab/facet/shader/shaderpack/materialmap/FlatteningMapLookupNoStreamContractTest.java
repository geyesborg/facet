package org.soutalab.facet.shader.shaderpack.materialmap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

/**
 * Perf seat 280 under #1822: the {@code FlatteningMap} lookup paths
 * ({@code getUnmappedStateProperties}, {@code toLegacy} with state
 * properties, and the candidate intersection) stream-collected on
 * every call during pack load -- a stream pipeline, a collected
 * intermediate list/map, and a stream reduce per block entry, even
 * for the common single-property case. Plain loops in entry order
 * replace them; results, order, identity returns (the input map
 * itself when nothing is consumed, the name-level list on fallback),
 * and mutability (single-property candidate list mutable, intersected
 * list unmodifiable, partial unmapped map a mutable
 * {@code LinkedHashMap}) are unchanged.
 */
class FlatteningMapLookupNoStreamContractTest {

    private static Map<String, String> props(String... keyValues) {
        Map<String, String> map = new LinkedHashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            map.put(keyValues[i], keyValues[i + 1]);
        }
        return map;
    }

    private static void assertSingle(List<BlockEntry> entries, String id, Set<Integer> metas) {
        assertEquals(1, entries.size(), entries.toString());
        assertEquals(id, entries.get(0).getId().getName());
        assertEquals(metas, entries.get(0).getMetas());
    }

    @Test
    void singleMappedPropertyReturnsItsCandidates() {
        List<BlockEntry> snow = FlatteningMap.toLegacy("snow", props("layers", "3"));
        assertSingle(snow, "snow_layer", Set.of(2));
        // The single-property result is the candidate list itself,
        // mutable as before.
        snow.add(snow.get(0));
        assertEquals(2, snow.size());

        // An unmapped property alongside does not change the result.
        assertSingle(FlatteningMap.toLegacy("cocoa",
                props("custom", "x", "facing", "south")), "cocoa", Set.of(0, 4, 8));
    }

    @Test
    void mappedPropertiesIntersectInEntryOrder() {
        // facing=south admits metas {0,4,8}, age=1 admits {4,5,6,7}.
        List<BlockEntry> cocoa = FlatteningMap.toLegacy("cocoa",
                props("facing", "south", "age", "1"));
        assertSingle(cocoa, "cocoa", Set.of(4));
        // The intersected list stays unmodifiable (Stream.toList before).
        assertThrows(UnsupportedOperationException.class, () -> cocoa.add(cocoa.get(0)));
        assertSingle(FlatteningMap.toLegacy("cocoa",
                props("age", "1", "facing", "south")), "cocoa", Set.of(4));

        // lit=true is lit_furnace with no metas; facing=north is
        // furnace/lit_furnace at meta 2. Either order narrows to
        // lit_furnace meta 2.
        assertSingle(FlatteningMap.toLegacy("furnace",
                props("lit", "true", "facing", "north")), "lit_furnace", Set.of(2));
        assertSingle(FlatteningMap.toLegacy("furnace",
                props("facing", "north", "lit", "true")), "lit_furnace", Set.of(2));

        // Three mapped properties fold left to right: bottle bits
        // 0 and 1 set, bit 2 clear, below meta 8, is meta 3 only.
        assertSingle(FlatteningMap.toLegacy("brewing_stand", props(
                "has_bottle_0", "true", "has_bottle_1", "true",
                "has_bottle_2", "false")), "brewing_stand", Set.of(3));

        // Comma alternates still union before intersecting, in
        // alternate order: facing south {0,4,8} then north {2,6,10},
        // each narrowed by age=0 {0,1,2,3}.
        List<BlockEntry> alternates = FlatteningMap.toLegacy("cocoa",
                props("facing", "south,north", "age", "0"));
        assertEquals(2, alternates.size(), alternates.toString());
        assertEquals(Set.of(0), alternates.get(0).getMetas());
        assertEquals(Set.of(2), alternates.get(1).getMetas());
    }

    @Test
    void noMappedPropertyFallsBackToTheNameLevelList() {
        List<BlockEntry> nameLevel = FlatteningMap.toLegacy("grass_block");
        assertSame(nameLevel, FlatteningMap.toLegacy("grass_block", null));
        assertSame(nameLevel, FlatteningMap.toLegacy("grass_block", Map.of()));
        assertSame(nameLevel,
                FlatteningMap.toLegacy("grass_block", props("custom", "val")));
        assertNull(FlatteningMap.toLegacy("nonexistent_mod_block_xyz",
                props("custom", "val")));
    }

    @Test
    void unmappedPropertiesKeepIdentityOrderAndMutability() {
        assertNull(FlatteningMap.getUnmappedStateProperties("cocoa", null));
        Map<String, String> empty = new LinkedHashMap<>();
        assertSame(empty, FlatteningMap.getUnmappedStateProperties("cocoa", empty));

        Map<String, String> allUnmapped = props("custom1", "a", "custom2", "b");
        assertSame(allUnmapped,
                FlatteningMap.getUnmappedStateProperties("cocoa", allUnmapped));

        Map<String, String> allMapped = props("facing", "south", "age", "1");
        Map<String, String> none =
                FlatteningMap.getUnmappedStateProperties("cocoa", allMapped);
        assertTrue(none.isEmpty());
        assertThrows(UnsupportedOperationException.class, () -> none.put("x", "y"));

        Map<String, String> partial = FlatteningMap.getUnmappedStateProperties("cocoa",
                props("custom1", "a", "facing", "south", "custom2", "b", "age", "1"));
        assertEquals(List.of("custom1", "custom2"), new ArrayList<>(partial.keySet()));
        assertEquals("a", partial.get("custom1"));
        assertEquals("b", partial.get("custom2"));
        partial.put("custom3", "c");
        assertEquals(3, partial.size());
    }

    @Test
    void nullPropertyValueStillThrows() {
        Map<String, String> withNull = new HashMap<>();
        withNull.put("facing", null);
        assertThrows(NullPointerException.class,
                () -> FlatteningMap.toLegacy("cocoa", withNull));
        assertThrows(NullPointerException.class,
                () -> FlatteningMap.getUnmappedStateProperties("cocoa", withNull));
    }
}
