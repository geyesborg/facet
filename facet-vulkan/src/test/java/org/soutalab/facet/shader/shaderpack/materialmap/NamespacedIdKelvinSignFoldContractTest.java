package org.soutalab.facet.shader.shaderpack.materialmap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import org.junit.jupiter.api.Test;

/**
 * NamespacedId normalises pack spellings to the lowercase registry id,
 * but with String.toLowerCase, which also folds the Kelvin sign
 * (U+212A) to ASCII k: a kelvin-spelled minecraft:boo\u212A equalled
 * minecraft:book instead of staying a differing id like other Unicode
 * spellings. ASCII-only lowercasing keeps plain/mixed-case ids, the
 * empty-namespace minecraft default and slash names unchanged.
 */
class NamespacedIdKelvinSignFoldContractTest {
    @Test
    void kelvinSpelledNameStaysADifferingId() {
        assertNotEquals(new NamespacedId("minecraft", "book"),
            new NamespacedId("minecraft:boo\u212A"));
        assertNotEquals(new NamespacedId("minecraft", "book"),
            new NamespacedId("boo\u212A"));
        assertEquals("boo\u212A", new NamespacedId("minecraft:boo\u212A").getName());
    }

    @Test
    void kelvinSpelledNamespaceStaysADifferingId() {
        assertNotEquals(new NamespacedId("bookcraft", "stone"),
            new NamespacedId("boo\u212Acraft", "stone"));
        assertEquals("boo\u212Acraft",
            new NamespacedId("boo\u212Acraft:stone").getNamespace());
    }

    @Test
    void asciiSpellingsAreUnchanged() {
        NamespacedId stone = new NamespacedId("minecraft", "stone");
        assertEquals(stone, new NamespacedId("Minecraft:Stone"));
        assertEquals(stone, new NamespacedId("STONE"));
        assertEquals(stone, new NamespacedId(":stone"));
        assertEquals(stone, new NamespacedId("", "stone"));
        assertEquals(new NamespacedId("forge", "ores/tin"),
            new NamespacedId("Forge:Ores/Tin"));
        assertEquals(new NamespacedId("minecraft", "book"),
            new NamespacedId("minecraft:BOOK"));
        assertNotEquals(stone, new NamespacedId("minecraft:dirt"));
    }
}
