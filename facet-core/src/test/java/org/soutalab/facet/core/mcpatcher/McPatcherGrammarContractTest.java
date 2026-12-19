package org.soutalab.facet.core.mcpatcher;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins the MCPatcher grammar seat (q-facet-v041-0009): the properties
 * lexical layer, tile ranges, CTM/CIT rule parsing and the deterministic
 * weighted-random picker. Grammar only — no atlas, no live stack.
 */
class McPatcherGrammarContractTest {

    @Test
    void propertiesParseSeparatorsCommentsAndDuplicates() {
        McPatcherProperties p = McPatcherProperties.parse(
                "# comment\n! also a comment\nmethod=ctm\nconnect: block\nfaces all\nbare\nmethod=random\n");
        assertEquals("random", p.get("method"), "later duplicate wins for single reads");
        assertEquals(List.of("ctm", "random"), p.getAll("method"), "all duplicates stay reachable");
        assertEquals("block", p.get("connect"), "colon separates");
        assertEquals("all", p.get("faces"), "whitespace separates");
        assertEquals("", p.get("bare"), "bare key reads empty");
        assertFalse(p.contains("missing"));
    }

    @Test
    void everyTokenOfAnInvertedBiomeListIsExcluded() {
        for (String spelling : new String[] {"!jungle !deep_ocean", "!jungle deep_ocean", "!Jungle !DeepOcean"}) {
            CtmRule r = CtmRule.parse(McPatcherProperties.parse(
                    "method=ctm\ntiles=0-46\nbiomes=" + spelling + "\n"), "x");
            assertFalse(CtmResolver.biomeMatches(r, "minecraft:jungle"), spelling);
            assertFalse(CtmResolver.biomeMatches(r, "minecraft:deep_ocean"), spelling);
            assertTrue(CtmResolver.biomeMatches(r, "minecraft:plains"), spelling);
        }
    }

    @Test
    void propertiesContinuationAndEscapes() {
        McPatcherProperties p = McPatcherProperties.parse("tiles=0-3 \\\n 4-6\nname=a\\tb\n");
        assertEquals(List.of("0-3", "4-6"), p.tokens("tiles"), "backslash joins the next line");
        assertEquals("a\tb", p.get("name"));
    }

    @Test
    void propertiesUtf8BomDoesNotCorruptFirstKey() {
        // Windows editors / PowerShell utf8 write a BOM; the first key
        // (often method=/type=) must survive or the whole rule is dropped.
        McPatcherProperties p = McPatcherProperties.parse("\uFEFFmethod=ctm\ntiles=0-3\n");
        assertEquals("ctm", p.get("method"), "BOM-prefixed first key parses");
        assertEquals(List.of("0-3"), p.getAll("tiles"));
        assertEquals(CtmRule.Method.CTM,
                CtmRule.parse(p, "ctm/bom.properties").method(),
                "BOM CTM rule is not dropped as missing-method");
        // BOM before a leading comment still comments, next key intact.
        assertEquals("ctm",
                McPatcherProperties.parse("\uFEFF# comment\nmethod=ctm\n").get("method"));
        // BOM-only and empty input parse to no keys, without error.
        assertFalse(McPatcherProperties.parse("\uFEFF").contains("method"));
        assertFalse(McPatcherProperties.parse("").contains("method"));
        // Non-BOM input unchanged.
        assertEquals("ctm", McPatcherProperties.parse("method=ctm\n").get("method"));
    }

    @Test
    void tileRangeExpandsRangesAndKeepsSkipSlots() {
        assertEquals(List.of(0, 1, 2, 3, TileRange.SKIP, 5),
                TileRange.expand(List.of("0-3", "<skip>", "5")));
        assertEquals(List.of(3, 2, 1), TileRange.expand(List.of("3-1")), "descending ranges keep order");
    }

    @Test
    void ctmRuleParsesTheGrammarFields() {
        CtmRule r = CtmRule.parse(McPatcherProperties.parse(
                "method=random\ntiles=0-3 <null> 7\nweights=5 1 1 1 1 1\nconnect=tile\n"
                        + "matchTiles=grass_side\nfaces=north south\nminHeight=10\nmaxHeight=64\n"),
                "ctm/test.properties");
        assertEquals(CtmRule.Method.RANDOM, r.method());
        assertEquals(CtmRule.Connect.TILE, r.connect());
        assertEquals(List.of(0, 1, 2, 3, TileRange.SKIP, 7), r.tiles());
        assertEquals(List.of("grass_side"), r.matchTiles());
        assertTrue(r.heightMatches(10));
        assertFalse(r.heightMatches(9));
        assertFalse(r.heightMatches(65));
    }

    @Test
    void ctmDefaultsAreTheGrammarDefaults() {
        CtmRule r = CtmRule.parse(McPatcherProperties.parse("method=ctm\ntiles=0\n"), "x");
        assertEquals(CtmRule.Method.CTM, r.method());
        assertEquals(CtmRule.Connect.BLOCK, r.connect(), "absent connect defaults to block");
        // method= is required and an unknown connect= must not broaden:
        // both parse as UNKNOWN, which the scanner refuses.
        assertEquals(CtmRule.Method.UNKNOWN,
                CtmRule.parse(McPatcherProperties.parse("tiles=0-46\n"), "x").method(),
                "missing method does not default to ctm");
        assertEquals(CtmRule.Method.UNKNOWN,
                CtmRule.parse(McPatcherProperties.parse("method=\ntiles=0-46\n"), "x").method(),
                "blank method does not default to ctm");
        assertEquals(CtmRule.Connect.UNKNOWN,
                CtmRule.parse(McPatcherProperties.parse(
                        "method=ctm\ntiles=0-46\nconnect=statee\n"), "x").connect(),
                "unknown connect does not default to block");
        assertEquals(CtmRule.Connect.UNKNOWN,
                CtmRule.parse(McPatcherProperties.parse(
                        "method=ctm\ntiles=0-46\nconnect=\n"), "x").connect(),
                "blank connect does not default to block");
    }

