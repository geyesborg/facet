package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * {@code biomeMatches} built both canonical biome strings (a
 * {@code bareName} substring plus a {@code normalizeBiome} copy) for
 * every {@code biomes=} token of every candidate rule on every face,
 * even when nothing matched. {@code canonicalBiomeEquals} walks both
 * canonical windows in place instead: namespace and props suffix
 * skipped, ASCII whitespace/{@code _}/{@code -} dropped, ASCII case
 * folded, non-ASCII kept as-is. The oracle below is the old ruling
 * itself, so no spelling may change sides.
 */
class CtmResolverCanonicalBiomeContractTest {

    private static String oracle(String s) {
        return MobRuleList.normalizeBiome(ScannedCtmRule.bareName(s));
    }

    @Test
    void inPlaceWalkMatchesTheOldCanonicalStrings() {
        String[] spellings = {
                "ExtremeHills", "extreme_hills", "minecraft:extreme_hills",
                "minecraft:ExtremeHills", "Extreme-Hills", "EXTREMEHILLS",
                "minecraft:extreme_hills:props", "extreme_hills:props",
                ":jungle", "jungle:", ":", "", "_", "-", " ", "\t",
                "minecraft:_", "deep ocean", "deep\tocean", "deep\nocean",
                "deep\rocean", "deep\u000Bocean", "deep\focean",
                "deep_ocean", "DeepOcean", "plains", "minecraft:plains",
                "dark\u212Aforest", "darkkforest", "deep\u00A0ocean",
                "face\u017F", "faces", "m\u0131nHeight", "minheight",
                "a:b:c", "b", "a:b", "x", "jungle", "!jungle",
        };
        for (String token : spellings) {
            for (String biome : spellings) {
                assertEquals(oracle(token).equals(oracle(biome)),
                        CtmResolver.canonicalBiomeEquals(token, 0, biome),
                        token + " vs " + biome);
                assertEquals(oracle(token).equals(oracle(biome)),
                        CtmResolver.canonicalBiomeEquals("!" + token, 1, biome),
                        "!" + token + " vs " + biome);
            }
        }
    }

    @Test
    void biomeMatchesKeepsTheOldRulings() {
        CtmRule inverted = CtmRule.parse(McPatcherProperties.parse(
                "method=ctm\ntiles=0-46\nbiomes=!ExtremeHills !deep_ocean\n"), "x");
        assertFalse(CtmResolver.biomeMatches(inverted, "minecraft:extreme_hills"));
        assertFalse(CtmResolver.biomeMatches(inverted, "minecraft:deep_ocean"));
        assertTrue(CtmResolver.biomeMatches(inverted, "minecraft:plains"));
        // A query whose canonical name is empty matches nothing, even
        // against an inverted list.
        assertFalse(CtmResolver.biomeMatches(inverted, "_"));
        assertFalse(CtmResolver.biomeMatches(inverted, "minecraft:_"));
        assertFalse(CtmResolver.biomeMatches(inverted, ":"));
        assertFalse(CtmResolver.biomeMatches(inverted, null));

        CtmRule plain = CtmRule.parse(McPatcherProperties.parse(
                "method=ctm\ntiles=0-46\nbiomes=ExtremeHills\n"), "x");
        assertTrue(CtmResolver.biomeMatches(plain, "minecraft:extreme_hills"));
        assertFalse(CtmResolver.biomeMatches(plain, "minecraft:plains"));
    }
}
