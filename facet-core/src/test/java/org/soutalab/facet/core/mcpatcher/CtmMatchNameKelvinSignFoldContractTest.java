package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;

import org.junit.jupiter.api.Test;

/**
 * {@code ScannedCtmRule.namespaced} lower-cased match names with
 * {@code String.toLowerCase(Locale.ROOT)}, which also folds the Kelvin
 * sign (U+212A) to ASCII {@code k}. A kelvin-spelled
 * {@code matchBlocks}/{@code matchTiles} entry therefore matched the
 * plain registry/sprite name instead of staying a differing name like
 * other Unicode spellings. ASCII-only lower-casing keeps mixed-case
 * entries canonicalising as before.
 */
class CtmMatchNameKelvinSignFoldContractTest {

    private static final String KELVIN = "\u212A";

    private static ScannedCtmRule onlyRule(String body) throws IOException {
        var pack = new HashMap<String, byte[]>();
        pack.put("assets/minecraft/mcpatcher/ctm/rule.properties",
                ("method=fixed\ntiles=x\n" + body + "\n").getBytes(StandardCharsets.UTF_8));
        var result = McPatcherPackScanner.scan(PackResourceSource.ofMap(pack));
        assertEquals(1, result.index().ctmRules().size(), result.skipped().toString());
        return result.index().ctmRules().get(0);
    }

    @Test
    void kelvinSpelledMatchBlocksStaysADifferingName() throws IOException {
        assertFalse(onlyRule("matchBlocks=minecraft:bloc" + KELVIN).matchesBlock("minecraft:block"));
        assertFalse(onlyRule("matchBlocks=bloc" + KELVIN).matchesBlock("minecraft:block"));
    }

    @Test
    void kelvinSpelledMatchTilesStaysADifferingName() throws IOException {
        assertFalse(onlyRule("matchTiles=bloc" + KELVIN).matchesTile("minecraft:blocks/block"));
    }

    @Test
    void plainAndMixedCaseNeighboursAreUnchanged() throws IOException {
        assertTrue(onlyRule("matchBlocks=Minecraft:Block").matchesBlock("minecraft:block"));
        assertTrue(onlyRule("matchBlocks=block").matchesBlock("minecraft:block"));
        assertTrue(onlyRule("matchBlocks=:block").matchesBlock("minecraft:block"));
        assertTrue(onlyRule("matchTiles=Block.PNG").matchesTile("minecraft:blocks/block"));
        assertFalse(onlyRule("matchBlocks=minecraft:block").matchesBlock("minecraft:dirt"));
        ScannedCtmRule rule = onlyRule("matchBlocks=Minecraft:Wool:color=white");
        assertTrue(rule.matchesBlock("minecraft:wool"));
        assertTrue(rule.blockPropertiesMatch("minecraft:wool", p -> "white"));
        assertFalse(rule.blockPropertiesMatch("minecraft:wool", p -> "blue"));
    }
}
