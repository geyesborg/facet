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
    void wrongTileCountsAreRefusedAtScan() throws IOException {
        var result = scan(Map.of(
                "short-ctm.properties", "method=ctm\ntiles=0-45\nmatchBlocks=stone\n",
                "long-horizontal.properties", "method=horizontal\ntiles=0-4\nmatchBlocks=stone\n",
                "empty-fixed.properties", "method=fixed\nmatchBlocks=stone\n",
                "unknown.properties", "method=overlay_bogus\ntiles=0-3\nmatchBlocks=stone\n",
                "ok-overlay-random.properties", "method=overlay_random\ntiles=0-3\nmatchBlocks=stone\nweights=1 1 1 1\n",
                "ok-ctm.properties", "method=ctm\ntiles=0-46\nmatchBlocks=stone\n",
                "ok-compact.properties", "method=ctm_compact\ntiles=0-4\nmatchBlocks=stone\n",
                "ok-random.properties", "method=random\ntiles=0-2\nmatchBlocks=stone\n",
                "bad-overlay-repeat.properties", "method=overlay_repeat\nwidth=2\nheight=2\ntiles=0-2\nmatchBlocks=stone\n",
                "ok-overlay-repeat.properties", "method=overlay_repeat\nwidth=2\nheight=1\ntiles=0-1\nmatchBlocks=stone\n"));
        assertEquals(5, result.index().ctmRules().size());
        assertEquals(5, result.skipped().size(), result.skipped().toString());
    }
}
