package org.soutalab.facet.shader.shaderpack.materialmap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import org.junit.jupiter.api.Test;

/**
 * The combined-string constructor took the exact {@code minecraft:}
 * prefix (and the empty-namespace {@code :} spelling) through the
 * general path, substringing the namespace out and rescanning it for
 * uppercase on every id, though both spellings normalise to the
 * {@code minecraft} constant. They now resolve directly; every other
 * spelling, mixed case included, keeps the general path and the same
 * normalised id.
 */
class NamespacedIdDefaultNamespaceContractTest {
    @Test
    void exactDefaultNamespaceSpellingsAreTheOneId() {
        NamespacedId stone = new NamespacedId("minecraft", "stone");
        assertEquals(stone, new NamespacedId("minecraft:stone"));
        assertEquals(stone, new NamespacedId(":stone"));
        assertEquals("minecraft", new NamespacedId("minecraft:stone").getNamespace());
        assertEquals("stone", new NamespacedId("minecraft:stone").getName());
        assertEquals(stone.hashCode(), new NamespacedId(":stone").hashCode());
    }

    @Test
    void nameAfterExactPrefixStillNormalises() {
        assertEquals(new NamespacedId("minecraft", "stone"), new NamespacedId("minecraft:STONE"));
        assertEquals(new NamespacedId("minecraft", "stone"), new NamespacedId(":Stone"));
        // A Kelvin sign in the name is not ASCII-folded, prefix or not.
        assertEquals("boo\u212A", new NamespacedId("minecraft:boo\u212A").getName());
        assertNotEquals(new NamespacedId("minecraft", "book"),
                new NamespacedId("minecraft:boo\u212A"));
    }

    @Test
    void emptyAndColonCarryingNamesAreUnchanged() {
        assertEquals(new NamespacedId("minecraft", ""), new NamespacedId("minecraft:"));
        assertEquals(new NamespacedId("minecraft", ""), new NamespacedId(":"));
        assertEquals(new NamespacedId("minecraft", ""), new NamespacedId(""));
        assertEquals(new NamespacedId("minecraft", "a:b"), new NamespacedId("minecraft:a:b"));
        assertEquals(new NamespacedId("minecraft", ":stone"), new NamespacedId("minecraft::stone"));
        assertEquals(new NamespacedId("minecraft", ":stone"), new NamespacedId("::stone"));
    }

    @Test
    void otherNamespaceSpellingsKeepTheGeneralPath() {
        NamespacedId stone = new NamespacedId("minecraft", "stone");
        assertEquals(stone, new NamespacedId("Minecraft:Stone"));
        assertEquals(stone, new NamespacedId("MINECRAFT:stone"));
        assertEquals(stone, new NamespacedId("stone"));
        assertEquals(new NamespacedId("minecraft", "minecraft"), new NamespacedId("minecraft"));
        assertEquals(new NamespacedId("forge", "ores/tin"), new NamespacedId("forge:ores/tin"));
        assertEquals(new NamespacedId("minecraftx", "stone"),
                new NamespacedId("minecraftx:stone"));
        assertNotEquals(stone, new NamespacedId("minecraftx:stone"));
    }
}
