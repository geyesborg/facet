package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

/**
 * Issue #2773 ruling: the per-token range cap does not bound the sum
 * across tokens, so {@code tiles=0-65536} repeated expands without
 * limit in the parser. A total budget of 1,048,576 expanded slots per
 * rule now fails the rule closed with a named diagnostic, applied at
 * both expansion sites and the {@code metadata=} seat.
 */
class RangeExpansionBudgetContractTest {

    private static List<String> repeated(String token, int times) {
        return Stream.generate(() -> token).limit(times).toList();
    }

    @Test
    void slotCountCountsWithoutExpanding() {
        assertEquals(3L, TileRange.expandedSlotCount(List.of("0-2")));
        assertEquals(3L, TileRange.expandedSlotCount(List.of("2-0")));
        assertEquals(1L, TileRange.expandedSlotCount(List.of("0-999999")));
        assertEquals(4L, TileRange.expandedSlotCount(List.of("<skip>", "5", "bogus", "0-0")));
        assertEquals(3L, TileRef.expandedSlotCount(List.of("8-10")));
        assertEquals(3L, TileRef.expandedSlotCount(List.of("name", "<default>", "" , "9")));
        assertEquals(1_048_576L, TileRange.MAX_EXPANDED_SLOTS);
        assertEquals(TileRange.MAX_EXPANDED_SLOTS, TileRef.MAX_EXPANDED_SLOTS);
    }

    @Test
    void atBudgetExpandsOverBudgetRefusesByName() {
        // 16 x 65537 = 1,048,592 > budget; 16 x 65536-span tokens at the
        // cap boundary: 0-65535 is 65536 slots, x16 is exactly budget.
        List<String> atBudget = repeated("0-65535", 16);
        assertNull(TileRange.budgetRefusal("tiles", atBudget));
        assertNull(TileRef.budgetRefusal("tiles", atBudget));

        List<String> over = repeated("0-65536", 17);
        String refusal = TileRange.budgetRefusal("tiles", over);
        assertTrue(refusal.contains("tiles="), refusal);
        assertTrue(refusal.contains("1114129"), refusal);
        assertTrue(refusal.contains("1048576"), refusal);
        assertTrue(TileRef.budgetRefusal("metadata", over).contains("metadata="));
        assertThrows(IllegalArgumentException.class, () -> TileRange.expand(over));
        assertThrows(IllegalArgumentException.class,
                () -> TileRef.expand(over, "assets/minecraft/optifine/ctm/x", "assets/minecraft"));
    }

    private static McPatcherPackScanner.Result scan(String rule) throws IOException {
        var pack = new HashMap<String, byte[]>();
        pack.put("assets/minecraft/mcpatcher/ctm/rule.properties",
                rule.getBytes(StandardCharsets.UTF_8));
        return McPatcherPackScanner.scan(PackResourceSource.ofMap(pack));
    }

    @Test
    void scannerRefusesOverBudgetTilesWhole() throws IOException {
        String tiles = String.join(" ", repeated("0-65536", 17));
        var result = scan("method=random\ntiles=" + tiles + "\nmatchBlocks=stone\n");
        assertEquals(0, result.index().ctmRules().size());
        assertEquals(1, result.refusals().size(), result.refusals().toString());
        String reason = result.refusals().values().iterator().next();
        assertTrue(reason.contains("tiles=") && reason.contains("1048576"), reason);
    }

    @Test
    void scannerRefusesOverBudgetMetadataWhole() throws IOException {
        String metadata = String.join(" ", repeated("0-65536", 17));
        var result = scan("method=fixed\ntiles=x\nmatchBlocks=stone\nmetadata=" + metadata + "\n");
        assertEquals(0, result.index().ctmRules().size());
        assertEquals(1, result.refusals().size(), result.refusals().toString());
        String reason = result.refusals().values().iterator().next();
        assertTrue(reason.contains("metadata=") && reason.contains("1048576"), reason);
    }

    @Test
    void underBudgetRuleStillApplies() throws IOException {
        var result = scan("method=fixed\ntiles=x\nmatchBlocks=stone\nmetadata=0-3\n");
        assertEquals(1, result.index().ctmRules().size(), result.skipped().toString());
        assertTrue(result.refusals().isEmpty(), result.refusals().toString());
    }
}
