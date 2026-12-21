package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Known CIT keys in any case: {@code TYPE=armor}, {@code ITEMS=},
 * {@code TEXTURE=}, {@code TEXTURE.<material>_layer_1=},
 * {@code NBT.<path>=}, {@code DAMAGE=}, {@code WEIGHT=} and
 * {@code HAND=} name the same keys their canonical spellings do
 * (the {@code type}/{@code hand} values and layer-sheet names
 * already fold case), instead of refusing as {@code type=item} or
 * an unknown key. The exact canonical spelling wins when both
 * ship; the {@code nbt.} path keeps its case, unknown keys and
 * {@code MODEL=} still refuse, and the {@code author}/
 * {@code comment} metadata exemption stays exact-case (#2755).
 */
class CitUppercaseKeysContractTest {

    private static McPatcherProperties props(String text) {
        return McPatcherProperties.parse(text);
    }

    @Test
    void uppercaseKeysInstallAndParse() {
        String text = "TYPE=armor\n"
                + "ITEMS=minecraft:diamond_chestplate\n"
                + "TEXTURE=diamond\n"
                + "TEXTURE.diamond_layer_1=custom_top\n"
                + "NBT.display.Name=Foo\n"
                + "DAMAGE=0-10\nSTACKSIZE=1\nWEIGHT=3\nHAND=any\n"
                + "ENCHANTMENTIDS=16\nENCHANTMENTLEVELS=2\n";
        assertNull(CitRule.refusal(props(text)));
        CitRule rule = CitRule.parse(props(text), "rule.properties");
        assertEquals(CitRule.Type.ARMOR, rule.type());
        assertEquals(List.of("minecraft:diamond_chestplate"), rule.items());
        assertEquals(List.of("minecraft:diamond_chestplate"),
                CitRule.itemsTokens(props(text)));
        assertEquals("diamond", rule.texture());
        assertEquals(Map.of("diamond_layer_1", "custom_top"), rule.layerTextures());
        assertEquals(Map.of("display.Name", "Foo"), rule.nbt());
        assertEquals(3, rule.weight());
        assertEquals(List.of(16), rule.enchantmentIds());
    }

    @Test
    void exactCanonicalSpellingWinsWhenBothShip() {
        String text = "TYPE=item\ntype=armor\n"
                + "ITEMS=minecraft:iron_chestplate\n"
                + "items=minecraft:diamond_chestplate\n"
                + "texture=diamond\nWEIGHT=9\nweight=3\n";
        assertNull(CitRule.refusal(props(text)));
        CitRule rule = CitRule.parse(props(text), "rule.properties");
        assertEquals(CitRule.Type.ARMOR, rule.type());
        assertEquals(List.of("minecraft:diamond_chestplate"), rule.items());
        assertEquals(3, rule.weight());
    }

    @Test
    void unknownModelAndMetadataUppercaseStillRefuse() {
        String armor = "type=armor\nitems=minecraft:diamond_chestplate\ntexture=diamond\n";
        String unknown = CitRule.refusal(props(armor + "ENCHANTMENTID=16\n"));
        assertNotNull(unknown);
        assertTrue(unknown.contains("ENCHANTMENTID="), unknown);
        String model = CitRule.refusal(props(armor + "MODEL=custom\n"));
        assertNotNull(model);
        assertTrue(model.contains("model="), model);
        String metadata = CitRule.refusal(props(armor + "Author=x\n"));
        assertNotNull(metadata);
        assertTrue(metadata.contains("Author="), metadata);
        String components = CitRule.refusal(props(armor + "COMPONENTS.foo=bar\n"));
        assertNotNull(components);
        assertTrue(components.contains("COMPONENTS.foo"), components);
    }
}
