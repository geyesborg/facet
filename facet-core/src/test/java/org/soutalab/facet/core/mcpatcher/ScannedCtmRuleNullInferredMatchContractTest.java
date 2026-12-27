package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * A null inferred-match-blocks table stays null through its accessor,
 * as the frozen-tables contract pins, but {@code effectiveMatchBlocks}
 * returned it raw when the grammar named no blocks, so every match
 * check on an entry the constructor accepts - {@code matchesTile}'s
 * emptiness test, the {@code matchesBlock} and
 * {@code blockPropertiesMatch} iterations - died unnamed instead of
 * reading "no inferred blocks". The effective table now reads a null
 * inferred table as empty; the accessor and explicit/inferred
 * precedence are unchanged.
 */
class ScannedCtmRuleNullInferredMatchContractTest {

    private static CtmRule grammar(List<String> matchBlocks) {
        return new CtmRule(CtmRule.Method.FIXED, List.of(0), CtmRule.Connect.NONE,
                List.of(), List.of(), matchBlocks, List.of(), List.of(),
                Integer.MIN_VALUE, Integer.MAX_VALUE, new int[] {1},
                "ctm/block_glass.properties", true, 1, false, 0, List.of(), 0);
    }

    @Test
    void nullInferredTableMatchesNothingInsteadOfDying() {
        ScannedCtmRule rule = new ScannedCtmRule(grammar(List.of()), null, 1, 1, null,
                "assets/minecraft/mcpatcher/ctm/block_glass.properties",
                null, false, false);

        assertNull(rule.inferredMatchBlocks());
        assertEquals(List.of(), rule.effectiveMatchBlocks());
        assertFalse(rule.matchesBlock("minecraft:glass"));
        assertTrue(rule.blockPropertiesMatch("minecraft:glass", name -> null));
        // With no match tiles and no effective blocks, the file-name
        // fallback is the only entry, exactly as for an empty table.
        assertTrue(rule.matchesTile("minecraft:block_glass"));
        assertFalse(rule.matchesTile("minecraft:stone"));
    }

    @Test
    void explicitBlocksStillWinOverNullInferred() {
        ScannedCtmRule rule = new ScannedCtmRule(grammar(List.of("minecraft:stone")),
                null, 1, 1, null,
                "assets/minecraft/mcpatcher/ctm/block_glass.properties",
                null, false, false);

        assertEquals(List.of("minecraft:stone"), rule.effectiveMatchBlocks());
        assertTrue(rule.matchesBlock("minecraft:stone"));
        assertFalse(rule.matchesBlock("minecraft:glass"));
    }

    @Test
    void inferredBlocksAreUnchanged() {
        ScannedCtmRule rule = new ScannedCtmRule(grammar(List.of()), null, 1, 1,
                List.of("minecraft:glass"),
                "assets/minecraft/mcpatcher/ctm/block_glass.properties",
                null, false, false);

        assertEquals(List.of("minecraft:glass"), rule.effectiveMatchBlocks());
        assertTrue(rule.matchesBlock("minecraft:glass"));
        assertFalse(rule.matchesBlock("minecraft:stone"));
    }
}
