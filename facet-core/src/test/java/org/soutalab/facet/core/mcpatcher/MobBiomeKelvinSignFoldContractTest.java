package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Biome canonicalisation lowercases ASCII only: {@code
 * Character.toLowerCase} also folds the Kelvin sign (U+212A) to
 * {@code k}, so a {@code biomes.1} token spelled with it landed as
 * the plain biome instead of staying a differing name like other
 * Unicode spellings.
 */
class MobBiomeKelvinSignFoldContractTest {

    private static MobRuleList.Entry entry(String biomes) {
        MobRuleList rules = MobRuleList.parse(McPatcherProperties.parse(
                "skins.1=1 2\nbiomes.1=" + biomes + "\n"));
        return rules.entries().get(0);
    }

    @Test
    void kelvinSignBiomeStaysADifferingName() {
        assertFalse(entry("dar\u212Aforest").matchesBiome("minecraft:dark_forest"));
        assertFalse(entry("dar\u212Aforest").matchesBiome("darkforest"));
        // An inverted Kelvin-sign list excludes nothing real either.
        assertTrue(entry("!dar\u212Aforest").matchesBiome("minecraft:dark_forest"));
        assertEquals("dar\u212Aforest", MobRuleList.normalizeBiome("dar\u212Aforest"));
    }

    @Test
    void plainBiomeSpellingsAreUnchanged() {
        assertTrue(entry("dark_forest").matchesBiome("minecraft:dark_forest"));
        assertTrue(entry("DarkForest").matchesBiome("minecraft:dark_forest"));
        assertTrue(entry("ExtremeHills").matchesBiome("minecraft:extreme_hills"));
        assertTrue(entry("!desert").matchesBiome("minecraft:plains"));
        assertFalse(entry("!desert").matchesBiome("minecraft:desert"));
        assertFalse(entry("plains").matchesBiome("minecraft:desert"));
        assertEquals("extremehills", MobRuleList.normalizeBiome("Extreme Hills"));
        assertEquals("", MobRuleList.normalizeBiome(null));
    }
}
