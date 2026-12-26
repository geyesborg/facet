package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * {@code MobRuleList.normalizeBiome} runs in {@code matchesBiome} on
 * every mob check and on every {@code biomes=} token at pack load. A
 * name already in canonical form (no ASCII whitespace, separator or
 * uppercase left to drop or fold) is its own normalized form, so it
 * comes back as the same immutable instance instead of a
 * StringBuilder-built copy of the same characters. The namespace
 * colon is {@code stripNamespace}'s to drop, so it stays here.
 * Anything the general path would drop or fold keeps that path's
 * result exactly, Kelvin sign included.
 */
class MobBiomeAlreadyNormalizedContractTest {

    @Test
    void alreadyNormalizedNameIsReturnedUnchanged() {
        String plains = "plains";
        assertSame(plains, MobRuleList.normalizeBiome(plains));
        String darkForest = "darkforest";
        assertSame(darkForest, MobRuleList.normalizeBiome(darkForest));
        String namespaced = "minecraft:darkforest";
        assertSame(namespaced, MobRuleList.normalizeBiome(namespaced));
        String kelvin = "dar\u212Aforest";
        assertSame(kelvin, MobRuleList.normalizeBiome(kelvin));
        String empty = "";
        assertSame(empty, MobRuleList.normalizeBiome(empty));
    }

    @Test
    void spellingsNeedingWorkKeepTheGeneralPath() {
        assertEquals("darkforest", MobRuleList.normalizeBiome("Dark Forest"));
        assertEquals("darkforest", MobRuleList.normalizeBiome("dark_forest"));
        assertEquals("minecraft:extremehills", MobRuleList.normalizeBiome("minecraft:extreme-hills"));
        assertEquals("plains", MobRuleList.normalizeBiome("PLAINS"));
        assertEquals("plains", MobRuleList.normalizeBiome(" plains "));
        assertEquals("", MobRuleList.normalizeBiome(null));
        assertEquals("", MobRuleList.normalizeBiome(" _- "));
    }

    @Test
    void biomeMatchingIsUnchanged() {
        MobRuleList rules = MobRuleList.parse(McPatcherProperties.parse(
                "skins.1=1 2\nbiomes.1=dark_forest\n"));
        MobRuleList.Entry entry = rules.entries().get(0);
        assertTrue(entry.matchesBiome("minecraft:dark_forest"));
        assertTrue(entry.matchesBiome("darkforest"));
        assertFalse(entry.matchesBiome("minecraft:desert"));
        assertFalse(entry.matchesBiome(null));
    }
}
