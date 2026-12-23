package org.soutalab.facet.shader.shaderpack.materialmap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * A malformed state property refuses the whole block entry instead of
 * installing a narrowing other than the one written, but a repeated
 * property slipped that refusal: {@code facing=north,facing=south}
 * (in any case, or again in a later segment) silently overwrote the
 * first narrowing with the second in the state map. Alternate values
 * already have a spelling ({@code facing=north,south}), so a repeat
 * is malformed and refuses like the neighbouring forms; {@code IdMap}
 * logs and drops the entry.
 */
class PropertiesTokenizerRepeatedStatePropertyContractTest {

    @Test
    void repeatedPropertyInOneSegmentRefusesTheEntry() {
        assertThrows(IllegalArgumentException.class,
                () -> PropertiesTokenizer.parseBlockIdentifier(
                        "minecraft:oak_door:facing=north,facing=south"));
        assertThrows(IllegalArgumentException.class,
                () -> PropertiesTokenizer.parseBlockIdentifier(
                        "minecraft:oak_door:Facing=north,FACING=south"));
        assertThrows(IllegalArgumentException.class,
                () -> PropertiesTokenizer.parseBlockIdentifier(
                        "minecraft:oak_door:facing=north,hinge=right,facing=south"));
    }

    @Test
    void repeatedPropertyAcrossSegmentsRefusesTheEntry() {
        assertThrows(IllegalArgumentException.class,
                () -> PropertiesTokenizer.parseBlockIdentifier(
                        "minecraft:oak_door:facing=north:hinge=right:facing=south"));
        // Even after an alternate list: facing=north,south already
        // names both values, so naming facing again is a repeat.
        assertThrows(IllegalArgumentException.class,
                () -> PropertiesTokenizer.parseBlockIdentifier(
                        "minecraft:oak_door:facing=north,south:facing=west"));
    }

    @Test
    void validFormsAreUnchanged() {
        assertEquals(Map.of("facing", "north"),
                PropertiesTokenizer.parseBlockIdentifier(
                        "minecraft:oak_door:facing=north").stateProperties());
        // Comma alternates stay one property with both values.
        assertEquals(Map.of("facing", "north,south"),
                PropertiesTokenizer.parseBlockIdentifier(
                        "minecraft:oak_door:facing=north,south").stateProperties());
        assertEquals(Map.of("facing", "north,south", "hinge", "right"),
                PropertiesTokenizer.parseBlockIdentifier(
                        "minecraft:oak_door:FACING=NORTH,South:hinge=right")
                        .stateProperties());
        // Neighbouring malformed forms still refuse.
        assertThrows(IllegalArgumentException.class,
                () -> PropertiesTokenizer.parseBlockIdentifier(
                        "minecraft:oak_door:facing="));
        assertThrows(IllegalArgumentException.class,
                () -> PropertiesTokenizer.parseBlockIdentifier(
                        "minecraft:oak_door:=north"));
        assertThrows(IllegalArgumentException.class,
                () -> PropertiesTokenizer.parseBlockIdentifier(
                        "minecraft:oak_door:facing=north,"));
    }
}
