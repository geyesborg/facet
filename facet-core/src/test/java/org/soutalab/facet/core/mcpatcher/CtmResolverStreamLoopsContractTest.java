package org.soutalab.facet.core.mcpatcher;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The resolver orders its rules once and, per tile/block name, collects the
 * rules naming it once. Both walks are plain loops; the order they produce
 * is the precedence every face resolution then relies on.
 */
class CtmResolverStreamLoopsContractTest {

    private static final String PREFIX = "assets/minecraft/mcpatcher/ctm/";

    private static McPatcherPackIndex index(Map<String, String> files) throws IOException {
        var pack = new HashMap<String, byte[]>();
        files.forEach((name, text) -> pack.put(PREFIX + name,
                text.getBytes(StandardCharsets.UTF_8)));
        return McPatcherPackScanner.scan(PackResourceSource.ofMap(pack)).index();
    }

    private static McPatcherPackIndex pack() throws IOException {
        return index(Map.of(
                "b.properties", "method=fixed\ntiles=bbb\nmatchTiles=stone\nweight=2\n",
                "a.properties", "method=fixed\ntiles=aaa\nmatchBlocks=stone\nweight=2\n",
                "z.properties", "method=fixed\ntiles=zzz\nmatchTiles=stone\nweight=5\n",
                "n.properties", "method=fixed\ntiles=nnn\nmatchBlocks=stone\nweight=-1\n",
                "d.properties", "method=fixed\ntiles=ddd\nmatchBlocks=dirt\n"));
    }

    private static List<String> names(List<ScannedCtmRule> rules) {
        var names = new ArrayList<String>();
        for (ScannedCtmRule rule : rules) {
            names.add(rule.rule().sourceName().substring(PREFIX.length()));
        }
        return names;
    }

    @Test
    void precedenceIsHighestWeightFirstThenAlphabetical() throws IOException {
        List<ScannedCtmRule> scanned = pack().ctmRules();
        List<String> scannedOrder = names(scanned);
        List<ScannedCtmRule> ordered = CtmResolver.precedenceOrder(scanned);
        assertEquals(List.of("z.properties", "a.properties", "b.properties",
                "d.properties", "n.properties"), names(ordered));
        assertEquals(scannedOrder, names(scanned), "the scanned list is left as it was");
        assertThrows(UnsupportedOperationException.class, () -> ordered.add(ordered.get(0)));
    }

    @Test
    void matchingKeepsPrecedenceOrderForTilesAndBlocks() throws IOException {
        List<ScannedCtmRule> ordered = CtmResolver.precedenceOrder(pack().ctmRules());
        assertEquals(List.of("z.properties", "b.properties"),
                names(Arrays.asList(CtmResolver.matchingRules(
                        ordered, "minecraft:blocks/stone", ScannedCtmRule::matchesTile))));
        assertEquals(List.of("a.properties", "n.properties"),
                names(Arrays.asList(CtmResolver.matchingRules(
                        ordered, "minecraft:stone", ScannedCtmRule::matchesBlock))));
    }

    @Test
    void aNameNoRuleCarriesMatchesNothing() throws IOException {
        List<ScannedCtmRule> ordered = CtmResolver.precedenceOrder(pack().ctmRules());
        assertEquals(0, CtmResolver.matchingRules(
                ordered, "minecraft:blocks/unknown", ScannedCtmRule::matchesTile).length);
        assertEquals(0, CtmResolver.matchingRules(
                ordered, "minecraft:unknown", ScannedCtmRule::matchesBlock).length);
    }

    @Test
    void noRulesOrderAndMatchToNothing() {
        assertTrue(CtmResolver.precedenceOrder(List.of()).isEmpty());
        assertEquals(0, CtmResolver.matchingRules(
                List.of(), "minecraft:stone", ScannedCtmRule::matchesBlock).length);
    }
}
