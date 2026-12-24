package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * A rule files frozen snapshots of its tables. The parse path
 * already builds frozen lists and ordered unmodifiable maps, but
 * the canonical constructor retained the caller's tables exactly
 * as handed in, so a producer keeping a list or map it passed in -
 * or a holder writing through an accessor - could move an
 * installed rule's items, ranges, enchantment conditions, layer
 * sheets or nbt conditions after the fact. Contents and order are
 * unchanged, and a {@code null} table stays {@code null}.
 */
class CitRuleFrozenTablesContractTest {

    @Test
    void producerWritesAfterConstructionDoNotMoveTheRule() {
        List<String> items = new ArrayList<>(List.of("minecraft:diamond_sword"));
        Map<String, String> layerTextures = new LinkedHashMap<>();
        layerTextures.put("zeta_layer_1", "sheet_a");
        layerTextures.put("zeta_layer_2", "sheet_b");
        List<CitRule.IntRange> damageRanges =
                new ArrayList<>(List.of(new CitRule.IntRange(0, 10)));
        List<CitRule.IntRange> stackRanges =
                new ArrayList<>(List.of(new CitRule.IntRange(1, 64)));
        List<Integer> enchantmentIds = new ArrayList<>(List.of(16));
        List<Integer> enchantmentLevels = new ArrayList<>(List.of(5));
        List<CitRule.IntRange> enchantmentIdRanges =
                new ArrayList<>(List.of(new CitRule.IntRange(16, 21)));
        List<CitRule.IntRange> enchantmentLevelRanges =
                new ArrayList<>(List.of(new CitRule.IntRange(1, 5)));
        Map<String, String> nbt = new LinkedHashMap<>();
        nbt.put("display.Name", "Excalibur");
        Map<String, Integer> enchantmentNameLevels = new LinkedHashMap<>();
        enchantmentNameLevels.put("mod:yak", 3);
        enchantmentNameLevels.put("mod:xray", 2);
        CitRule rule = new CitRule(CitRule.Type.ITEM, items, "tex", layerTextures, null,
                0, 10, false, null, 1, 64, damageRanges, stackRanges, enchantmentIds,
                enchantmentLevels, enchantmentIdRanges, enchantmentLevelRanges, nbt, 7,
                "rule.properties", enchantmentNameLevels);

        items.add("minecraft:iron_sword");
        layerTextures.put("zeta_layer_1", "moved");
        damageRanges.clear();
        stackRanges.clear();
        enchantmentIds.clear();
        enchantmentLevels.clear();
        enchantmentIdRanges.clear();
        enchantmentLevelRanges.clear();
        nbt.put("display.Name", "Moved");
        enchantmentNameLevels.put("mod:yak", 99);

        assertEquals(List.of("minecraft:diamond_sword"), rule.items());
        assertEquals(Map.of("zeta_layer_1", "sheet_a", "zeta_layer_2", "sheet_b"),
                rule.layerTextures());
        assertEquals(List.of("zeta_layer_1", "zeta_layer_2"),
                List.copyOf(rule.layerTextures().keySet()));
        assertEquals(List.of(new CitRule.IntRange(0, 10)), rule.damageRanges());
        assertEquals(List.of(new CitRule.IntRange(1, 64)), rule.stackRanges());
        assertEquals(List.of(16), rule.enchantmentIds());
        assertEquals(List.of(5), rule.enchantmentLevels());
        assertEquals(List.of(new CitRule.IntRange(16, 21)), rule.enchantmentIdRanges());
        assertEquals(List.of(new CitRule.IntRange(1, 5)),
                rule.enchantmentLevelRanges());
        assertEquals(Map.of("display.Name", "Excalibur"), rule.nbt());
        assertEquals(Map.of("mod:yak", 3, "mod:xray", 2), rule.enchantmentNameLevels());
        assertEquals(List.of("mod:yak", "mod:xray"),
                List.copyOf(rule.enchantmentNameLevels().keySet()));

        assertThrows(UnsupportedOperationException.class,
                () -> rule.items().add("x"));
        assertThrows(UnsupportedOperationException.class,
                () -> rule.layerTextures().put("x", "y"));
        assertThrows(UnsupportedOperationException.class,
                () -> rule.damageRanges().clear());
        assertThrows(UnsupportedOperationException.class,
                () -> rule.stackRanges().clear());
        assertThrows(UnsupportedOperationException.class,
                () -> rule.enchantmentIds().clear());
        assertThrows(UnsupportedOperationException.class,
                () -> rule.enchantmentLevels().clear());
        assertThrows(UnsupportedOperationException.class,
                () -> rule.enchantmentIdRanges().clear());
        assertThrows(UnsupportedOperationException.class,
                () -> rule.enchantmentLevelRanges().clear());
        assertThrows(UnsupportedOperationException.class,
                () -> rule.nbt().put("x", "y"));
        assertThrows(UnsupportedOperationException.class,
                () -> rule.enchantmentNameLevels().put("x", 1));
    }

