package org.soutalab.facet.shader.shaderpack.materialmap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * A state property's first value is ASCII-lowercased
 * ({@code Persistent=False} lands as {@code persistent=false}), and the
 * tag form lowercases its whole alternate list, but a bare alternate
 * value in a block entry was merged verbatim: {@code facing=north,SOUTH}
 * stored {@code north,SOUTH}, so the alternate missed the flattening
 * table's lowercase {@code south} entry and never matched. Alternates
 * fold ASCII case like the first value; a Kelvin-sign alternate stays a
 * distinct unmatched value, and malformed forms still refuse.
 */
class PropertiesTokenizerAlternateValueCaseContractTest {

    @Test
    void uppercaseAlternateValuesFoldLikeTheFirstValue() {
        assertEquals(Map.of("facing", "north,south"),
                PropertiesTokenizer.parseBlockIdentifier(
                        "minecraft:oak_door:facing=north,SOUTH").stateProperties());
        assertEquals(Map.of("facing", "north,south,west", "hinge", "right"),
                PropertiesTokenizer.parseBlockIdentifier(
                        "minecraft:oak_door:FACING=NORTH,South,WEST:hinge=right")
                        .stateProperties());
    }

    @Test
    void lowercaseAndKelvinAlternatesAreUnchanged() {
        assertEquals(Map.of("facing", "north,south"),
                PropertiesTokenizer.parseBlockIdentifier(
                        "minecraft:oak_door:facing=north,south").stateProperties());
        assertEquals(Map.of("type", "oak,dar\u212aoak"),
                PropertiesTokenizer.parseBlockIdentifier(
                        "minecraft:leaves:type=oak,dar\u212aoak").stateProperties(),
                "kelvin-spelled alternate must not fold to dark_oak");
    }

    @Test
    void malformedAlternateFormsStillRefuse() {
        assertThrows(IllegalArgumentException.class,
                () -> PropertiesTokenizer.parseBlockIdentifier(
                        "minecraft:oak_door:facing=north,"));
        assertThrows(IllegalArgumentException.class,
                () -> PropertiesTokenizer.parseBlockIdentifier(
                        "minecraft:oak_door:facing=north,,south"));
    }
}
