package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * A plus-signed or signed-zero {@code nbt.<path>} list-index segment
 * used to land on the plain element through {@code Integer.parseInt},
 * so {@code nbt.list.+0} and {@code nbt.list.-0} matched element 0
 * even though the path grammar writes plain digits and a non-numeric
 * segment already matches nothing. A list index must now be plain
 * digits; canonical, {@code count}, {@code *} and map-key segments
 * are unchanged.
 */
class CitPlusSignedNbtListIndexContractTest {

    private static final Map<String, Object> NBT = Map.of(
            "list", List.of("zero", "one"),
            "+0", "mapkey");

    @Test
    void plusSignedAndSignedZeroListIndicesMatchNothing() {
        assertFalse(CitMatcher.nbtConditionMatches(NBT, "list.+0", "zero"));
        assertFalse(CitMatcher.nbtConditionMatches(NBT, "list.-0", "zero"));
        assertFalse(CitMatcher.nbtConditionMatches(NBT, "list.+1", "one"));
        assertFalse(CitMatcher.nbtConditionMatches(NBT, "list.-00", "zero"));
    }

    @Test
    void plainAndNeighbourSegmentsAreUnchanged() {
        assertTrue(CitMatcher.nbtConditionMatches(NBT, "list.0", "zero"));
        assertTrue(CitMatcher.nbtConditionMatches(NBT, "list.00", "zero"));
        assertTrue(CitMatcher.nbtConditionMatches(NBT, "list.01", "one"));
        assertTrue(CitMatcher.nbtConditionMatches(NBT, "list.count", "2"));
        assertTrue(CitMatcher.nbtConditionMatches(NBT, "list.COUNT", "2"));
        assertTrue(CitMatcher.nbtConditionMatches(NBT, "list.*", "one"));
        assertTrue(CitMatcher.nbtConditionMatches(NBT, "+0", "mapkey"));
        assertFalse(CitMatcher.nbtConditionMatches(NBT, "list.x", "zero"));
        assertFalse(CitMatcher.nbtConditionMatches(NBT, "list.-1", "zero"));
        assertFalse(CitMatcher.nbtConditionMatches(NBT, "list.2", "zero"));
    }
}