    @Test
    void withItemsKeepsTheOtherTablesFrozenAndUnchanged() {
        List<String> items = new ArrayList<>(List.of("1234"));
        Map<String, String> nbt = new LinkedHashMap<>();
        nbt.put("k", "v");
        CitRule rule = new CitRule(CitRule.Type.ITEM, items, "tex", Map.of(), null,
                0, Integer.MAX_VALUE, false, null, 0, Integer.MAX_VALUE,
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), nbt, 0,
                "rule.properties");
        CitRule rewritten = rule.withItems(List.of("minecraft:diamond_sword"));
        nbt.put("k", "moved");
        assertEquals(List.of("minecraft:diamond_sword"), rewritten.items());
        assertEquals(Map.of("k", "v"), rewritten.nbt());
        assertThrows(UnsupportedOperationException.class,
                () -> rewritten.nbt().put("x", "y"));
        assertEquals(List.of("1234"), rule.items());
    }

    @Test
    void nullTablesStayNullAndParsedContentsAreUnchanged() {
        CitRule rule = new CitRule(CitRule.Type.ITEM, null, "tex", null, null,
                0, Integer.MAX_VALUE, false, null, 0, Integer.MAX_VALUE,
                null, null, null, null, null, null, null, 0, "rule.properties", null);
        assertNull(rule.items());
        assertNull(rule.layerTextures());
        assertNull(rule.damageRanges());
        assertNull(rule.stackRanges());
        assertNull(rule.enchantmentIds());
        assertNull(rule.enchantmentLevels());
        assertNull(rule.enchantmentIdRanges());
        assertNull(rule.enchantmentLevelRanges());
        assertNull(rule.nbt());
        assertNull(rule.enchantmentNameLevels());

        McPatcherProperties props = McPatcherProperties.parse(
                "type=armor\nitems=minecraft:diamond_chestplate minecraft:iron_chestplate\n"
                        + "texture=tex\ndamage=0-10\nstackSize=1-64\n"
                        + "enchantments=sharpness\nenchantmentLevels=5\nweight=7\n"
                        + "nbt.display.Name=Excalibur\n");
        assertNull(CitRule.refusal(props));
        CitRule parsed = CitRule.parse(props, "rule.properties");
        assertEquals(List.of("minecraft:diamond_chestplate", "minecraft:iron_chestplate"),
                parsed.items());
        assertEquals(List.of(new CitRule.IntRange(0, 10)), parsed.damageRanges());
        assertEquals(List.of(new CitRule.IntRange(1, 64)), parsed.stackRanges());
        assertEquals(List.of(16), parsed.enchantmentIds());
        assertEquals(List.of(5), parsed.enchantmentLevels());
        assertEquals(7, parsed.weight());
        assertEquals(Map.of("display.Name", "Excalibur"), parsed.nbt());
    }
}
