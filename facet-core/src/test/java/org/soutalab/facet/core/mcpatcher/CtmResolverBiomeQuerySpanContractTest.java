package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * {@code biomeMatches} compared every {@code biomes=} token against
 * the wanted biome by re-finding that biome's canonical window (its
 * namespace colon, and any props colon after it) inside every
 * per-token comparison, after already finding it once for the
 * empty-name check. The window is now found once in
 * {@code biomeMatches} and handed to each comparison. The oracle is
 * the old canonical-string ruling, so no spelling may change sides;
 * the span form is called directly with hand-computed windows, which
 * the original code has no entry point for.
 */
class CtmResolverBiomeQuerySpanContractTest {

    private static String oracle(String s) {
        return MobRuleList.normalizeBiome(ScannedCtmRule.bareName(s));
    }

    @Test
    void spanFormMatchesTheOldCanonicalStrings() {
        // biome, its canonical window start, its canonical window end.
        Object[][] biomes = {
                {"minecraft:extreme_hills", 10, 23},
                {"minecraft:extreme_hills:props", 10, 23},
                {"extreme_hills", 0, 13},
                {":jungle", 1, 7},
                {"jungle:", 7, 7},
                {"deep_ocean", 0, 10},
                {"dark\u212Aforest", 0, 11},
        };
        String[] tokens = {
                "ExtremeHills", "extreme-hills", "minecraft:ExtremeHills",
                "extreme_hills:props", "jungle", "!jungle", "DeepOcean",
                "deep ocean", "darkkforest", "dark\u212Aforest", "plains",
                "", "_", ":", "a:b:c",
        };
        for (Object[] entry : biomes) {
            String biome = (String) entry[0];
            int start = (Integer) entry[1];
            int end = (Integer) entry[2];
            for (String token : tokens) {
                assertEquals(oracle(token).equals(oracle(biome)),
                        CtmResolver.canonicalBiomeEquals(token, 0, biome, start, end),
                        token + " vs " + biome);
                assertEquals(oracle(token).equals(oracle(biome)),
                        CtmResolver.canonicalBiomeEquals("!" + token, 1, biome, start, end),
                        "!" + token + " vs " + biome);
            }
        }
    }

    @Test
    void biomeMatchesKeepsTheOldRulingsAcrossTheList() {
        CtmRule plain = CtmRule.parse(McPatcherProperties.parse(
                "method=ctm\ntiles=0-46\nbiomes=plains desert ExtremeHills jungle\n"), "x");
        assertTrue(CtmResolver.biomeMatches(plain, "minecraft:extreme_hills"));
        assertTrue(CtmResolver.biomeMatches(plain, "minecraft:plains"));
        assertFalse(CtmResolver.biomeMatches(plain, "minecraft:ocean"));
        assertFalse(CtmResolver.biomeMatches(plain, "minecraft:_"));
        assertFalse(CtmResolver.biomeMatches(plain, ":"));
        assertFalse(CtmResolver.biomeMatches(plain, null));

        CtmRule inverted = CtmRule.parse(McPatcherProperties.parse(
                "method=ctm\ntiles=0-46\nbiomes=!plains !desert !deep_ocean\n"), "x");
        assertFalse(CtmResolver.biomeMatches(inverted, "minecraft:deep_ocean"));
        assertTrue(CtmResolver.biomeMatches(inverted, "minecraft:extreme_hills"));
        // An empty canonical query matches nothing, even inverted.
        assertFalse(CtmResolver.biomeMatches(inverted, "minecraft:_"));
        assertFalse(CtmResolver.biomeMatches(inverted, null));
    }
}
