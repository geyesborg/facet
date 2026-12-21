package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * CIT {@code nbt.*} list-size segment spelling: the reserved
 * {@code count} segment is recognised in any case on a list
 * ({@code nbt.ench.COUNT=2} means {@code nbt.ench.count=2}), as the
 * {@code exists:} form and CIT type/hand/boolean values already
 * are. Neighbours pin that a {@code COUNT} key on a compound stays
 * a literal key lookup and other path segments keep exact case.
 */
class CitNbtCountUppercaseContractTest {

    private static final String ARMOR =
            "type=armor\nitems=minecraft:diamond_chestplate\ntexture=diamond\n";

    @Test
    void uppercaseCountReadsListSize() {
        Map<String, Object> nbt = Map.of("ench",
                List.of(Map.of("id", 16), Map.of("id", 21)));
        assertTrue(CitMatcher.nbtConditionMatches(nbt, "ench.COUNT", "2"));
        assertTrue(CitMatcher.nbtConditionMatches(nbt, "ench.Count", "2"));
        assertTrue(CitMatcher.nbtConditionMatches(nbt, "ench.count", "2"));
        assertFalse(CitMatcher.nbtConditionMatches(nbt, "ench.COUNT", "3"));
        assertTrue(CitMatcher.nbtConditionMatches(
                Map.of("ench", List.of()), "ench.COUNT", "0"));
    }

    @Test
    void uppercaseCountComposesWithValueForms() {
        Map<String, Object> nbt = Map.of("ench",
                List.of(Map.of("id", 16), Map.of("id", 21)));
        assertTrue(CitMatcher.nbtConditionMatches(nbt, "ench.COUNT", "range:1-5"));
        assertTrue(CitMatcher.nbtConditionMatches(nbt, "ench.Count", "EXISTS:TRUE"));
        assertFalse(CitMatcher.nbtConditionMatches(nbt, "ench.COUNT", "!2"));
    }

    @Test
    void compoundCountKeyStaysLiteral() {
        Map<String, Object> nbt = Map.of("display", Map.of("COUNT", 7, "count", 1));
        assertTrue(CitMatcher.nbtConditionMatches(nbt, "display.COUNT", "7"),
                "a COUNT key on a compound is a literal key, not a size");
        assertTrue(CitMatcher.nbtConditionMatches(nbt, "display.count", "1"));
        assertFalse(CitMatcher.nbtConditionMatches(nbt, "display.Count", "7"),
                "other spellings do not fold onto compound keys");
        assertFalse(CitMatcher.nbtConditionMatches(
                Map.of("display", Map.of("Name", "Excalibur")),
                "display.NAME", "Excalibur"),
                "ordinary path segments keep their exact case");
    }

    @Test
    void rulesUsingTheFormAreAccepted() {
        assertNull(CitRule.refusal(McPatcherProperties.parse(
                ARMOR + "nbt.ench.COUNT=2\n")));
    }
}
