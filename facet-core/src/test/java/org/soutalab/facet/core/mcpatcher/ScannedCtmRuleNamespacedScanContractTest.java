package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * {@code matchesBlock}/{@code blockPropertiesMatch} materialised the
 * entry-name substring, its ASCII-lower-cased copy and any
 * {@code minecraft:} prefix, plus the candidate's canonical copy, on
 * every match check just to compare them for equality. The canonical
 * forms are now compared in place; these rulings must stay identical,
 * including the empty-namespace and bare-name defaults and the
 * Kelvin-sign/long-s/dotless-i spellings that stay differing names.
 */
class ScannedCtmRuleNamespacedScanContractTest {

    private static ScannedCtmRule rule(String... matchBlocks) {
        var ctm = new CtmRule(CtmRule.Method.FIXED, List.of(), CtmRule.Connect.BLOCK,
                List.of(), List.of(), List.of(matchBlocks), List.of(), List.of(),
                0, 255, null, "rule.properties", false, 0, false, 0, List.of(), 0);
        return new ScannedCtmRule(ctm, List.of(), 1, 1, List.of(),
                "assets/minecraft/mcpatcher/ctm/rule.properties");
    }

    @Test
    void canonicalSpellingsNameTheSameBlock() {
        assertTrue(rule("minecraft:stone").matchesBlock("minecraft:stone"));
        assertTrue(rule("Minecraft:Stone").matchesBlock("minecraft:stone"));
        assertTrue(rule("STONE").matchesBlock("minecraft:stone"));
        assertTrue(rule(":stone").matchesBlock("minecraft:stone"));
        assertTrue(rule("stone").matchesBlock(":stone"));
        assertTrue(rule("stone").matchesBlock("STONE"));
        assertTrue(rule("mod:Stone").matchesBlock("MOD:stone"));
        assertFalse(rule("minecraft:stone").matchesBlock("minecraft:dirt"));
        assertFalse(rule("mod:stone").matchesBlock("minecraft:stone"));
        assertFalse(rule("minecraft:stone").matchesBlock("stone:stone"));
    }

    @Test
    void emptyAndColonOnlyNamesKeepTheirRulings() {
        assertTrue(rule("").matchesBlock(""));
        assertTrue(rule("").matchesBlock(":"));
        assertTrue(rule("").matchesBlock("minecraft:"));
        assertTrue(rule(":").matchesBlock("MINECRAFT:"));
        assertFalse(rule("").matchesBlock("minecraft:stone"));
        // "minecraft:" as an entry names the bare block "minecraft"
        // (trailing empty segment), not the namespaced empty name.
        assertTrue(rule("minecraft:").matchesBlock("minecraft"));
        assertFalse(rule("minecraft:").matchesBlock("minecraft:"));
    }

    @Test
    void unicodeSpellingsStayDifferingNames() {
        assertFalse(rule("minecraft:bloc\u212A").matchesBlock("minecraft:block"));
        assertFalse(rule("bloc\u212A").matchesBlock("minecraft:block"));
        assertFalse(rule("minecraft:\u017Ftone").matchesBlock("minecraft:stone"));
        assertFalse(rule("minecraft:d\u0131rt").matchesBlock("minecraft:dirt"));
        assertTrue(rule("minecraft:bloc\u212A").matchesBlock("minecraft:bloc\u212A"));
    }

    @Test
    void propertyRestrictionsStayVerbatimBesideTheInPlaceNameCheck() {
        ScannedCtmRule wool = rule("Minecraft:Wool:color=white");
        assertTrue(wool.matchesBlock("minecraft:wool"));
        assertTrue(wool.blockPropertiesMatch("wool", p -> "white"));
        assertTrue(wool.blockPropertiesMatch(":wool", p -> "white"));
        assertFalse(wool.blockPropertiesMatch("minecraft:wool", p -> "blue"));
        assertFalse(wool.blockPropertiesMatch("minecraft:wool", p -> "WHITE"));
        // A block no restricted entry names is unrestricted, as before.
        assertTrue(wool.blockPropertiesMatch("minecraft:stone", p -> null));
    }

    @Test
    void malformedPropertyEntriesKeepTheirRulings() {
        // Trailing colon: the empty final segment is unreadable, so the
        // entry matches no state but still names the block.
        ScannedCtmRule trailing = rule("minecraft:wool:");
        assertTrue(trailing.matchesBlock("minecraft:wool"));
        assertFalse(trailing.blockPropertiesMatch("minecraft:wool", p -> "white"));
        // Bare name with properties: name ends at the first colon.
        ScannedCtmRule bare = rule("wool:color=white,red");
        assertTrue(bare.matchesBlock("minecraft:wool"));
        assertTrue(bare.blockPropertiesMatch("minecraft:wool", p -> "red"));
        assertFalse(bare.blockPropertiesMatch("minecraft:wool", p -> "blue"));
    }
}
