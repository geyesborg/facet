package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * {@code matchBlocks} entries may restrict state properties
 * ({@code minecraft:wool:color=white,red}); the name alone matched
 * nothing before, so such rules silently never applied. A fixed-count
 * method with the wrong tile count is refused at scan instead of
 * rendering partially.
 */
class CtmMatchBlocksTileCountContractTest {

    private static McPatcherPackScanner.Result scan(Map<String, String> files) throws IOException {
        var pack = new HashMap<String, byte[]>();
        files.forEach((name, text) -> pack.put("assets/minecraft/mcpatcher/ctm/" + name,
                text.getBytes(StandardCharsets.UTF_8)));
        return McPatcherPackScanner.scan(PackResourceSource.ofMap(pack));
    }

    private static ScannedCtmRule onlyRule(String properties) throws IOException {
        var result = scan(Map.of("rule.properties", properties));
        assertEquals(1, result.index().ctmRules().size(), result.skipped().toString());
        return result.index().ctmRules().get(0);
    }

    @Test
    void propertyEntriesMatchByNameAndRestrictByValue() throws IOException {
        ScannedCtmRule rule = onlyRule(
                "method=fixed\ntiles=x\nmatchBlocks=minecraft:wool:color=white,red\n");
        assertTrue(rule.matchesBlock("minecraft:wool"));
        assertTrue(rule.blockPropertiesMatch("minecraft:wool", p -> "white"));
        assertTrue(rule.blockPropertiesMatch("minecraft:wool", p -> "red"));
        assertFalse(rule.blockPropertiesMatch("minecraft:wool", p -> "blue"));
        assertFalse(rule.blockPropertiesMatch("minecraft:wool", p -> null),
                "a state without the property does not satisfy the restriction");
    }

    @Test
    void bareNameAndMultiplePropertiesParse() throws IOException {
        ScannedCtmRule rule = onlyRule(
                "method=fixed\ntiles=x\nmatchBlocks=stone_slab:half=bottom:variant=stone\n");
        assertTrue(rule.matchesBlock("minecraft:stone_slab"));
        assertTrue(rule.blockPropertiesMatch("minecraft:stone_slab",
                p -> p.equals("half") ? "bottom" : "stone"));
        assertFalse(rule.blockPropertiesMatch("minecraft:stone_slab",
                p -> p.equals("half") ? "top" : "stone"));
    }

    @Test
    void aPlainEntryBesideARestrictedOneAlwaysSatisfies() throws IOException {
        ScannedCtmRule rule = onlyRule(
                "method=fixed\ntiles=x\nmatchBlocks=minecraft:wool:color=white minecraft:wool\n");
        assertTrue(rule.blockPropertiesMatch("minecraft:wool", p -> "blue"));
        assertTrue(rule.blockPropertiesMatch("minecraft:stone", p -> null),
                "entries for other blocks do not restrict this one");
    }

    @Test
    void overlayRandomParsesAsOverlayVariantAndSelectsWeightedSlot() throws IOException {
        ScannedCtmRule rule = onlyRule(
                "method=overlay_random\ntiles=0 <skip> 2\nmatchBlocks=stone\nweights=0 0 5\n");
        assertEquals(CtmRule.Method.OVERLAY_RANDOM, rule.rule().method());
        assertTrue(rule.rule().method().isOverlayVariant());
        // Only slot 2 has weight, so every position picks it.
        for (int x = 0; x < 8; x++) {
            assertEquals(2, CtmTileSelector.select(rule, 0, x, 64, -x, 1, 0, 0, 0));
        }
        // A <default> slot may not win for an overlay method: it falls through.
        ScannedCtmRule withDefault = onlyRule(
                "method=overlay_random\ntiles=<default>\nmatchBlocks=stone\n");
        assertEquals(CtmTileSelector.NO_TILE,
                CtmTileSelector.select(withDefault, 0, 0, 64, 0, 1, 0, 0, 0));
        // A tinted/translucent overlay is not drawn on the cutout second-quad route.
        ScannedCtmRule tinted = onlyRule(
                "method=overlay_random\ntiles=0\nmatchBlocks=stone\ntintIndex=0\n");
        assertEquals(CtmTileSelector.NO_TILE,
                CtmTileSelector.select(tinted, 0, 0, 64, 0, 1, 0, 0, 0));
    }

