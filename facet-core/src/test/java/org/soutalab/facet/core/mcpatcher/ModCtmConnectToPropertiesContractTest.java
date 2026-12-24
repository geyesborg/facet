package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

/**
 * {@code ConnectTo}'s predicate table is a deep copy: the compact constructor
 * used to {@code Map.copyOf} only the outer map, leaving each property's
 * value set a mutable alias of the source (and writable through the record
 * accessor), and discarding the order the table was built in. The terrain
 * route keys its per-{@code Joins} match cache on this record's equality, so
 * a set mutated after construction also moved the hash under that cache.
 */
class ModCtmConnectToPropertiesContractTest {

    private static Map<String, Set<String>> table() {
        Map<String, Set<String>> properties = new LinkedHashMap<>();
        properties.put("variation", new LinkedHashSet<>(List.of("2", "0", "1")));
        properties.put("facing", new LinkedHashSet<>(List.of("north")));
        properties.put("waterlogged", new LinkedHashSet<>());
        return properties;
    }

    @Test
    void builtOrderAndValuesSurviveTheCopy() {
        ModCtmTexture.ConnectTo entry =
                new ModCtmTexture.ConnectTo("minecraft:stone", table());

        assertEquals("minecraft:stone", entry.block());
        assertEquals(List.of("variation", "facing", "waterlogged"),
                new ArrayList<>(entry.properties().keySet()));
        assertEquals(List.of("2", "0", "1"),
                new ArrayList<>(entry.properties().get("variation")));
        assertEquals(Set.of("north"), entry.properties().get("facing"));
        assertTrue(entry.properties().get("waterlogged").isEmpty());
        // The matching read the terrain route makes, per property.
        assertTrue(entry.properties().get("variation").contains("0"));
        assertFalse(entry.properties().get("variation").contains("3"));
        assertFalse(entry.properties().get("facing").contains("south"));
    }

    @Test
    void sourceMutationAfterConstructionDoesNotReachTheRecord() {
        Map<String, Set<String>> source = table();
        ModCtmTexture.ConnectTo entry =
                new ModCtmTexture.ConnectTo("minecraft:stone", source);
        int hashBefore = entry.hashCode();

        source.get("variation").add("3");
        source.get("variation").remove("0");
        source.get("facing").clear();
        source.put("half", new LinkedHashSet<>(List.of("top")));
        source.remove("waterlogged");

        assertEquals(Set.of("2", "0", "1"), entry.properties().get("variation"));
        assertEquals(Set.of("north"), entry.properties().get("facing"));
        assertTrue(entry.properties().containsKey("waterlogged"));
        assertFalse(entry.properties().containsKey("half"));
        assertEquals(hashBefore, entry.hashCode());
        assertEquals(new ModCtmTexture.ConnectTo("minecraft:stone", table()), entry);
    }

    @Test
    void accessorMutationIsRefusedAtBothLevels() {
        ModCtmTexture.ConnectTo entry =
                new ModCtmTexture.ConnectTo("minecraft:stone", table());

        assertThrows(UnsupportedOperationException.class,
                () -> entry.properties().put("half", Set.of("top")));
        assertThrows(UnsupportedOperationException.class,
                () -> entry.properties().remove("facing"));
        assertThrows(UnsupportedOperationException.class,
                () -> entry.properties().clear());
        assertThrows(UnsupportedOperationException.class,
                () -> entry.properties().get("variation").add("3"));
        assertThrows(UnsupportedOperationException.class,
                () -> entry.properties().get("variation").remove("0"));
        assertThrows(UnsupportedOperationException.class,
                () -> entry.properties().get("variation").clear());
        assertEquals(Set.of("2", "0", "1"), entry.properties().get("variation"));
    }

    @Test
    void emptyTableAndNullRefusalsMatchMapCopyOf() {
        ModCtmTexture.ConnectTo bare =
                new ModCtmTexture.ConnectTo("minecraft:glass", Map.of());
        assertTrue(bare.properties().isEmpty());
        assertThrows(UnsupportedOperationException.class,
                () -> bare.properties().put("facing", Set.of("north")));

        assertThrows(NullPointerException.class,
                () -> new ModCtmTexture.ConnectTo("minecraft:stone", null));
        Map<String, Set<String>> nullName = new LinkedHashMap<>();
        nullName.put(null, Set.of("0"));
        assertThrows(NullPointerException.class,
                () -> new ModCtmTexture.ConnectTo("minecraft:stone", nullName));
        Map<String, Set<String>> nullValues = new LinkedHashMap<>();
        nullValues.put("variation", null);
        assertThrows(NullPointerException.class,
                () -> new ModCtmTexture.ConnectTo("minecraft:stone", nullValues));
    }
}
