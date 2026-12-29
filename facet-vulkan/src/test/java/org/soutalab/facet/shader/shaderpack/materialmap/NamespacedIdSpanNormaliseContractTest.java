package org.soutalab.facet.shader.shaderpack.materialmap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

/**
 * Second-round perf audit, seat 250: the combined-string constructor
 * substringed each part out first and then normalised the copy, so a
 * folding part was copied twice (substring, then a StringBuilder
 * seeded with it). Parts are now normalised on their bounds in the
 * combined string: an already-lowercase span is copied out once by
 * the substring, a folding span is one char[] copy, and the bare
 * no-colon spelling keeps returning itself when already lowercase.
 * ASCII-only folding, empty-namespace, extra-colon and null rulings
 * are unchanged.
 */
class NamespacedIdSpanNormaliseContractTest {

    @Test
    void spanNormaliseFoldsOnlyAsciiUppercaseInsideTheBounds() {
        assertEquals("stone", NamespacedId.normalise("minecraft:stone", 10, 15));
        assertEquals("stone", NamespacedId.normalise("minecraft:STONE", 10, 15));
        assertEquals("forge", NamespacedId.normalise("Forge:ores/tin", 0, 5));
        assertEquals("ores/tin", NamespacedId.normalise("Forge:Ores/Tin", 6, 14));
        assertEquals("", NamespacedId.normalise("minecraft:", 10, 10));
        assertEquals("a:b", NamespacedId.normalise("minecraft:A:B", 10, 13));
        // Uppercase outside the bounds is not the span's to fold.
        assertEquals("stone", NamespacedId.normalise("MINECRAFT:stone", 10, 15));
        // A Kelvin sign is not ASCII-folded, in a span or otherwise.
        assertEquals("boo\u212A", NamespacedId.normalise("minecraft:boo\u212A", 10, 14));
        assertEquals("boo\u212A", NamespacedId.normalise("minecraft:BOO\u212A", 10, 14));
        assertEquals("\u0130tem", NamespacedId.normalise("mod:\u0130TEM", 4, 8));
    }

    @Test
    void everyCombinedSpellingKeepsItsId() {
        NamespacedId stone = new NamespacedId("minecraft", "stone");
        assertEquals(stone, new NamespacedId("minecraft:stone"));
        assertEquals(stone, new NamespacedId(":stone"));
        assertEquals(stone, new NamespacedId("stone"));
        assertEquals(stone, new NamespacedId("Minecraft:Stone"));
        assertEquals(stone, new NamespacedId("MINECRAFT:STONE"));
        assertEquals(new NamespacedId("forge", "ores/tin"),
                new NamespacedId("Forge:Ores/Tin"));
        assertEquals(new NamespacedId("minecraft", ""),
                new NamespacedId("minecraft:"));
        assertEquals(new NamespacedId("minecraft", ""), new NamespacedId(":"));
        assertEquals(new NamespacedId("minecraft", ""), new NamespacedId(""));
        assertEquals(new NamespacedId("minecraft", "a:b"),
                new NamespacedId("minecraft:A:B"));
        assertEquals(new NamespacedId("minecraft", ":stone"),
                new NamespacedId("::STONE"));
        assertEquals("boo\u212A", new NamespacedId("minecraft:BOO\u212A").getName());
        assertNotEquals(new NamespacedId("minecraft", "book"),
                new NamespacedId("minecraft:boo\u212A"));
        assertEquals(stone.hashCode(), new NamespacedId("Minecraft:Stone").hashCode());
    }

    @Test
    void twoArgAndNullRulingsAreUnchanged() {
        assertEquals(new NamespacedId("minecraft", "stone"),
                new NamespacedId("Minecraft", "STONE"));
        assertEquals(new NamespacedId("minecraft", "stone"),
                new NamespacedId("", "stone"));
        assertEquals("boo\u212A", new NamespacedId("minecraft", "BOO\u212A").getName());
        assertThrows(NullPointerException.class, () -> new NamespacedId(null));
        assertThrows(NullPointerException.class,
                () -> new NamespacedId(null, "stone"));
        assertThrows(NullPointerException.class,
                () -> new NamespacedId("minecraft", null));
    }
}
