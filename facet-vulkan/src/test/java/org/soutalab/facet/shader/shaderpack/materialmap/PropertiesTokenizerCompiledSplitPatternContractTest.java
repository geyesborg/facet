package org.soutalab.facet.shader.shaderpack.materialmap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

/**
 * {@code splitBaseEntry} split every block entry with
 * {@code String.split(":", -1)} and every state/meta segment with
 * {@code String.split(",", -1)}, recompiling both constant patterns
 * once per entry and segment in a pack's block.properties. The splits
 * run through two compiled patterns now, same text and same limit -1,
 * so trailing and empty fields rule exactly as before: a trailing
 * ':' or ',' still refuses the whole entry instead of widening it,
 * and meta lists, alternate values and multi-property segments parse
 * identically on repeated calls.
 */
class PropertiesTokenizerCompiledSplitPatternContractTest {

    @Test
    void colonSegmentsParseAsBefore() {
        var plain = PropertiesTokenizer.parseBlockIdentifier("stone");
        assertEquals("minecraft", plain.id().getNamespace());
        assertEquals("stone", plain.id().getName());
        assertEquals(Set.of(), plain.metas());
        assertEquals(Map.of(), plain.stateProperties());

        var full = PropertiesTokenizer.parseBlockIdentifier(
                "minecraft:stone:0:facing=north");
        assertEquals("minecraft", full.id().getNamespace());
        assertEquals("stone", full.id().getName());
        assertEquals(Set.of(0), full.metas());
        assertEquals(Map.of("facing", "north"), full.stateProperties());
    }

    @Test
    void commaSegmentsParseAsBefore() {
        assertEquals(Set.of(0, 2, -1),
                PropertiesTokenizer.parseBlockIdentifier("stone:0,2,-1").metas());
        assertEquals(Map.of("facing", "north,south"),
                PropertiesTokenizer.parseBlockIdentifier("stone:facing=north,south")
                        .stateProperties());
        assertEquals(Map.of("facing", "north", "half", "top"),
                PropertiesTokenizer.parseBlockIdentifier(
                        "minecraft:stone:facing=north,half=top").stateProperties());
    }

    @Test
    void trailingAndEmptyFieldsStillRefuse() {
        // Limit -1 keeps the trailing empty field, so these refuse
        // instead of widening to the genuine entry.
        assertThrows(IllegalArgumentException.class,
                () -> PropertiesTokenizer.parseBlockIdentifier("stone:"));
        assertThrows(IllegalArgumentException.class,
                () -> PropertiesTokenizer.parseBlockIdentifier("minecraft:stone:"));
        assertThrows(IllegalArgumentException.class,
                () -> PropertiesTokenizer.parseBlockIdentifier("stone:1:"));
        assertThrows(IllegalArgumentException.class,
                () -> PropertiesTokenizer.parseBlockIdentifier(
                        "minecraft:stone:facing=north:"));
        assertThrows(IllegalArgumentException.class,
                () -> PropertiesTokenizer.parseBlockIdentifier(
                        "minecraft:stone::facing=north"));
        assertThrows(IllegalArgumentException.class,
                () -> PropertiesTokenizer.parseBlockIdentifier("stone:2,"));
        assertThrows(IllegalArgumentException.class,
                () -> PropertiesTokenizer.parseBlockIdentifier("stone:facing=north,"));
        assertThrows(IllegalArgumentException.class,
                () -> PropertiesTokenizer.parseBlockIdentifier(
                        "stone:facing=north,,half=top"));
    }

    @Test
    void repeatedParsesAreIdentical() {
        for (int i = 0; i < 3; i++) {
            var parsed = PropertiesTokenizer.parseBlockIdentifier(
                    "minecraft:stone:0,2:facing=north,south");
            assertEquals("minecraft", parsed.id().getNamespace());
            assertEquals("stone", parsed.id().getName());
            assertEquals(Set.of(0, 2), parsed.metas());
            assertEquals(Map.of("facing", "north,south"), parsed.stateProperties());
        }
    }
}
