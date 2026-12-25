package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * The registry-name shape checks behind {@code items=} tokens and modded
 * enchantment names scan the token in place instead of compiling the
 * {@code [a-z0-9_.-]+} / {@code [a-z0-9_./-]+} / {@code .*[a-z0-9].*}
 * regexes on every token at pack scan. The grammar is the regexes'
 * exactly, including the one asymmetry between the seats: an item token
 * needs a letter or digit in each part, a modded enchantment name does
 * not ({@code ___:---} installed before the scan and still does — the
 * seat removes regex compiles, it does not narrow the grammar).
 */
class CitRegistryNameShapeScanContractTest {

    private static final String ARMOR =
            "type=armor\nitems=minecraft:diamond_chestplate\ntexture=diamond\n";

    private static String itemsRefusal(String items) {
        return CitRule.refusal(McPatcherProperties.parse(
                "type=armor\nitems=" + items + "\ntexture=diamond\n"));
    }

    @Test
    void itemTokensKeepTheRegexGrammar() {
        for (String good : List.of(
                "a/b", "_a-1.x", "mod-1.x_y:path-2.z/w", "mod:_a",
                "Minecraft:Diamond_Chestplate")) {
            assertNull(itemsRefusal(good), good);
        }
        for (String bad : List.of(
                // No letter or digit in a part.
                "___", "-.-", "___:path", "mod:___", "mod:-.-",
                // Slash is a path character, never a namespace one.
                "a/b:c",
                // Empty parts, a second colon, characters outside the class.
                ":path", "mod:", "mod:a:b", "mod:a!b", "a!b")) {
            assertNotNull(itemsRefusal(bad), bad);
        }
    }

    @Test
    void moddedEnchantmentNamesKeepTheWiderGrammar() {
        for (String good : List.of(
                "___:---", "mod:___", "mod:a/b", "mod-1.x:path-2")) {
            McPatcherProperties props =
                    McPatcherProperties.parse(ARMOR + "enchantments=" + good + "\n");
            assertNull(CitRule.refusal(props), good);
            assertEquals(Map.of(good, 0),
                    CitRule.parse(props, "r").enchantmentNameLevels(), good);
        }
        for (String bad : List.of(
                "a/b:c", "minecraft:warding", "mod:", ":warding",
                "mod:a:b", "mod:a!b")) {
            assertNotNull(CitRule.refusal(
                    McPatcherProperties.parse(ARMOR + "enchantments=" + bad + "\n")), bad);
        }
    }
}
