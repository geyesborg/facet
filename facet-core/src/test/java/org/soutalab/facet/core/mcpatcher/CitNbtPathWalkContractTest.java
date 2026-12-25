package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * CIT {@code nbt.<path>} conditions walk the path in place instead of
 * splitting it into a segment array on every evaluation. The segments
 * must stay exactly the split's: nested keys, list index / {@code *} /
 * {@code count}, and empty segments (leading, interior, trailing, and
 * the empty path itself) reading as literal empty-key lookups. Every
 * case runs the production matcher.
 */
class CitNbtPathWalkContractTest {

    private static final Map<String, Object> NBT = Map.of(
            "display", Map.of("Name", "Excalibur", "", "blank"),
            "ench", List.of(Map.of("id", 16), Map.of("id", 21)),
            "", "root-blank",
            "n", 5);

    @Test
    void nestedIndexStarAndCountSegmentsAreUnchanged() {
        assertTrue(CitMatcher.nbtConditionMatches(NBT, "display.Name", "Excalibur"));
        assertTrue(CitMatcher.nbtConditionMatches(NBT, "ench.0.id", "16"));
        assertTrue(CitMatcher.nbtConditionMatches(NBT, "ench.1.id", "21"));
        assertFalse(CitMatcher.nbtConditionMatches(NBT, "ench.2.id", "21"));
        assertTrue(CitMatcher.nbtConditionMatches(NBT, "ench.*.id", "21"));
        assertFalse(CitMatcher.nbtConditionMatches(NBT, "ench.*.id", "99"));
        assertTrue(CitMatcher.nbtConditionMatches(NBT, "ench.count", "2"));
        assertTrue(CitMatcher.nbtConditionMatches(NBT, "ench.COUNT", "2"));
        assertTrue(CitMatcher.nbtConditionMatches(NBT, "n", "5"));
        assertFalse(CitMatcher.nbtConditionMatches(NBT, "n.x", "5"),
                "a scalar with segments remaining matches nothing");
    }

    @Test
    void emptySegmentsStayLiteralEmptyKeyLookups() {
        assertTrue(CitMatcher.nbtConditionMatches(NBT, "", "root-blank"),
                "the empty path is one empty segment");
        assertTrue(CitMatcher.nbtConditionMatches(NBT, "display.", "blank"),
                "a trailing dot is a last empty segment");
        assertFalse(CitMatcher.nbtConditionMatches(NBT, "display.Name.", "Excalibur"));
        assertFalse(CitMatcher.nbtConditionMatches(NBT, ".display.Name", "Excalibur"));
        assertFalse(CitMatcher.nbtConditionMatches(NBT, "display..Name", "Excalibur"));
        assertTrue(CitMatcher.nbtConditionMatches(NBT, ".", "exists:false"),
                "two empty segments: the root blank holds a string, so the next is absent");
        assertTrue(CitMatcher.nbtConditionMatches(NBT, "ench.*.id.", "exists:false"));
    }

    @Test
    void absentNegatedAndExistsFormsKeepTheirMeaning() {
        assertTrue(CitMatcher.nbtConditionMatches(NBT, "display.Lore", "exists:false"));
        assertTrue(CitMatcher.nbtConditionMatches(NBT, "display.Name", "exists:true"));
        assertTrue(CitMatcher.nbtConditionMatches(NBT, "display.Name", "!Durandal"));
        assertFalse(CitMatcher.nbtConditionMatches(NBT, "display.Name", "!Excalibur"));
        assertThrows(NullPointerException.class,
                () -> CitMatcher.nbtConditionMatches(NBT, null, "x"),
                "a null path still fails at evaluation, as the split did");
    }
}
