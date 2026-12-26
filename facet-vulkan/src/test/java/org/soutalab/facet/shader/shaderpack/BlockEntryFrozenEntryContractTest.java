package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.shaderpack.materialmap.BlockEntry;
import org.soutalab.facet.shader.shaderpack.materialmap.NamespacedId;
import org.soutalab.facet.shader.shaderpack.materialmap.PropertiesTokenizer;

/**
 * {@code BlockEntry} froze its metas and NBT tables at construction but
 * only checked the state property entries: a null id or null meta froze
 * in unchecked (a key/value nothing can match), a null/empty NBT key
 * froze in as a predicate no tag path can match, and null metas/NBT
 * tables died unnamed in the freeze copies. The constructor now refuses
 * those by name, as {@code TagEntry} already refuses a null id. A null
 * NBT value (the bare {@code nbt.<path>} predicate) and well-formed or
 * empty tables answer exactly as before.
 */
class BlockEntryFrozenEntryContractTest {

    private static final NamespacedId STONE = new NamespacedId("minecraft", "stone");

    @Test
    void nullIdIsNamed() {
        NullPointerException e = assertThrows(NullPointerException.class,
                () -> new BlockEntry(null, Collections.emptySet()));
        assertTrue(e.getMessage() != null
                && e.getMessage().contains("identifier"),
                String.valueOf(e.getMessage()));
    }

    @Test
    void nullMetaTableIsNamedAndNullMetaRefused() {
        NullPointerException e = assertThrows(NullPointerException.class,
                () -> new BlockEntry(STONE, null));
        assertTrue(e.getMessage() != null
                && e.getMessage().contains("meta table"),
                String.valueOf(e.getMessage()));

        Set<Integer> metas = new LinkedHashSet<>();
        metas.add(1);
        metas.add(null);
        IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                () -> new BlockEntry(STONE, metas));
        assertTrue(refused.getMessage().contains("meta"), refused.getMessage());
    }

    @Test
    void nullNbtTableIsNamedAndNullOrEmptyNbtKeyRefused() {
        NullPointerException e = assertThrows(NullPointerException.class,
                () -> new BlockEntry(STONE, Collections.emptySet(),
                        Collections.emptyMap(), null));
        assertTrue(e.getMessage() != null
                && e.getMessage().contains("NBT property table"),
                String.valueOf(e.getMessage()));

        Map<String, PropertiesTokenizer.NbtValue> nullKey = new LinkedHashMap<>();
        nullKey.put(null, null);
        assertThrows(IllegalArgumentException.class,
                () -> new BlockEntry(STONE, Collections.emptySet(),
                        Collections.emptyMap(), nullKey));
        assertThrows(IllegalArgumentException.class,
                () -> new BlockEntry(STONE, Collections.emptySet(),
                        Collections.emptyMap(), Map.of("", new PropertiesTokenizer.NbtValue("1", false))));
    }

    @Test
    void bareNbtPredicateAndWellFormedTablesAnswerAsBefore() {
        Map<String, PropertiesTokenizer.NbtValue> nbt = new LinkedHashMap<>();
        nbt.put("nbt.Enchantments", null);
        nbt.put("Elder", new PropertiesTokenizer.NbtValue("1", false));
        BlockEntry entry = new BlockEntry(STONE, Set.of(0, 1),
                Map.of("facing", "north"), nbt);
        assertTrue(entry.hasNbtProperties());
        assertEquals(Set.of(0, 1), entry.getMetas());
        assertEquals(nbt, entry.getNbtProperties());

        BlockEntry plain = new BlockEntry(STONE, Collections.emptySet());
        assertFalse(plain.hasNbtProperties());
        assertEquals(Map.of(), plain.getNbtProperties());

        BlockEntry parsed = BlockEntry.parse("minecraft:stone:1");
        assertEquals(Set.of(1), parsed.getMetas());
    }
}
