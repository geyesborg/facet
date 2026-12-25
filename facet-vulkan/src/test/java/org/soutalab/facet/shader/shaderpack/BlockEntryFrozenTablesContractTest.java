package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.shaderpack.materialmap.BlockEntry;
import org.soutalab.facet.shader.shaderpack.materialmap.NamespacedId;
import org.soutalab.facet.shader.shaderpack.materialmap.PropertiesTokenizer;

/**
 * {@code BlockEntry} retained the caller's metas/state/NBT tables and its
 * getters handed them straight out, and the tokenizer's
 * {@code ParsedBlockIdentifier} record did the same with the live
 * HashSet/LinkedHashMaps {@code splitBaseEntry} built - so mutating a
 * handed-out (or producer) table moved the installed entry and its
 * equals/hashCode, including entries {@code FlatteningMap} shares one
 * metas set between. Both now freeze LinkedHash copies at construction:
 * producer iteration order (state/NBT declaration order) is kept, and the
 * null value a bare {@code nbt.<path>} predicate stores survives, which
 * {@code Map.copyOf} would refuse.
 */
class BlockEntryFrozenTablesContractTest {

    @Test
    void producerMutationDoesNotMoveInstalledEntry() {
        Set<Integer> metas = new LinkedHashSet<>(List.of(3, 1, 2));
        Map<String, String> state = new LinkedHashMap<>();
        state.put("variant", "granite");
        state.put("facing", "north");
        Map<String, PropertiesTokenizer.NbtValue> nbt = new LinkedHashMap<>();
        nbt.put("nbt.display.Name", new PropertiesTokenizer.NbtValue("foo", false));
        nbt.put("nbt.Enchantments", null);
        BlockEntry entry = new BlockEntry(new NamespacedId("minecraft", "stone"),
                metas, state, nbt);
        int hash = entry.hashCode();

        metas.add(9);
        state.put("half", "top");
        nbt.clear();

        assertEquals(List.of(3, 1, 2), new ArrayList<>(entry.getMetas()));
        assertEquals(List.of("variant", "facing"),
                new ArrayList<>(entry.getStateProperties().keySet()));
        assertEquals(List.of("nbt.display.Name", "nbt.Enchantments"),
                new ArrayList<>(entry.getNbtProperties().keySet()));
        assertNull(entry.getNbtProperties().get("nbt.Enchantments"));
        assertEquals(hash, entry.hashCode());
        assertThrows(UnsupportedOperationException.class, () -> entry.getMetas().add(4));
        assertThrows(UnsupportedOperationException.class,
                () -> entry.getStateProperties().put("half", "top"));
        assertThrows(UnsupportedOperationException.class,
                () -> entry.getNbtProperties().clear());
    }

    @Test
    void parsedEntryTablesAreFrozenInDeclarationOrder() {
        BlockEntry stone = BlockEntry.parse(
                "minecraft:stone:variant=granite,facing=north,half=top");
        assertEquals(List.of("variant", "facing", "half"),
                new ArrayList<>(stone.getStateProperties().keySet()));
        assertThrows(UnsupportedOperationException.class,
                () -> stone.getStateProperties().remove("facing"));

        BlockEntry metas = BlockEntry.parse("minecraft:stone:1,2");
        assertEquals(Set.of(1, 2), metas.getMetas());
        assertThrows(UnsupportedOperationException.class, () -> metas.getMetas().clear());

        BlockEntry stick = BlockEntry.parse(
                "minecraft:stick[nbt.display.Name=foo,nbt.Enchantments]");
        assertTrue(stick.hasNbtProperties());
        assertEquals(List.of("nbt.display.Name", "nbt.Enchantments"),
                new ArrayList<>(stick.getNbtProperties().keySet()));
        assertNull(stick.getNbtProperties().get("nbt.Enchantments"));
        assertThrows(UnsupportedOperationException.class,
                () -> stick.getNbtProperties().put("nbt.x", null));
    }

    @Test
    void parsedIdentifierFreezesProducerTables() {
        Set<Integer> metas = new LinkedHashSet<>(List.of(1, 2));
        Map<String, String> state = new LinkedHashMap<>(Map.of("facing", "north"));
        Map<String, PropertiesTokenizer.NbtValue> nbt = new LinkedHashMap<>();
        nbt.put("nbt.Enchantments", null);
        PropertiesTokenizer.ParsedBlockIdentifier parsed =
                new PropertiesTokenizer.ParsedBlockIdentifier(
                        new NamespacedId("minecraft", "stone"), metas, state, nbt);

        metas.clear();
        state.clear();
        nbt.clear();

        assertEquals(Set.of(1, 2), parsed.metas());
        assertEquals(Map.of("facing", "north"), parsed.stateProperties());
        assertTrue(parsed.nbtProperties().containsKey("nbt.Enchantments"));
        assertNull(parsed.nbtProperties().get("nbt.Enchantments"));
        assertThrows(UnsupportedOperationException.class, () -> parsed.metas().add(3));
        assertThrows(UnsupportedOperationException.class,
                () -> parsed.stateProperties().clear());
        assertThrows(UnsupportedOperationException.class,
                () -> parsed.nbtProperties().clear());
    }
}