    @Test
    void overlayRepeatParsesAsOverlayVariantAndSelectsPatternSlot() throws IOException {
        ScannedCtmRule rule = onlyRule(
                "method=overlay_repeat\nwidth=2\nheight=2\ntiles=0-3\nmatchBlocks=stone\n");
        assertEquals(CtmRule.Method.OVERLAY_REPEAT, rule.rule().method());
        assertTrue(rule.rule().method().isOverlayVariant());
        assertEquals(0, CtmTileSelector.select(rule, 0, 0, 64, 0, 1, 0, 0, 0));
        assertEquals(1, CtmTileSelector.select(rule, 0, 0, 64, 0, 1, 0, 1, 0));
        assertEquals(2, CtmTileSelector.select(rule, 0, 0, 64, 0, 1, 0, 0, 1));
        assertEquals(3, CtmTileSelector.select(rule, 0, 0, 64, 0, 1, 0, 3, 3));
        assertEquals(3, CtmTileSelector.select(rule, 0, 0, 64, 0, 1, 0, -1, -1),
                "negative pattern coordinates wrap");
        // A <skip> pattern cell falls through instead of suppressing lower rules.
        ScannedCtmRule withSkip = onlyRule(
                "method=overlay_repeat\nwidth=2\nheight=1\ntiles=<skip> 1\nmatchBlocks=stone\n");
        assertEquals(CtmTileSelector.NO_TILE,
                CtmTileSelector.select(withSkip, 0, 0, 64, 0, 1, 0, 0, 0));
        assertEquals(1, CtmTileSelector.select(withSkip, 0, 0, 64, 0, 1, 0, 1, 0));
        // A tinted/translucent overlay is not drawn on the cutout second-quad route.
        ScannedCtmRule tinted = onlyRule(
                "method=overlay_repeat\nwidth=1\nheight=1\ntiles=0\nmatchBlocks=stone\ntintIndex=0\n");
        assertEquals(CtmTileSelector.NO_TILE,
                CtmTileSelector.select(tinted, 0, 0, 64, 0, 1, 0, 0, 0));
    }

    @Test
    void overlayFixedParsesAsOverlayVariantAndSelectsItsSingleTile() throws IOException {
        ScannedCtmRule rule = onlyRule(
                "method=overlay_fixed\ntiles=0\nmatchBlocks=stone\n");
        assertEquals(CtmRule.Method.OVERLAY_FIXED, rule.rule().method());
        assertTrue(rule.rule().method().isOverlayVariant());
        // The one tile wins on every face, position and neighbour mask.
        for (int face = 0; face < 6; face++) {
            assertEquals(0, CtmTileSelector.select(rule, 0xFF, face, 64, -face, face, 0, 0, 0));
        }
        // A <skip>/<default> tile falls through instead of suppressing lower rules.
        for (String tile : new String[] {"<skip>", "<default>"}) {
            ScannedCtmRule fallThrough = onlyRule(
                    "method=overlay_fixed\ntiles=" + tile + "\nmatchBlocks=stone\n");
            assertEquals(CtmTileSelector.NO_TILE,
                    CtmTileSelector.select(fallThrough, 0, 0, 64, 0, 1, 0, 0, 0), tile);
        }
        // A tinted/translucent overlay is not drawn on the cutout second-quad route.
        ScannedCtmRule tinted = onlyRule(
                "method=overlay_fixed\ntiles=0\nmatchBlocks=stone\ntintIndex=0\n");
        assertEquals(CtmTileSelector.NO_TILE,
                CtmTileSelector.select(tinted, 0, 0, 64, 0, 1, 0, 0, 0));
    }

    @Test
    void repeatDimensionsWhoseProductOverflowsIntAreRefusedAtScan() throws IOException {
        // 1073741825 * 4 wraps to 4 in 32-bit int, so this 4-tile rule
        // used to pass the tile-count check; the selector then computed
        // a negative slot at patternV=2 and meshing threw
        // IndexOutOfBoundsException. Both repeat forms refuse it now.
        var result = scan(Map.ofEntries(
                Map.entry("overflow-repeat.properties",
                        "method=repeat\nwidth=1073741825\nheight=4\ntiles=0-3\nmatchBlocks=stone\n"),
                Map.entry("overflow-overlay-repeat.properties",
                        "method=overlay_repeat\nwidth=1073741825\nheight=4\ntiles=0-3\nmatchBlocks=stone\n"),
                Map.entry("ok-repeat.properties",
                        "method=repeat\nwidth=2\nheight=2\ntiles=0-3\nmatchBlocks=stone\n")));
        assertEquals(1, result.index().ctmRules().size(), result.skipped().toString());
        assertEquals(2, result.skipped().size(), result.skipped().toString());
    }

