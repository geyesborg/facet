package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;

import org.junit.jupiter.api.Test;

/**
 * {@code matchBlocks}/{@code matchTiles} entries used to compare case-sensitively,
 * so {@code matchBlocks=Minecraft:Stone} or {@code matchTiles=stone.PNG} installed
 * as a rule that never matched, while every sibling grammar canonicalises.
 * Registry and sprite names are lower-case, so the name is lower-cased before
 * comparison; state-property restrictions stay verbatim.
 */
class CtmMatchNamesCaseContractTest {

    private static ScannedCtmRule onlyRule(String body) throws IOException {
        var pack = new HashMap<String, byte[]>();
        pack.put("assets/minecraft/mcpatcher/ctm/rule.properties",
                ("method=fixed\ntiles=x\n" + body + "\n").getBytes(StandardCharsets.UTF_8));
        var result = McPatcherPackScanner.scan(PackResourceSource.ofMap(pack));
        assertEquals(1, result.index().ctmRules().size(), result.skipped().toString());
        return result.index().ctmRules().get(0);
    }

    @Test
    void mixedCaseMatchBlocksNamesTheSameBlock() throws IOException {
        assertTrue(onlyRule("matchBlocks=Minecraft:Stone").matchesBlock("minecraft:stone"));
        assertTrue(onlyRule("matchBlocks=STONE").matchesBlock("minecraft:stone"));
        assertFalse(onlyRule("matchBlocks=Minecraft:Stone").matchesBlock("minecraft:dirt"));
    }

    @Test
    void propertyRestrictionsStayVerbatimBesideACanonicalisedName() throws IOException {
        ScannedCtmRule rule = onlyRule("matchBlocks=Minecraft:Wool:color=white");
        assertTrue(rule.matchesBlock("minecraft:wool"));
        assertTrue(rule.blockPropertiesMatch("minecraft:wool", p -> "white"));
        assertFalse(rule.blockPropertiesMatch("minecraft:wool", p -> "blue"));
    }

    @Test
    void mixedCaseMatchTilesNamesTheSameSprite() throws IOException {
        assertTrue(onlyRule("matchTiles=Blocks/Stone").matchesTile("minecraft:blocks/stone"));
        assertTrue(onlyRule("matchTiles=stone.PNG").matchesTile("minecraft:blocks/stone"));
        assertTrue(onlyRule("matchTiles=Textures/Blocks/Stone").matchesTile("minecraft:blocks/stone"));
        assertFalse(onlyRule("matchTiles=Blocks/Stone").matchesTile("minecraft:blocks/dirt"));
    }

    @Test
    void emptyNamespaceDefaultsToMinecraft() throws IOException {
        assertTrue(onlyRule("matchBlocks=:stone").matchesBlock("minecraft:stone"));
        assertFalse(onlyRule("matchBlocks=:stone").matchesBlock("minecraft:dirt"));
        assertTrue(onlyRule("matchTiles=:stone").matchesTile("minecraft:blocks/stone"));
        assertFalse(onlyRule("matchTiles=:stone").matchesTile("minecraft:blocks/dirt"));
    }

    @Test
    void emptyNamespaceKeepsItsPropertyRestrictions() throws IOException {
        ScannedCtmRule rule = onlyRule("matchBlocks=:wool:color=white");
        assertTrue(rule.matchesBlock("minecraft:wool"));
        assertTrue(rule.blockPropertiesMatch("minecraft:wool", p -> "white"));
        assertFalse(rule.blockPropertiesMatch("minecraft:wool", p -> "blue"));
    }

    @Test
    void exactCaseEntriesAreUnchanged() throws IOException {
        assertTrue(onlyRule("matchBlocks=minecraft:stone").matchesBlock("minecraft:stone"));
        assertTrue(onlyRule("matchTiles=stone").matchesTile("minecraft:blocks/stone"));
        assertFalse(onlyRule("matchBlocks=minecraft:stone").matchesBlock("minecraft:dirt"));
    }
}
