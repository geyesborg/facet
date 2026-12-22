package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.shaderpack.materialmap.BlockEntry;
import org.soutalab.facet.shader.shaderpack.materialmap.FlatteningMap;
import org.soutalab.facet.shader.shaderpack.materialmap.TagEntry;

/**
 * Block ids, key prefixes and layer names are all case-normalised, but a
 * state predicate was stored verbatim: {@code minecraft:oak_leaves:Persistent=False}
 * missed the flattening table's {@code persistent=false} entry (metas
 * {0, 8}) and fell back to every leaf meta, widening the mapping the author
 * narrowed. Tag predicates had the same hole. Registry state names and
 * values are lowercase, so the predicate is normalised like the id beside it.
 */
class IdMapUppercaseStatePredicateContractTest {

    private static Set<Integer> metasOf(List<BlockEntry> entries) {
        return entries.stream().flatMap(e -> e.getMetas().stream()).collect(Collectors.toSet());
    }

    @Test
    void uppercaseStatePredicateIsNormalised() {
        BlockEntry leaves = BlockEntry.parse("minecraft:oak_leaves:Persistent=False");
        assertEquals(Map.of("persistent", "false"), leaves.getStateProperties());
        assertEquals(Set.of(0, 8), metasOf(FlatteningMap.toLegacy(
                leaves.getId().getName(), leaves.getStateProperties())));
    }

    @Test
    void uppercaseTagPredicateIsNormalised() {
        TagEntry tag = TagEntry.parse("%minecraft:leaves:Persistent=False");
        assertEquals(Map.of("persistent", "false"), tag.propertyPredicates());
    }

    @Test
    void lowercaseFormsAreUnchanged() {
        assertEquals(Map.of("facing", "north"),
                BlockEntry.parse("minecraft:stone:facing=north").getStateProperties());
        assertEquals(Map.of("axis", "y"),
                TagEntry.parse("%forge:logs:axis=y").propertyPredicates());
    }
}
