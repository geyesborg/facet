package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * {@code matchesTile} materialised the sprite's canonical copy and,
 * per {@code matchTiles} entry, the .png-stripped substring, its
 * canonical copy, the namespace and path substrings, any
 * textures/-stripped substring and both namespace+path
 * concatenations on every match check just to compare them. The
 * canonical forms are now compared in place, as {@code matchesBlock}
 * already did; these rulings must stay identical, including the
 * .png/textures/ stripping, the blocks/ alternative, the
 * empty-namespace and bare-name defaults and the
 * Kelvin-sign/long-s/dotless-i spellings that stay differing names.
 */
class ScannedCtmRuleTileScanContractTest {

    private static ScannedCtmRule rule(String... matchTiles) {
        var ctm = new CtmRule(CtmRule.Method.FIXED, List.of(), CtmRule.Connect.TILE,
                List.of(), List.of(matchTiles), List.of(), List.of(), List.of(),
                0, 255, null, "rule.properties", false, 0, false, 0, List.of(), 0);
        return new ScannedCtmRule(ctm, List.of(), 1, 1, List.of(),
                "assets/minecraft/mcpatcher/ctm/rule.properties");
    }

    @Test
    void canonicalSpellingsNameTheSameTile() {
        assertTrue(rule("minecraft:stone").matchesTile("minecraft:stone"));
        assertTrue(rule("Minecraft:Stone").matchesTile("minecraft:stone"));
        assertTrue(rule("STONE").matchesTile("minecraft:stone"));
        assertTrue(rule(":stone").matchesTile("minecraft:stone"));
        assertTrue(rule("stone").matchesTile(":stone"));
        assertTrue(rule("stone").matchesTile("STONE"));
        assertTrue(rule("mod:Stone").matchesTile("MOD:stone"));
        assertTrue(rule("dirt", "stone").matchesTile("minecraft:stone"));
        assertFalse(rule("minecraft:stone").matchesTile("minecraft:dirt"));
        assertFalse(rule("mod:stone").matchesTile("minecraft:stone"));
        assertFalse(rule("minecraft:stone").matchesTile(null));
    }

    @Test
    void pngSuffixAndTexturesPrefixStripAsBefore() {
        assertTrue(rule("stone.png").matchesTile("minecraft:stone"));
        assertTrue(rule("minecraft:stone.PNG").matchesTile("minecraft:stone"));
        assertTrue(rule("stone.PnG").matchesTile("stone"));
        assertFalse(rule("stone.pngx").matchesTile("minecraft:stone"));
        assertFalse(rule("stone.apng").matchesTile("minecraft:stone"));
        assertTrue(rule("stone.apng").matchesTile("minecraft:stone.apng"));
        assertTrue(rule("minecraft:textures/stone").matchesTile("minecraft:stone"));
        assertTrue(rule("Minecraft:Textures/Stone").matchesTile("minecraft:stone"));
        assertTrue(rule("textures/stone").matchesTile("minecraft:stone"));
        assertTrue(rule(":textures/stone").matchesTile("minecraft:stone"));
        assertTrue(rule("mod:textures/stone.png").matchesTile("mod:stone"));
        assertFalse(rule("minecraft:textures2/stone").matchesTile("minecraft:stone"));
    }

    @Test
    void blocksSegmentAlternativeStays() {
        assertTrue(rule("stone").matchesTile("minecraft:blocks/stone"));
        assertTrue(rule("mod:stone").matchesTile("mod:blocks/stone"));
        assertFalse(rule("mod:stone").matchesTile("minecraft:blocks/stone"));
        assertTrue(rule("blocks/stone").matchesTile("minecraft:blocks/stone"));
        assertTrue(rule("blocks/stone").matchesTile("minecraft:blocks/blocks/stone"));
        assertTrue(rule("textures/stone").matchesTile("minecraft:blocks/stone"));
        assertTrue(rule("textures/blocks/stone").matchesTile("minecraft:blocks/stone"));
        assertFalse(rule("stone").matchesTile("minecraft:block/stone"));
    }

    @Test
    void emptyAndColonOnlyNamesKeepTheirRulings() {
        assertTrue(rule("").matchesTile(""));
        assertTrue(rule("").matchesTile(":"));
        assertTrue(rule("").matchesTile("minecraft:"));
        assertTrue(rule(":").matchesTile("MINECRAFT:"));
        assertTrue(rule(".png").matchesTile(""));
        assertTrue(rule("minecraft:").matchesTile("minecraft:"));
        assertTrue(rule("textures/").matchesTile(""));
        assertFalse(rule("").matchesTile("minecraft:stone"));
        assertTrue(rule("a:b:c").matchesTile("a:b:c"));
        assertFalse(rule("a:b:c").matchesTile("a:c"));
    }

    @Test
    void unicodeSpellingsStayDifferingNames() {
        assertFalse(rule("minecraft:bloc\u212A").matchesTile("minecraft:block"));
        assertFalse(rule("bloc\u212A").matchesTile("minecraft:block"));
        assertFalse(rule("minecraft:\u017Ftone").matchesTile("minecraft:stone"));
        assertFalse(rule("minecraft:d\u0131rt").matchesTile("minecraft:dirt"));
        assertTrue(rule("minecraft:bloc\u212A").matchesTile("minecraft:bloc\u212A"));
        // A long-s textures spelling is not the textures/ prefix.
        assertFalse(rule("minecraft:texture\u017F/stone").matchesTile("minecraft:stone"));
        assertTrue(rule("minecraft:texture\u017F/stone")
                .matchesTile("minecraft:texture\u017F/stone"));
    }
}
