package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

/**
 * {@code connectTiles}/{@code connectBlocks} (#5757): an overlay rule
 * names the neighbours it connects to. The lists parse onto the rule,
 * are known keys (no unknown-key warning), a blank list refuses the
 * rule by name instead of reading as absent, and the keys on a
 * non-overlay method are reported unsupported rather than dropped.
 */
class CtmConnectListsContractTest {

    private static McPatcherPackScanner.Result scan(String properties) throws IOException {
        var pack = new HashMap<String, byte[]>();
        pack.put("assets/minecraft/mcpatcher/ctm/rule.properties",
                properties.getBytes(StandardCharsets.UTF_8));
        return McPatcherPackScanner.scan(PackResourceSource.ofMap(pack));
    }

    @Test
    void overlayListsParseOntoTheRule() throws IOException {
        var result = scan("method=overlay\ntiles=0-16\nmatchBlocks=dirt\n"
                + "connectBlocks=grass_block minecraft:stone\nconnectTiles=grass_top\n");
        assertEquals(1, result.index().ctmRules().size(), result.skipped().toString());
        CtmRule rule = result.index().ctmRules().get(0).rule();
        assertEquals(List.of("grass_block", "minecraft:stone"), rule.connectBlocks());
        assertEquals(List.of("grass_top"), rule.connectTiles());
        assertTrue(rule.hasConnectLists());
        assertTrue(result.unsupported().isEmpty(), result.unsupported().toString());
    }

    @Test
    void keysAreKnownInAnyAsciiCase() {
        assertTrue(McPatcherPackScanner.unknownCtmKeyNames(
                Set.of("connectTiles", "CONNECTBLOCKS", "ConnectTiles")).isEmpty());
    }

    @Test
    void blankListRefusesTheRuleByName() throws IOException {
        for (String key : new String[] {"connectBlocks", "connectTiles"}) {
            var result = scan("method=overlay\ntiles=0-16\nmatchBlocks=dirt\n" + key + "=\n");
            assertEquals(0, result.index().ctmRules().size(), key);
            assertTrue(result.refusals().values().stream()
                    .anyMatch(reason -> reason.contains(key)), result.refusals().toString());
        }
    }

    @Test
    void listsOnANonOverlayMethodAreReportedUnsupported() throws IOException {
        var result = scan("method=ctm\ntiles=0-46\nmatchBlocks=dirt\nconnectBlocks=grass_block\n");
        assertEquals(1, result.index().ctmRules().size(), result.skipped().toString());
        assertTrue(result.unsupported().stream()
                .anyMatch(note -> note.contains("connectTiles/connectBlocks")),
                result.unsupported().toString());
    }

    @Test
    void blankOrNumericListsOnUnsupportedMethodsStayWarnedAndIgnored() throws IOException {
        // method=fixed never neighbour-tests: a blank list must not
        // refuse a rule that applied before the keys were known.
        var blank = scan("method=fixed\ntiles=0\nmatchBlocks=dirt\nconnectBlocks=\n");
        assertEquals(1, blank.index().ctmRules().size(), blank.skipped().toString());
        assertTrue(blank.unsupported().stream()
                .anyMatch(note -> note.contains("connectTiles/connectBlocks")),
                blank.unsupported().toString());
        // overlay_fixed likewise: an unresolved legacy numeric id in an
        // ignored list is not a refusal of the whole rule.
        var numeric = scan("method=overlay_fixed\ntiles=0\nmatchBlocks=dirt\nconnectBlocks=20\n");
        assertEquals(1, numeric.index().ctmRules().size(), numeric.skipped().toString());
        assertTrue(numeric.unsupported().stream()
                .anyMatch(note -> note.contains("connectTiles/connectBlocks")),
                numeric.unsupported().toString());
    }

    @Test
    void neighbourMatchingUsesTheMatchGrammar() throws IOException {
        var result = scan("method=overlay\ntiles=0-16\nmatchBlocks=dirt\n"
                + "connectBlocks=grass_block wool:color=white\nconnectTiles=grass_top.png\n");
        ScannedCtmRule rule = result.index().ctmRules().get(0);
        assertTrue(rule.connectBlockMatches("minecraft:grass_block", property -> null));
        assertTrue(rule.connectBlockMatches("minecraft:wool",
                property -> "color".equals(property) ? "white" : null));
        assertTrue(!rule.connectBlockMatches("minecraft:wool",
                property -> "color".equals(property) ? "red" : null));
        assertTrue(!rule.connectBlockMatches("minecraft:dirt", property -> null));
        assertTrue(rule.connectTileMatches("minecraft:blocks/grass_top"));
        assertTrue(!rule.connectTileMatches("minecraft:blocks/dirt"));
    }
}