    @Test
    void wrongTileCountsAreRefusedAtScan() throws IOException {
        var result = scan(Map.ofEntries(
                Map.entry("short-ctm.properties", "method=ctm\ntiles=0-45\nmatchBlocks=stone\n"),
                Map.entry("long-horizontal.properties", "method=horizontal\ntiles=0-4\nmatchBlocks=stone\n"),
                Map.entry("empty-fixed.properties", "method=fixed\nmatchBlocks=stone\n"),
                Map.entry("unknown.properties", "method=overlay_bogus\ntiles=0-3\nmatchBlocks=stone\n"),
                Map.entry("ok-overlay-random.properties", "method=overlay_random\ntiles=0-3\nmatchBlocks=stone\nweights=1 1 1 1\n"),
                Map.entry("ok-ctm.properties", "method=ctm\ntiles=0-46\nmatchBlocks=stone\n"),
                Map.entry("ok-compact.properties", "method=ctm_compact\ntiles=0-4\nmatchBlocks=stone\n"),
                Map.entry("ok-random.properties", "method=random\ntiles=0-2\nmatchBlocks=stone\n"),
                Map.entry("bad-overlay-repeat.properties", "method=overlay_repeat\nwidth=2\nheight=2\ntiles=0-2\nmatchBlocks=stone\n"),
                Map.entry("ok-overlay-repeat.properties", "method=overlay_repeat\nwidth=2\nheight=1\ntiles=0-1\nmatchBlocks=stone\n"),
                Map.entry("bad-overlay-fixed.properties", "method=overlay_fixed\ntiles=0-1\nmatchBlocks=stone\n"),
                Map.entry("ok-overlay-fixed.properties", "method=overlay_fixed\ntiles=0\nmatchBlocks=stone\n")));
        assertEquals(6, result.index().ctmRules().size());
        assertEquals(6, result.skipped().size(), result.skipped().toString());
    }

    @Test
    void fortySevenTileCompactIsRefusedAtScanNotDroppedAtAtlas() throws IOException {
        // The 47-slot compact table is the atlas loader's composed form of
        // the pack's 5 tiles, not a pack form. Accepting 47 here let the
        // rule through the scanner, after which atlas registration skipped
        // it silently; it is refused at scan like any wrong tile count.
        var result = scan(Map.ofEntries(
                Map.entry("long-compact.properties",
                        "method=ctm_compact\ntiles=0-46\nmatchBlocks=stone\n"),
                Map.entry("ok-compact.properties",
                        "method=ctm_compact\ntiles=0-4\nmatchBlocks=stone\n"),
                Map.entry("ok-ctm.properties",
                        "method=ctm\ntiles=0-46\nmatchBlocks=stone\n")));
        assertEquals(2, result.index().ctmRules().size(), result.skipped().toString());
        assertEquals(1, result.skipped().size(), result.skipped().toString());
        assertTrue(result.skipped().get(0).endsWith("long-compact.properties"),
                result.skipped().toString());
    }

    @Test
    void missingMethodAndUnknownConnectAreRefusedAtScan() throws IOException {
        var result = scan(Map.ofEntries(
                Map.entry("no-method.properties", "tiles=0-46\nmatchBlocks=stone\n"),
                Map.entry("blank-method.properties", "method=\ntiles=0-46\nmatchBlocks=stone\n"),
                Map.entry("bad-connect.properties",
                        "method=ctm\ntiles=0-46\nmatchBlocks=stone\nconnect=tilee\n"),
                Map.entry("blank-connect.properties",
                        "method=ctm\ntiles=0-46\nmatchBlocks=stone\nconnect=\n"),
                Map.entry("ok-default-connect.properties",
                        "method=ctm\ntiles=0-46\nmatchBlocks=stone\n"),
                Map.entry("ok-state-connect.properties",
                        "method=ctm\ntiles=0-46\nmatchBlocks=stone\nconnect=state\n"),
                Map.entry("ok-tile-connect.properties",
                        "method=ctm\ntiles=0-46\nmatchTiles=stone\n")));
        assertEquals(3, result.index().ctmRules().size(), result.skipped().toString());
        assertEquals(4, result.skipped().size(), result.skipped().toString());
    }
}
