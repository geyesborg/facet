package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Unicode case-fold NBT value forms: the {@code exists:}/
 * {@code iregex:}/{@code ipattern:} prefixes and the
 * {@code exists:true}/{@code exists:false} body are fixed ASCII
 * words recognised in any ASCII case, so a dotless-i or long-s
 * spelling is a plain mistyped value (or refuses, for the exists
 * body), not that value form. ASCII spellings in any case keep
 * applying, and the {@code count} list-size segment is unchanged.
 */
class CitMatcherUnicodeCaseFoldContractTest {

    private static final Map<String, Object> NBT = Map.of(
            "display", Map.of("Name", "x"),
            "list", List.of("a", "b"));

    @Test
    void unicodeFoldPrefixesDoNotInstall() {
        assertFalse(CitMatcher.nbtConditionMatches(NBT, "display.Name", "ex\u0131sts:true"));
        assertFalse(CitMatcher.nbtConditionMatches(NBT, "display.Name", "exi\u017fts:true"));
        assertFalse(CitMatcher.nbtConditionMatches(NBT, "display.Name", "\u0131regex:.*"));
        assertFalse(CitMatcher.nbtConditionMatches(NBT, "display.Name", "\u0131pattern:*"));
        assertFalse(CitMatcher.nbtConditionMatches(NBT, "missing", "exists:fal\u017fe"));
        assertNotNull(CitMatcher.nbtValueRefusal("exists:fal\u017fe"));
    }

    @Test
    void asciiPrefixesInAnyCaseStillApply() {
        assertTrue(CitMatcher.nbtConditionMatches(NBT, "display.Name", "EXISTS:TRUE"));
        assertTrue(CitMatcher.nbtConditionMatches(NBT, "missing", "exists:false"));
        assertTrue(CitMatcher.nbtConditionMatches(NBT, "display.Name", "IREGEX:.*"));
        assertTrue(CitMatcher.nbtConditionMatches(NBT, "display.Name", "IPATTERN:*"));
        assertNull(CitMatcher.nbtValueRefusal("exists:false"));
        assertNull(CitMatcher.nbtValueRefusal("EXISTS:FALSE"));
    }

    @Test
    void countSegmentUnchanged() {
        assertTrue(CitMatcher.nbtConditionMatches(NBT, "list.count", "2"));
        assertTrue(CitMatcher.nbtConditionMatches(NBT, "list.COUNT", "2"));
    }
}