    @Test
    void ctmBiomeSpellingsCanonicalizeAgainstRegistryId() {
        // The query biome is the registry id the scanner captures; pack
        // legacy spellings must match it (Random Entities #2142 pattern).
        for (String packSpelling : List.of(
                "ExtremeHills", "extreme_hills", "minecraft:extreme_hills",
                "minecraft:ExtremeHills", "Extreme-Hills", "EXTREMEHILLS")) {
            CtmRule r = CtmRule.parse(McPatcherProperties.parse(
                    "method=ctm\ntiles=0-46\nbiomes=" + packSpelling + "\n"), "x");
            assertTrue(CtmResolver.biomeMatches(r, "minecraft:extreme_hills"), packSpelling);
            assertTrue(CtmResolver.biomeMatches(r, "extreme_hills"), packSpelling);
            assertFalse(CtmResolver.biomeMatches(r, "minecraft:plains"), packSpelling);
            assertFalse(CtmResolver.biomeMatches(r, null), packSpelling);
        }
        // Whole-list inversion canonicalizes the excluded spellings too.
        CtmRule inverted = CtmRule.parse(McPatcherProperties.parse(
                "method=ctm\ntiles=0-46\nbiomes=!ExtremeHills Desert\n"), "x");
        assertFalse(CtmResolver.biomeMatches(inverted, "minecraft:extreme_hills"));
        assertFalse(CtmResolver.biomeMatches(inverted, "minecraft:desert"));
        assertTrue(CtmResolver.biomeMatches(inverted, "minecraft:plains"));
        // No biomes= restriction matches anywhere; a separator-only entry
        // canonicalizes to empty and matches nothing.
        CtmRule unrestricted = CtmRule.parse(McPatcherProperties.parse(
                "method=ctm\ntiles=0-46\n"), "x");
        assertTrue(CtmResolver.biomeMatches(unrestricted, "minecraft:plains"));
        assertTrue(CtmResolver.biomeMatches(unrestricted, null));
        CtmRule empty = CtmRule.parse(McPatcherProperties.parse(
                "method=ctm\ntiles=0-46\nbiomes=_\n"), "x");
        assertFalse(CtmResolver.biomeMatches(empty, "minecraft:plains"));
        assertFalse(CtmResolver.biomeMatches(empty, "_"));
    }

    @Test
    void shortWeightsListPadsWithAverageOfDefined() {
        // The grammar expands a short weights= list with the average of
        // the defined weights, not 1: trailing tiles keep their share.
        CtmRule r = CtmRule.parse(McPatcherProperties.parse(
                "method=random\ntiles=0-3\nweights=10 2\n"), "x");
        assertArrayEquals(new int[]{10, 2, 6, 6}, r.weights());
        assertArrayEquals(new int[]{7, 7, 7}, TileRange.weights(List.of("7"), 3),
                "a single defined weight is its own average");
        assertArrayEquals(new int[]{10, 1, 5}, TileRange.weights(List.of("10", "1"), 3),
                "the average is integer division");
        assertArrayEquals(new int[]{1, 1, 1}, TileRange.weights(List.of(), 3),
                "an absent list stays all 1s");
        assertArrayEquals(new int[]{5, 1}, TileRange.weights(List.of("5", "1", "99"), 2),
                "extra weights are ignored");
    }

    @Test
    void weightedPickerIsStableAndHonoursWeights() {
        int[] w = {1, 3};
        int first = WeightedRandomPicker.pickForPosition(w, 10, 64, -3, 2, 42L);
        assertEquals(first, WeightedRandomPicker.pickForPosition(w, 10, 64, -3, 2, 42L),
                "same position picks the same slot every time");
        assertEquals(-1, WeightedRandomPicker.pick(new int[]{0, 0}, 7L), "all-zero weights pick nothing");
        assertEquals(1, WeightedRandomPicker.pick(new int[]{0, 5}, 123L), "zero-weight slots are never picked");
        // Slot shares converge to the weights over many positions.
        int[] counts = new int[2];
        for (int x = 0; x < 4000; x++) {
            counts[WeightedRandomPicker.pickForPosition(w, x, 0, 0, 0, 1L)]++;
        }
        assertTrue(counts[1] > counts[0] * 2, "weight 3 dominates weight 1: " + counts[0] + "/" + counts[1]);
    }

    @Test
    void citRuleParsesConditionsAndNbt() {
        CitRule r = CitRule.parse(McPatcherProperties.parse(
                "type=armor\nitems=minecraft:diamond_chestplate\ntexture=diamond_layer_1\n"
                        + "damage=10-90\ndamagePercentage=true\nstackSize=2-\n"
                        + "enchantmentIDs=0 16\nenchantmentLevels=1-3\nweight=7\n"
                        + "nbt.display.Name=ipattern:*Excalibur*\n"), "cit/test.properties");
        assertEquals(CitRule.Type.ARMOR, r.type());
        assertEquals(List.of("minecraft:diamond_chestplate"), r.items());
        assertTrue(r.damageMatches(10));
        assertFalse(r.damageMatches(9));
        assertTrue(r.damagePercent());
        assertTrue(r.stackMatches(64), "open-ended stack range has no ceiling");
        assertEquals(List.of(0, 16), r.enchantmentIds());
        assertEquals(List.of(1, 2, 3), r.enchantmentLevels());
        assertEquals("ipattern:*Excalibur*", r.nbt().get("display.Name"));
        assertEquals(7, r.weight());
    }
}
