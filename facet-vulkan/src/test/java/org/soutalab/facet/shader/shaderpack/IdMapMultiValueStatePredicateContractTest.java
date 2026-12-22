package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.shaderpack.materialmap.BlockEntry;
import org.soutalab.facet.shader.shaderpack.materialmap.FlatteningMap;
import org.soutalab.facet.shader.shaderpack.materialmap.NamespacedId;
import org.soutalab.facet.shader.shaderpack.materialmap.TagEntry;

/**
 * Iris defines a comma in a state segment as alternate values for the same
 * property ({@code minecraft:oak_door:facing=north,south} matches either),
 * with further properties appended after a colon. The bare {@code south}
 * token used to be refused as a malformed {@code key=value} pair, so IdMap
 * dropped the whole entry and the material id was lost; the tag form kept
 * the value {@code y,z} verbatim, which matches no flattening state and
 * widened to the name-level mapping.
 */
class IdMapMultiValueStatePredicateContractTest {

    private static Set<Integer> metasOf(List<BlockEntry> entries) {
        return entries.stream().flatMap(e -> e.getMetas().stream()).collect(Collectors.toSet());
    }

    @Test
    void multiValueStatePredicateParsesAsAlternates() {
        BlockEntry door = BlockEntry.parse("minecraft:oak_door:facing=north,south:hinge=right");
        assertEquals(new NamespacedId("minecraft", "oak_door"), door.getId());
        assertEquals(Map.of("facing", "north,south", "hinge", "right"), door.getStateProperties());
    }

    @Test
    void multiValueStatePredicateUnionsFlatteningCandidates() {
        // wall_torch facing=east is meta 1, facing=west is meta 2.
        List<BlockEntry> entries = FlatteningMap.toLegacy("wall_torch", Map.of("facing", "east,west"));
        assertEquals(Set.of(1, 2), metasOf(entries));
    }

    @Test
    void multiValueTagPredicateUnionsFlatteningCandidates() {
        TagEntry tag = TagEntry.parse("%minecraft:logs:axis=y,z");
        assertEquals(Map.of("axis", "y,z"), tag.propertyPredicates());
        // quartz_pillar axis=x is meta 3, axis=z is meta 4.
        List<BlockEntry> entries = FlatteningMap.toLegacy("quartz_pillar", Map.of("axis", "x,z"));
        assertEquals(Set.of(3, 4), metasOf(entries));
    }

    @Test
    void malformedMultiValueFormsStillRefuse() {
        assertThrows(IllegalArgumentException.class,
                () -> BlockEntry.parse("minecraft:oak_door:facing=north,"));
        assertThrows(IllegalArgumentException.class,
                () -> BlockEntry.parse("minecraft:oak_door:,south"));
        assertThrows(IllegalArgumentException.class,
                () -> BlockEntry.parse("minecraft:oak_door:facing=north,,south"));
        assertThrows(IllegalArgumentException.class,
                () -> TagEntry.parse("%minecraft:logs:axis=y,"));
        assertThrows(IllegalArgumentException.class,
                () -> TagEntry.parse("%minecraft:logs:axis=,z"));
    }

    @Test
    void singleValueAndCommaPropertyFormsAreUnchanged() {
        assertEquals(Map.of("variant", "granite", "facing", "north"),
                BlockEntry.parse("minecraft:stone:variant=granite,facing=north").getStateProperties());
        assertEquals(Set.of(1),
                metasOf(FlatteningMap.toLegacy("wall_torch", Map.of("facing", "east"))));
    }
}
