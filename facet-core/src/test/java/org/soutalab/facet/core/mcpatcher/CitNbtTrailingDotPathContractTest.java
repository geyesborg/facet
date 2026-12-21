package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * A trailing dot in a CIT {@code nbt.<path>} condition: the split
 * keeps the trailing empty segment, so it reads as the same literal
 * empty-key lookup an interior or leading empty segment already is,
 * instead of vanishing and landing as the genuine path without the
 * dot. Every case runs the production matcher.
 */
class CitNbtTrailingDotPathContractTest {

    private static final Map<String, Object> NBT = Map.of(
            "display", Map.of("Name", "Excalibur"),
            "ench", List.of(Map.of("id", 16), Map.of("id", 21)),
            "n", 5);

    @Test
    void trailingDotDoesNotLandAsTheGenuinePath() {
        assertFalse(CitMatcher.nbtConditionMatches(NBT, "display.Name.", "Excalibur"));
        assertFalse(CitMatcher.nbtConditionMatches(NBT, "display.", "exists:true"));
        assertFalse(CitMatcher.nbtConditionMatches(NBT, "display..", "exists:true"));
        assertFalse(CitMatcher.nbtConditionMatches(NBT, "ench.count.", "2"));
        assertFalse(CitMatcher.nbtConditionMatches(NBT, "ench.*.id.", "16"));
        assertFalse(CitMatcher.nbtConditionMatches(NBT, "n.", "5"));
    }

    @Test
    void canonicalPathsAreUnchanged() {
        assertTrue(CitMatcher.nbtConditionMatches(NBT, "display.Name", "Excalibur"));
        assertTrue(CitMatcher.nbtConditionMatches(NBT, "display", "exists:true"));
        assertTrue(CitMatcher.nbtConditionMatches(NBT, "ench.count", "2"));
        assertTrue(CitMatcher.nbtConditionMatches(NBT, "ench.*.id", "16"));
        assertTrue(CitMatcher.nbtConditionMatches(NBT, "ench.1.id", "21"));
        assertTrue(CitMatcher.nbtConditionMatches(NBT, "n", "5"));
    }

    @Test
    void emptySegmentsReadAsEmptyKeyLookups() {
        // Interior and leading empty segments already look up the empty
        // key; a trailing one now does the same, so it matches only a
        // compound that really carries that key.
        assertFalse(CitMatcher.nbtConditionMatches(NBT, "display..Name", "Excalibur"));
        assertFalse(CitMatcher.nbtConditionMatches(NBT, ".display.Name", "Excalibur"));
        Map<String, Object> emptyKey = Map.of("display", Map.of("", "x"));
        assertTrue(CitMatcher.nbtConditionMatches(emptyKey, "display.", "x"));
        assertTrue(CitMatcher.nbtConditionMatches(emptyKey, "display..", "exists:false"),
                "the empty key holds a string, so a further empty segment is absent");
    }

    @Test
    void absentAndNegatedFormsKeepTheirMeaning() {
        assertTrue(CitMatcher.nbtConditionMatches(NBT, "display.Lore.", "exists:false"));
        assertTrue(CitMatcher.nbtConditionMatches(NBT, "display.Name.", "!Excalibur"),
                "a negated trailing-dot path behaves like any absent path");
        assertFalse(CitMatcher.nbtConditionMatches(NBT, "display.Name", "!Excalibur"));
    }
}
