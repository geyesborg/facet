package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * CIT {@code nbt.<list>.count} conditions: the OptiFine CIT template
 * names the list size {@code count} ({@code nbt.display.Lore.count=2},
 * combinable with {@code range:}). Facet's path walk parsed
 * {@code count} as a list index and matched nothing silently. Every
 * case runs the production matcher; neighbours pin that a compound
 * {@code count} key stays literal, index/wildcard walks are unchanged,
 * and an absent list has no count.
 */
class CitNbtCountSegmentContractTest {

    private static final String ARMOR =
            "type=armor\nitems=minecraft:diamond_chestplate\ntexture=diamond\n";

    private static final Map<String, Object> LORE = Map.of("display",
            Map.of("Lore", List.of("line one", "line two")));

    @Test
    void countMatchesListSizeExactly() {
        assertTrue(CitMatcher.nbtConditionMatches(LORE, "display.Lore.count", "2"));
        assertFalse(CitMatcher.nbtConditionMatches(LORE, "display.Lore.count", "1"));
        assertFalse(CitMatcher.nbtConditionMatches(LORE, "display.Lore.count", "3"));
        assertTrue(CitMatcher.nbtConditionMatches(
                Map.of("ench", List.of()), "ench.count", "0"), "empty list counts zero");
    }

    @Test
    void countCombinesWithRangeAndNegation() {
        assertTrue(CitMatcher.nbtConditionMatches(LORE, "display.Lore.count", "range:1-3"));
        assertFalse(CitMatcher.nbtConditionMatches(LORE, "display.Lore.count", "range:3-"));
        assertTrue(CitMatcher.nbtConditionMatches(LORE, "display.Lore.count", "!3"));
        assertFalse(CitMatcher.nbtConditionMatches(LORE, "display.Lore.count", "!2"));
        assertTrue(CitMatcher.nbtConditionMatches(LORE, "display.Lore.count", "pattern:*"));
    }

    @Test
    void absentOrNonListHasNoCount() {
        assertFalse(CitMatcher.nbtConditionMatches(Map.of(), "display.Lore.count", "0"),
                "an absent list is not an empty list");
        assertFalse(CitMatcher.nbtConditionMatches(
                Map.of("display", Map.of("Name", "x")), "display.Name.count", "1"),
                "a string tag has no count segment");
        assertTrue(CitMatcher.nbtConditionMatches(LORE, "display.Lore.count", "exists:true"));
        assertTrue(CitMatcher.nbtConditionMatches(Map.of(), "display.Lore.count", "exists:false"));
    }

    @Test
    void compoundCountKeyStaysLiteral() {
        Map<String, Object> nbt = Map.of("tag", Map.of("count", 7, "other", 1));
        assertTrue(CitMatcher.nbtConditionMatches(nbt, "tag.count", "7"),
                "a compound's own count key wins over any size reading");
        assertFalse(CitMatcher.nbtConditionMatches(nbt, "tag.count", "2"),
                "not the compound's key count");
    }

    @Test
    void nestedAndWildcardListsCountPerElement() {
        Map<String, Object> nbt = Map.of("pages",
                List.of(List.of("a"), List.of("a", "b", "c")));
        assertTrue(CitMatcher.nbtConditionMatches(nbt, "pages.count", "2"));
        assertTrue(CitMatcher.nbtConditionMatches(nbt, "pages.1.count", "3"));
        assertTrue(CitMatcher.nbtConditionMatches(nbt, "pages.*.count", "1"),
                "any element's size matches");
        assertFalse(CitMatcher.nbtConditionMatches(nbt, "pages.*.count", "2"));
        assertFalse(CitMatcher.nbtConditionMatches(nbt, "pages.count.more", "2"),
                "nothing lives under a count");
    }

    @Test
    void indexAndWildcardWalksAreUnchanged() {
        assertTrue(CitMatcher.nbtConditionMatches(LORE, "display.Lore.0", "line one"));
        assertTrue(CitMatcher.nbtConditionMatches(LORE, "display.Lore.*", "line two"));
        assertFalse(CitMatcher.nbtConditionMatches(LORE, "display.Lore.2", "line two"));
        assertTrue(CitMatcher.nbtConditionMatches(LORE, "display.Lore.Count", "2"),
                "since #3242 the count segment folds in any case; other segments stay exact");
    }

    @Test
    void rulesUsingTheSegmentAreAccepted() {
        assertNull(CitRule.refusal(McPatcherProperties.parse(
                ARMOR + "nbt.display.Lore.count=range:1-3\n")));
        assertNull(CitRule.refusal(McPatcherProperties.parse(
                ARMOR + "nbt.ench.count=!0\n")));
    }
}
