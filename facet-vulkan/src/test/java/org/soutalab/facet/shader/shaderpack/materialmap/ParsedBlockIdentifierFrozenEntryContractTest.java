package org.soutalab.facet.shader.shaderpack.materialmap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

/**
 * {@code ParsedBlockIdentifier} froze its metas/state/NBT tables at
 * construction but never checked what froze in: a null id passed
 * through, null tables died unnamed in the freeze copies, and a null
 * meta, a null/empty state key or value, or a null/empty NBT key froze
 * in as a predicate no block can match. It now refuses them by name
 * where the tables freeze, as {@code BlockEntry} and {@code TagEntry}
 * already do; a null NBT value stays allowed, as the bare
 * {@code nbt.<path>} predicate stores it deliberately.
 */
class ParsedBlockIdentifierFrozenEntryContractTest {

    private static final NamespacedId STONE = new NamespacedId("minecraft", "stone");

    @Test
    void nullIdAndNullTablesAreRefusedByName() {
        NullPointerException noId = assertThrows(NullPointerException.class,
                () -> new PropertiesTokenizer.ParsedBlockIdentifier(
                        null, Set.of(), Map.of(), Map.of()));
        assertTrue(noId.getMessage().contains("needs an identifier"), noId.getMessage());

        NullPointerException noMetas = assertThrows(NullPointerException.class,
                () -> new PropertiesTokenizer.ParsedBlockIdentifier(
                        STONE, null, Map.of(), Map.of()));
        assertTrue(noMetas.getMessage().contains("needs a meta table"), noMetas.getMessage());

        NullPointerException noState = assertThrows(NullPointerException.class,
                () -> new PropertiesTokenizer.ParsedBlockIdentifier(
                        STONE, Set.of(), null, Map.of()));
        assertTrue(noState.getMessage().contains("needs a state property table"),
                noState.getMessage());

        NullPointerException noNbt = assertThrows(NullPointerException.class,
                () -> new PropertiesTokenizer.ParsedBlockIdentifier(
                        STONE, Set.of(), Map.of(), null));
        assertTrue(noNbt.getMessage().contains("needs an NBT property table"),
                noNbt.getMessage());
    }

    @Test
    void unmatchableEntriesAreRefusedByName() {
        Set<Integer> metas = new LinkedHashSet<>(List.of(1));
        metas.add(null);
        IllegalArgumentException nullMeta = assertThrows(IllegalArgumentException.class,
                () -> new PropertiesTokenizer.ParsedBlockIdentifier(
                        STONE, metas, Map.of(), Map.of()));
        assertTrue(nullMeta.getMessage().contains("meta needs a value"),
                nullMeta.getMessage());

        for (Map<String, String> state : List.<Map<String, String>>of(
                Collections.singletonMap(null, "north"),
                Map.of("", "north"),
                Collections.singletonMap("facing", null),
                Map.of("facing", ""))) {
            IllegalArgumentException badState = assertThrows(IllegalArgumentException.class,
                    () -> new PropertiesTokenizer.ParsedBlockIdentifier(
                            STONE, Set.of(), state, Map.of()));
            assertTrue(badState.getMessage().contains("state property needs"),
                    badState.getMessage());
        }

        for (Map<String, PropertiesTokenizer.NbtValue> nbt : List.<Map<String, PropertiesTokenizer.NbtValue>>of(
                Collections.singletonMap(null, null),
                Collections.singletonMap("", null))) {
            IllegalArgumentException badNbt = assertThrows(IllegalArgumentException.class,
                    () -> new PropertiesTokenizer.ParsedBlockIdentifier(
                            STONE, Set.of(), Map.of(), nbt));
            assertTrue(badNbt.getMessage().contains("NBT property needs a non-empty key"),
                    badNbt.getMessage());
        }
    }

    @Test
    void genuineEntriesStillFreezeInOrder() {
        Set<Integer> metas = new LinkedHashSet<>(List.of(3, 1));
        Map<String, String> state = new LinkedHashMap<>();
        state.put("variant", "granite");
        state.put("facing", "north");
        Map<String, PropertiesTokenizer.NbtValue> nbt = new LinkedHashMap<>();
        nbt.put("nbt.display.Name", new PropertiesTokenizer.NbtValue("foo", false));
        nbt.put("nbt.Enchantments", null);

        PropertiesTokenizer.ParsedBlockIdentifier parsed =
                new PropertiesTokenizer.ParsedBlockIdentifier(STONE, metas, state, nbt);

        assertEquals(STONE, parsed.id());
        assertEquals(List.of(3, 1), List.copyOf(parsed.metas()));
        assertEquals(List.of("variant", "facing"), List.copyOf(parsed.stateProperties().keySet()));
        assertEquals(List.of("nbt.display.Name", "nbt.Enchantments"),
                List.copyOf(parsed.nbtProperties().keySet()));
        assertNull(parsed.nbtProperties().get("nbt.Enchantments"));
        assertThrows(UnsupportedOperationException.class, () -> parsed.metas().add(9));

        PropertiesTokenizer.ParsedBlockIdentifier fromParse =
                PropertiesTokenizer.parseBlockIdentifier("minecraft:stone:1:facing=north");
        assertEquals(Set.of(1), fromParse.metas());
        assertEquals(Map.of("facing", "north"), fromParse.stateProperties());
    }
}
