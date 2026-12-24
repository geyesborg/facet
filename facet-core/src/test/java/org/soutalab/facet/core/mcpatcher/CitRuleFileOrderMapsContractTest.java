package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * A parsed rule's three maps iterate in the order the pack wrote
 * them. {@code McPatcherProperties.asMap()} and the {@code CitRule}
 * builders keep file order in {@code LinkedHashMap}s, but the rule
 * stored {@code Map.copyOf(...)} of each, and {@code Map.copyOf}
 * makes no iteration-order guarantee - so layer sheets, nbt
 * conditions and modded-enchantment thresholds iterated in per-run
 * order. Contents and the no-mutation contract are unchanged; a
 * repeated key keeps its first position with its last (nbt/layer)
 * or highest (enchantment threshold) value, as the builders had it.
 */
class CitRuleFileOrderMapsContractTest {

    private static CitRule rule(String text) {
        McPatcherProperties props = McPatcherProperties.parse(text);
        assertNull(CitRule.refusal(props), text);
        return CitRule.parse(props, "rule.properties");
    }

    @Test
    void nbtAndLayerSheetsKeepFileOrder() {
        StringBuilder text = new StringBuilder(
                "type=armor\nitems=minecraft:diamond_chestplate\ntexture=diamond\n");
        List<String> nbtKeys = new ArrayList<>();
        for (int i = 12; i >= 1; i--) {
            String key = "tag" + (i < 10 ? "0" : "") + i;
            nbtKeys.add(key);
            text.append("nbt.").append(key).append("=v").append(i).append('\n');
        }
        // A repeated nbt key: last value wins, first position kept.
        text.append("nbt.tag12=last\n");
        text.append("texture.zeta_layer_2_overlay=sheet_a\n");
        text.append("texture.zeta_layer_1_overlay=sheet_b\n");
        text.append("texture.zeta_layer_2=sheet_c\n");
        text.append("texture.zeta_layer_1=sheet_d\n");
        CitRule rule = rule(text.toString());
        assertEquals(nbtKeys, List.copyOf(rule.nbt().keySet()));
        assertEquals("last", rule.nbt().get("tag12"));
        assertEquals("v1", rule.nbt().get("tag01"));
        assertEquals(
                List.of("zeta_layer_2_overlay", "zeta_layer_1_overlay",
                        "zeta_layer_2", "zeta_layer_1"),
                List.copyOf(rule.layerTextures().keySet()));
        assertEquals("sheet_d", rule.layerTextures().get("zeta_layer_1"));
        assertThrows(UnsupportedOperationException.class,
                () -> rule.nbt().put("x", "y"));
        assertThrows(UnsupportedOperationException.class,
                () -> rule.layerTextures().remove("zeta_layer_1"));
    }

    @Test
    void enchantmentNameLevelsKeepListOrder() {
        CitRule rule = rule("type=armor\nitems=minecraft:diamond_chestplate\n"
                + "texture=diamond\n"
                + "enchantments=zeta:zebra mod:yak mod:xray mod:wolf mod:vole "
                + "mod:urchin mod:tiger mod:snake zeta:zebra\n"
                + "enchantmentLevels=1 2 3 4 5 6 7 8 9\n");
        assertEquals(
                List.of("zeta:zebra", "mod:yak", "mod:xray", "mod:wolf",
                        "mod:vole", "mod:urchin", "mod:tiger", "mod:snake"),
                List.copyOf(rule.enchantmentNameLevels().keySet()));
        // The repeated name keeps its first position and highest threshold.
        assertEquals(9, rule.enchantmentNameLevels().get("zeta:zebra"));
        assertEquals(2, rule.enchantmentNameLevels().get("mod:yak"));
        assertThrows(UnsupportedOperationException.class,
                () -> rule.enchantmentNameLevels().put("mod:new", 1));
    }

    @Test
    void emptyMapsStayEmpty() {
        // type=armor: it is the only supported type, so an item rule would
        // be refused before its (empty) maps could be read.
        CitRule rule = rule("type=armor\nitems=minecraft:diamond_chestplate\n"
                + "texture=diamond\n");
        assertEquals(List.of(), List.copyOf(rule.nbt().keySet()));
        assertEquals(List.of(), List.copyOf(rule.layerTextures().keySet()));
        assertEquals(List.of(),
                List.copyOf(rule.enchantmentNameLevels().keySet()));
    }
}
