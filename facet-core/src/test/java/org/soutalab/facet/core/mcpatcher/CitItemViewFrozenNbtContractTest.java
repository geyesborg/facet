package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * {@code CitItemView} froze its NBT with {@code Map.copyOf}, which
 * copies only the outer map: nested compound maps and lists stayed
 * mutable aliases of the producer's tables (and reachable mutably
 * through {@code nbt()}), and the outer copy re-scrambled producer
 * order into per-run hash order. The view now deep-freezes the tree
 * in producer order at every level, eager and lazy alike; leaf
 * values, arrays included, are kept as built (the forge producer
 * clones them fresh and consumers only read them).
 */
class CitItemViewFrozenNbtContractTest {

    @SuppressWarnings("unchecked")
    private static Map<String, Object> nested(Map<String, Object> nbt, String key) {
        return (Map<String, Object>) nbt.get(key);
    }

    @SuppressWarnings("unchecked")
    private static List<Object> nestedList(Map<String, Object> nbt, String key) {
        return (List<Object>) nbt.get(key);
    }

    @Test
    void producerMutationAfterBuildDoesNotMoveTheView() {
        Map<String, Object> display = new LinkedHashMap<>();
        display.put("Name", "Excalibur");
        display.put("Lore", new ArrayList<>(List.of("one", "two")));
        Map<String, Object> nbt = new LinkedHashMap<>();
        nbt.put("display", display);
        nbt.put("lvl", 5);
        CitItemView view = new CitItemView("minecraft:diamond_sword", 0, 1561, 1,
                Map.of(), nbt, Map.of());
        int hash = view.hashCode();

        display.put("Name", "Changed");
        display.put("extra", true);
        @SuppressWarnings("unchecked")
        List<Object> lore = (List<Object>) display.get("Lore");
        lore.add("three");
        nbt.put("lvl", 99);

        assertEquals("Excalibur", nested(view.nbt(), "display").get("Name"));
        assertEquals(List.of("one", "two"),
                nestedList(nested(view.nbt(), "display"), "Lore"));
        assertEquals(5, view.nbt().get("lvl"));
        assertEquals(hash, view.hashCode());
    }

    @Test
    void nestedTablesHandedOutAreFrozen() {
        Map<String, Object> nbt = new LinkedHashMap<>();
        nbt.put("display", new LinkedHashMap<>(Map.of("Name", "Excalibur")));
        nbt.put("tags", new ArrayList<>(List.of("a")));
        CitItemView view = new CitItemView("minecraft:diamond_sword", 0, 1561, 1,
                Map.of(), nbt, Map.of());

        assertThrows(UnsupportedOperationException.class,
                () -> nested(view.nbt(), "display").put("Name", "Changed"));
        assertThrows(UnsupportedOperationException.class,
                () -> nestedList(view.nbt(), "tags").add("b"));
        assertThrows(UnsupportedOperationException.class,
                () -> view.nbt().put("lvl", 1));
    }

    @Test
    void producerOrderIsKeptAtEveryLevel() {
        Map<String, Object> inner = new LinkedHashMap<>();
        inner.put("zeta", 1);
        inner.put("alpha", 2);
        inner.put("mid", 3);
        Map<String, Object> nbt = new LinkedHashMap<>();
        nbt.put("second", inner);
        nbt.put("first", List.of("b", "a"));
        nbt.put("third", 7);
        Map<Integer, Integer> ids = new LinkedHashMap<>();
        ids.put(21, 2);
        ids.put(16, 5);
        ids.put(19, 1);
        CitItemView view = new CitItemView("minecraft:diamond_sword", 0, 1561, 1,
                ids, nbt, Map.of());

        assertEquals(List.of("second", "first", "third"),
                new ArrayList<>(view.nbt().keySet()));
        assertEquals(List.of("zeta", "alpha", "mid"),
                new ArrayList<>(nested(view.nbt(), "second").keySet()));
        assertEquals(List.of("b", "a"), nestedList(view.nbt(), "first"));
        assertEquals(List.of(21, 16, 19),
                new ArrayList<>(view.enchantments().keySet()));
    }

    @Test
    void lazyHalfFreezesTheSameWayAndLeavesAreKeptAsBuilt() {
        byte[] bytes = {1, 2, 3};
        Map<String, Object> supplied = new LinkedHashMap<>();
        Map<String, Object> inner = new LinkedHashMap<>();
        inner.put("raw", bytes);
        inner.put("absent", null);
        supplied.put("inner", inner);
        CitItemView view = CitItemView.lazy("minecraft:diamond_sword", 0, 1561, 1,
                null, () -> supplied);

        assertSame(bytes, nested(view.nbt(), "inner").get("raw"));
        assertNull(nested(view.nbt(), "inner").get("absent"));
        inner.put("raw", new byte[]{9});
        assertSame(bytes, nested(view.nbt(), "inner").get("raw"));
        assertThrows(UnsupportedOperationException.class,
                () -> nested(view.nbt(), "inner").clear());
    }

    @Test
    void outerNullsAndCyclesAreStillRefused() {
        Map<String, Object> nullValue = new LinkedHashMap<>();
        nullValue.put("lvl", null);
        assertThrows(NullPointerException.class, () -> new CitItemView(
                "minecraft:diamond_sword", 0, 1561, 1, Map.of(), nullValue, Map.of()));

        Map<String, Object> cyclic = new LinkedHashMap<>();
        cyclic.put("self", cyclic);
        assertThrows(IllegalArgumentException.class, () -> new CitItemView(
                "minecraft:diamond_sword", 0, 1561, 1, Map.of(), cyclic, Map.of()));
    }
}
