package org.soutalab.facet.shader.shaderpack.materialmap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * Registry ids are lowercase and an empty namespace means {@code minecraft},
 * but NamespacedId stored the pack spelling verbatim, so {@code Minecraft:Stone},
 * {@code STONE} and {@code :stone} were dead keys that never equalled the
 * {@code minecraft:stone} lookup key. Every spelling now normalises to the
 * one id, in both constructors and through the tag parser.
 */
class NamespacedIdContractTest {
    @Test
    void caseSpellingsAreTheOneId() {
        NamespacedId stone = new NamespacedId("minecraft", "stone");
        assertEquals(stone, new NamespacedId("Minecraft:Stone"));
        assertEquals(stone, new NamespacedId("STONE"));
        assertEquals(stone, new NamespacedId("MINECRAFT", "STONE"));
        assertEquals(stone.hashCode(), new NamespacedId("Minecraft:Stone").hashCode());
        assertEquals(new NamespacedId("forge", "ores/tin"), new NamespacedId("Forge:Ores/Tin"));
    }

    @Test
    void emptyNamespaceDefaultsToMinecraft() {
        NamespacedId stone = new NamespacedId("minecraft", "stone");
        assertEquals(stone, new NamespacedId(":stone"));
        assertEquals(stone, new NamespacedId("", "stone"));
        assertEquals("minecraft", new NamespacedId(":stone").getNamespace());
    }

    @Test
    void lowercaseSpellingsAreUnchanged() {
        assertEquals(new NamespacedId("minecraft", "stone"), new NamespacedId("minecraft:stone"));
        assertEquals(new NamespacedId("minecraft", "stone"), new NamespacedId("stone"));
        assertEquals("forge", new NamespacedId("forge:ores/tin").getNamespace());
        assertEquals("ores/tin", new NamespacedId("forge:ores/tin").getName());
        assertNotEquals(new NamespacedId("minecraft:stone"), new NamespacedId("minecraft:dirt"));
        assertNotEquals(new NamespacedId("forge:stone"), new NamespacedId("minecraft:stone"));
    }

    @Test
    void tagEntriesNormaliseToo() {
        assertEquals(new TagEntry(new NamespacedId("minecraft", "leaves"), Map.of()),
            TagEntry.parse("%Minecraft:Leaves"));
        assertEquals(new TagEntry(new NamespacedId("forge", "ores/tin"), Map.of()),
            TagEntry.parse("%Forge:Ores/Tin"));
    }
}
