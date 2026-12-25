package org.soutalab.facet.shader.shaderpack.materialmap;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Pins {@link FlatteningMap#stateCandidates} after the comma-alternate
 * walk replaced {@code value.split(",", -1)}: the single-value property
 * no longer allocates a one-element split array per lookup, and the
 * walk keeps split's exact ruling -- alternates in order, empty
 * alternates still looked up (and unmapped), duplicates unioned twice,
 * no trimming. Furnace facing rows are the fixture: north is
 * furnace/lit_furnace meta 2, south meta 3.
 */
class FlatteningMapStateCandidatesAlternateWalkContractTest {

    private static List<String> names(List<BlockEntry> entries) {
        return entries.stream().map(entry -> entry.getId().getName()).toList();
    }

    private static List<Set<Integer>> metas(List<BlockEntry> entries) {
        return entries.stream().map(BlockEntry::getMetas).toList();
    }

    @Test
    void singleValueResolvesAsBefore() {
        List<BlockEntry> north = FlatteningMap.stateCandidates("furnace", "facing", "north");
        assertEquals(List.of("furnace", "lit_furnace"), names(north));
        assertEquals(List.of(Set.of(2), Set.of(2)), metas(north));
    }

    @Test
    void commaAlternatesUnionInOrder() {
        List<BlockEntry> both = FlatteningMap.stateCandidates("furnace", "facing", "north,south");
        assertEquals(List.of("furnace", "lit_furnace", "furnace", "lit_furnace"), names(both));
        assertEquals(List.of(Set.of(2), Set.of(2), Set.of(3), Set.of(3)), metas(both));
        // Order is the input's, not the table's.
        assertEquals(List.of(Set.of(3), Set.of(3), Set.of(2), Set.of(2)),
                metas(FlatteningMap.stateCandidates("furnace", "facing", "south,north")));
    }

    @Test
    void emptyAlternatesAreLookedUpAndUnmappedAsSplitRuled() {
        List<BlockEntry> north = FlatteningMap.stateCandidates("furnace", "facing", "north");
        assertEquals(names(north), names(FlatteningMap.stateCandidates("furnace", "facing", "north,")));
        assertEquals(names(north), names(FlatteningMap.stateCandidates("furnace", "facing", ",north")));
        assertEquals(
                names(FlatteningMap.stateCandidates("furnace", "facing", "north,south")),
                names(FlatteningMap.stateCandidates("furnace", "facing", "north,,south")));
        assertNull(FlatteningMap.stateCandidates("furnace", "facing", ""));
        assertNull(FlatteningMap.stateCandidates("furnace", "facing", ","));
        assertNull(FlatteningMap.stateCandidates("furnace", "facing", ",,"));
    }

    @Test
    void duplicatesUnionTwiceAndNothingIsTrimmed() {
        assertEquals(
                List.of("furnace", "lit_furnace", "furnace", "lit_furnace"),
                names(FlatteningMap.stateCandidates("furnace", "facing", "north,north")));
        // " south" with its space is not a table value, as with split.
        assertEquals(
                List.of("furnace", "lit_furnace"),
                names(FlatteningMap.stateCandidates("furnace", "facing", "north, south")));
        assertNull(FlatteningMap.stateCandidates("furnace", "facing", "up"));
        assertNull(FlatteningMap.stateCandidates("furnace", "facing", "up,down"));
    }
}
