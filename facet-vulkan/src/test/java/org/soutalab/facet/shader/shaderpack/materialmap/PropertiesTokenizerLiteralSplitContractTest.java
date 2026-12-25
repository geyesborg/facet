package org.soutalab.facet.shader.shaderpack.materialmap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

/**
 * {@code splitBaseEntry} split every block entry on ':' and every
 * state/meta segment on ',' through two compiled regex patterns, so
 * each entry and segment in a pack's block.properties paid for a regex
 * matcher and its growable field list to split on one literal
 * character. A plain scan produces the fields now. Every field is
 * kept, trailing and empty ones included, exactly as
 * {@code Pattern.split(text, -1)} ruled: namespaced, meta, state and
 * alternate-value entries parse identically, and a trailing or empty
 * ':'/',' field still refuses the whole entry instead of widening it.
 */
class PropertiesTokenizerLiteralSplitContractTest {

    @Test
    void colonFieldsParseAsBefore() {
        var plain = PropertiesTokenizer.parseBlockIdentifier("stone");
        assertEquals("minecraft", plain.id().getNamespace());
        assertEquals("stone", plain.id().getName());
        assertEquals(Set.of(), plain.metas());
        assertEquals(Map.of(), plain.stateProperties());

        var namespaced = PropertiesTokenizer.parseBlockIdentifier("mymod:2cool_block");
        assertEquals("mymod", namespaced.id().getNamespace());
        assertEquals("2cool_block", namespaced.id().getName());

        var full = PropertiesTokenizer.parseBlockIdentifier(
                "minecraft:oak_door:0,2:facing=north,south:hinge=right");
        assertEquals("minecraft", full.id().getNamespace());
        assertEquals("oak_door", full.id().getName());
        assertEquals(Set.of(0, 2), full.metas());
        assertEquals(Map.of("facing", "north,south", "hinge", "right"),
                full.stateProperties());
    }

    @Test
    void commaFieldsParseAsBefore() {
        assertEquals(Set.of(0, 2, -1),
                PropertiesTokenizer.parseBlockIdentifier("stone:0,2,-1").metas());
        assertEquals(Map.of("facing", "north,south,west", "half", "top"),
                PropertiesTokenizer.parseBlockIdentifier(
                        "stone:facing=north,south,west,half=top").stateProperties());
        assertEquals(Map.of("facing", "north"),
                PropertiesTokenizer.parseBlockIdentifier("stone:1:facing=north")
                        .stateProperties());
    }

    @Test
    void trailingAndEmptyFieldsStillRefuse() {
        // The empty last/interior field is kept, so these refuse
        // instead of widening to the genuine entry.
        assertThrows(IllegalArgumentException.class,
                () -> PropertiesTokenizer.parseBlockIdentifier("stone:"));
        assertThrows(IllegalArgumentException.class,
                () -> PropertiesTokenizer.parseBlockIdentifier("minecraft:stone:1:"));
        assertThrows(IllegalArgumentException.class,
                () -> PropertiesTokenizer.parseBlockIdentifier(
                        "minecraft:stone::facing=north"));
        assertThrows(IllegalArgumentException.class,
                () -> PropertiesTokenizer.parseBlockIdentifier("stone:0,,2"));
        assertThrows(IllegalArgumentException.class,
                () -> PropertiesTokenizer.parseBlockIdentifier("stone:facing=north,"));
        assertThrows(IllegalArgumentException.class,
                () -> PropertiesTokenizer.parseBlockIdentifier(
                        "stone:facing=north,,half=top"));
        assertThrows(IllegalArgumentException.class,
                () -> PropertiesTokenizer.parseBlockIdentifier("stone:,facing=north"));
    }

    @Test
    void repeatedParsesAreIdentical() {
        for (int i = 0; i < 3; i++) {
            var parsed = PropertiesTokenizer.parseBlockIdentifier(
                    "minecraft:stone:0,2:facing=north,south");
            assertEquals(Set.of(0, 2), parsed.metas());
            assertEquals(Map.of("facing", "north,south"), parsed.stateProperties());
        }
    }
}
